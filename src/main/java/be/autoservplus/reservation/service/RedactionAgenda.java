package be.autoservplus.reservation.service;

import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.StatutRdv;
import be.autoservplus.reservation.service.dto.FichierAgenda;
import be.autoservplus.reservation.service.support.EvenementIcal;
import be.autoservplus.reservation.service.support.RedacteurIcal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Rédaction du fichier d'agenda d'un rendez-vous et du calendrier d'abonnement d'un
 * membre (F38, RFC 5545), à partir de rendez-vous déjà chargés.
 *
 * <p>Séparée d'{@link ExportAgendaService} parce que l'accusé d'une demande confirmée
 * d'office en a besoin : l'accusé part de la réservation, et {@code ExportAgendaService}
 * dépend du service de réservation pour vérifier l'appartenance. La rédaction, elle, ne
 * dépend que du garage et des messages.</p>
 *
 * <p><b>Délibérément sans {@code @Transactional}</b> : elle est appelée dans la
 * transaction d'écriture d'une confirmation, et une transaction rejointe marquerait la
 * confirmation <i>rollback-only</i> au premier échec de rédaction. Sans annotation,
 * l'échec reste un échec de méthode que l'appelant absorbe.</p>
 */
@Component
public class RedactionAgenda {

    /** Rappel la veille, exigence du cahier des charges pour F38. */
    private static final Duration RAPPEL = Duration.ofHours(24);

    /** Fréquence de relecture demandée aux clients d'un abonnement. */
    private static final Duration RELECTURE = Duration.ofHours(1);

    /** Longueur maximale du titre d'un événement, en caractères. */
    static final int TITRE_MAX = 80;

    private static final String POINTS_DE_SUSPENSION = "...";

    private final IdentiteGarage garage;
    private final MessageSource messages;
    private final Clock horloge;
    private final String urlPublique;

    public RedactionAgenda(IdentiteGarage garage, MessageSource messages, Clock horloge,
                           @Value("${autoservplus.url-publique}") String urlPublique) {
        this.garage = garage;
        this.messages = messages;
        this.horloge = horloge;
        // Une adresse de base terminée par « / » produirait « //mes-rendez-vous ».
        this.urlPublique = urlPublique.endsWith("/")
                ? urlPublique.substring(0, urlPublique.length() - 1)
                : urlPublique;
    }

    /**
     * Fichier joint à un courriel. La langue est celle enregistrée au profil du membre
     * et non celle de l'administrateur qui confirme : le document part chez le membre.
     */
    public FichierAgenda pourLeCourriel(Rdv rdv) {
        return construire(rdv, Locale.forLanguageTag(rdv.getMembre().getLangue().name()));
    }

    FichierAgenda pour(Rdv rdv, Locale langue) {
        return construire(rdv, langue);
    }

    private FichierAgenda construire(Rdv rdv, Locale langue) {
        return new FichierAgenda(nomFichier(rdv, langue),
                RedacteurIcal.calendrier(evenement(rdv, langue, EvenementIcal.Statut.CONFIRMED)));
    }

    /**
     * Calendrier d'abonnement d'un membre : un événement par rendez-vous, sous le même UID
     * que le fichier d'un rendez-vous seul. Un membre qui a d'abord importé ce fichier
     * voit donc l'abonnement reprendre l'entrée au lieu de la doubler.
     */
    public String pourLAbonnement(List<Rdv> rendezVous, Locale langue) {
        List<EvenementIcal> evenements = rendezVous.stream()
                .flatMap(rdv -> statutPublie(rdv.getStatut()).map(statut -> evenement(rdv, langue, statut)).stream())
                .toList();
        return RedacteurIcal.abonnement(message("rdv.abonnement.nom", langue, garage.raisonSociale()),
                RELECTURE, evenements);
    }

    /**
     * Statut publié d'un rendez-vous, ou rien s'il ne figure plus dans le flux.
     *
     * <p>Une demande en attente est provisoire : le garage peut encore la refuser. Un
     * rendez-vous absent reste confirmé, comme un rendez-vous honoré : l'agenda montre ce
     * qui était prévu. Un rendez-vous refusé, annulé ou expiré n'est plus publié. Publié
     * en {@code CANCELLED}, il restait affiché comme un rendez-vous normal dans Google
     * Agenda et d'une autre teinte dans Outlook, la RFC 5545 n'imposant aucun rendu.
     * Retiré du flux, il disparaît au rafraîchissement suivant, comme un rendez-vous sorti
     * de la fenêtre de publication.</p>
     */
    static Optional<EvenementIcal.Statut> statutPublie(StatutRdv statut) {
        return switch (statut) {
            case EN_ATTENTE -> Optional.of(EvenementIcal.Statut.TENTATIVE);
            case CONFIRME, HONORE, ABSENT -> Optional.of(EvenementIcal.Statut.CONFIRMED);
            case REFUSE, ANNULE, EXPIRE -> Optional.empty();
        };
    }

    private EvenementIcal evenement(Rdv rdv, Locale langue, EvenementIcal.Statut statut) {
        String resume = titre(rdv, langue, statut);
        String lien = urlPublique + "/mes-rendez-vous/" + rdv.getReference();

        // Sans prestation, la ligne disparaît au lieu de rester vide.
        String prestations = prestations(rdv, langue);
        String description = Stream.of(
                        prestations.isEmpty() ? null : message("rdv.agenda.prestations", langue, prestations),
                        message("rdv.agenda.vehicule", langue, vehicule(rdv)),
                        message("rdv.agenda.lien", langue, lien))
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));

        return new EvenementIcal(
                // L UID est la référence du rendez-vous, déjà unique et déjà stable :
                // reexporter le même rendez-vous met à jour l'entrée existante au lieu
                // d'en créer une seconde.
                rdv.getReference() + "@autoservplus",
                // La version du rendez-vous croît à chaque écriture, déplacement
                // compris : elle sert de révision sans colonne de plus. Elle croît
                // aussi à une confirmation, ce qui ne gêne pas un agenda.
                rdv.getVersion(),
                horloge.instant(),
                rdv.getDebut(),
                rdv.getFin(),
                resume,
                lieu(garage.pour(langue)),
                description,
                lien,
                RAPPEL,
                statut);
    }

    /**
     * Titre de l'événement ({@code SUMMARY}), repris par le rappel : première prestation,
     * nombre des autres, modèle du véhicule et enseigne du garage, préfixé pour une demande
     * en attente.
     *
     * <p>Jamais la plaque : le titre s'affiche sur l'écran verrouillé, dans les
     * notifications et dans un agenda partagé, alors que la description ne s'ouvre qu'à
     * la demande. L'enseigne et non la raison sociale, qui porte la forme juridique d'une
     * société.</p>
     *
     * <p>Au plus {@link #TITRE_MAX} caractères, dont seul le libellé de la première
     * prestation fait les frais : c'est la seule partie de longueur libre, le modèle et
     * l'enseigne disant à eux deux de quel rendez-vous il s'agit.</p>
     */
    String titre(Rdv rdv, Locale langue, EvenementIcal.Statut statut) {
        List<String> libelles = libelles(rdv, langue);
        String enseigne = garage.enseigne();
        if (libelles.isEmpty()) {
            return enAttente(message("rdv.agenda.titre.sans-prestation", langue, enseigne), langue, statut);
        }
        String modele = rdv.getVehicule().getModele().strip();
        int autres = libelles.size() - 1;
        UnaryOperator<String> composer = libelle -> enAttente(message("rdv.agenda.titre", langue,
                autres == 0 ? libelle : message("rdv.agenda.titre.plusieurs", langue, libelle, autres),
                modele, enseigne), langue, statut);
        int place = TITRE_MAX - longueur(composer.apply(""));
        return composer.apply(raccourcir(libelles.get(0), place));
    }

    private String enAttente(String titre, Locale langue, EvenementIcal.Statut statut) {
        return statut == EvenementIcal.Statut.TENTATIVE
                ? message("rdv.agenda.titre.attente", langue, titre)
                : titre;
    }

    /**
     * Libellé ramené à {@code place} caractères, points de suspension compris. Il garde au
     * moins les points de suspension : un modèle ou une enseigne hors norme ne sont pas
     * coupés, quitte à dépasser la borne.
     */
    static String raccourcir(String libelle, int place) {
        if (longueur(libelle) <= place) {
            return libelle;
        }
        int garde = Math.max(0, place - POINTS_DE_SUSPENSION.length());
        String debut = libelle.substring(0, libelle.offsetByCodePoints(0, garde)).stripTrailing();
        return debut + POINTS_DE_SUSPENSION;
    }

    /** En caractères et non en unités UTF-16 : un caractère hors du plan de base compte pour un. */
    private static int longueur(String texte) {
        return texte.codePointCount(0, texte.length());
    }

    /** Les prestations dans la langue du fichier, en français pour celles qui ne sont pas traduites. */
    private static List<String> libelles(Rdv rdv, Locale langue) {
        return rdv.getLignes().stream()
                .map(ligne -> ligne.getPrestation().libelle(langue).texte())
                .toList();
    }

    private String prestations(Rdv rdv, Locale langue) {
        return String.join(", ", libelles(rdv, langue));
    }

    private String vehicule(Rdv rdv) {
        var vehicule = rdv.getVehicule();
        return vehicule.getMarque() + " " + vehicule.getModele() + " (" + vehicule.getPlaque() + ")";
    }

    /**
     * Adresse complète du garage sur une ligne, pays compris : le fichier est lu hors du
     * site. Elle est prise dans la langue du fichier, qui donne la rue et la localité
     * néerlandaises d'un garage bruxellois à un membre néerlandophone. Une partie absente
     * disparaît avec son séparateur, au lieu de laisser une virgule suivie d'un champ vide.
     */
    static String lieu(IdentiteGarage garage) {
        return joindre(", ", garage.raisonSociale(),
                joindre(" ", garage.rue(), garage.numeroRue()),
                joindre(" ", garage.codePostal(), garage.localite()),
                garage.pays());
    }

    private static String joindre(String separateur, String... parties) {
        return Stream.of(parties)
                .filter(partie -> partie != null && !partie.isBlank())
                .map(String::strip)
                .collect(Collectors.joining(separateur));
    }

    /**
     * Nom du fichier propose au téléchargement.
     *
     * <p>Il est <b>assaini</b> et pas seulement traduit : la valeur finit dans un
     * en-tête {@code Content-Disposition}, ou un retour à la ligne ou un guillemet
     * permettrait d'y injecter une directive. Le numéro de rendez-vous est déjà sur
     * un alphabet sûr : le filtre protège contre une traduction future maladroite,
     * pas contre les données d'aujourd'hui.</p>
     */
    private String nomFichier(Rdv rdv, Locale langue) {
        String propose = message("rdv.agenda.fichier", langue, rdv.getNumero());
        String assaini = propose.replaceAll("[^A-Za-z0-9._-]", "-");
        return assaini.isBlank() ? "rendez-vous.ics" : assaini;
    }

    private String message(String cle, Locale langue, Object... arguments) {
        return messages.getMessage(cle, arguments, langue);
    }
}
