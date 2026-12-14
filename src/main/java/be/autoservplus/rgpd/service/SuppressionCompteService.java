package be.autoservplus.rgpd.service;

import be.autoservplus.avis.domain.Avis;
import be.autoservplus.avis.repository.AvisRepository;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.devis.repository.DevisRepository;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.CodeSecoursRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.identite.service.HistoriqueModificationsCompte;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.AbonnementAgendaRepository;
import be.autoservplus.rgpd.repository.EchangesSuppressionRepository;
import be.autoservplus.rgpd.repository.TracesAuditRepository;
import be.autoservplus.rgpd.repository.VehiculeAnonymisationRepository;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.identite.service.RevocationSessions;
import be.autoservplus.rgpd.repository.BlocagesSuppressionRepository;
import be.autoservplus.rgpd.repository.DonneesDuMembreSuppressionRepository;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Suppression de compte par anonymisation (F23, RM-05 : article 17 RGPD).
 *
 * <p><b>Le droit à l'effacement n'est pas absolu.</b> L'article 17.3.b écarte
 * l'obligation d'effacer quand le traitement sert une obligation légale : le Code de
 * la TVA (art. 60) impose sept ans de conservation des factures, et une facture doit
 * porter l'identité du client. Les deux exigences ne s'opposent pas, elles ne portent
 * pas sur le même objet. Le document comptable reste intact, ni régénéré, ni
 * modifié. La ligne applicative qui désigne la personne est vidée.</p>
 *
 * <p><b>Ce service n'écrit donc jamais une donnée comptable.</b> La facture garde le
 * nom, le prénom et l'adresse du client figés à son émission (V61), et la plaque du
 * véhicule (V89_1, V89_2), que la note de crédit reprend : toutes deux les impriment encore
 * après la suppression du compte, pendant les sept ans de conservation. Le « Client
 * supprimé » du CdC ne s'affiche que là où le nom se lit par relation sur
 * {@code utilisateur}, effet de l'anonymisation d'une seule ligne.</p>
 *
 * <p><b>Deux gardes avant tout effet de bord</b>, et dans cet ordre : le mot de passe
 * prouve l'identité, le mot recopié prouve l'intention. Un échec de l'une ou l'autre
 * ne laisse aucune trace d'écriture. Les vérifications précédent la première
 * mutation, elles ne la rattrapent pas.</p>
 *
 * <p><b>Ordre transactionnel</b> : capture de l'adresse, devis, fils et notifications,
 * abonnements à l'agenda, véhicules, compte, flush,
 * puis balayage des traces d'audit. Le flush n'est pas cosmétique. Sans lui, l'audit
 * JPA réécrirait {@code updated_by} avec l'adresse du membre <i>après</i> le passage
 * du balayage, et l'adresse réapparaîtrait sur la ligne qu'on vient de vider.</p>
 *
 * <p>Vit dans le module rgpd, aux côtés de l'export F22 : les deux servent des droits
 * de la même personne sur les mêmes données, partagent la re-authentification, et
 * dépendent déjà des modules identité et réservation sans qu'aucun ne dépende
 * d'eux.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("isAuthenticated()")
public class SuppressionCompteService {

    private static final Logger JOURNAL = LoggerFactory.getLogger(SuppressionCompteService.class);

    /**
     * Mot à recopier pour confirmer, un par langue de l'interface. Le service les tient
     * lui-même plutôt que l'i18n : l'écran affiche exactement ce que la garde attend, et
     * la garde reste testable sans contexte web. Elle accepte les trois mots, quelle que
     * soit la langue de la session : le mot prouve une intention, pas la langue choisie.
     * Une saisie en français demandée à un membre néerlandophone freinait l'exercice de
     * l'article 17 du RGPD.
     */
    private static final Map<String, String> MOTS_DE_CONFIRMATION =
            Map.of("fr", "SUPPRIMER", "nl", "VERWIJDEREN", "en", "DELETE");

    /** Mot français, repli de toute langue sans mot propre. */
    public static final String MOT_DE_CONFIRMATION = "SUPPRIMER";

    /** Mot à afficher dans la langue de l'écran. */
    public static String motDeConfirmation(Locale langue) {
        return MOTS_DE_CONFIRMATION.getOrDefault(langue.getLanguage(), MOT_DE_CONFIRMATION);
    }

    /**
     * Domaine réservé par la RFC 2606 : aucun serveur de messagerie ne peut l'héberger,
     * aucun envoi accidentel ne partira vers un compte anonymisé.
     */
    private static final String DOMAINE_ANONYME = "@supprime.invalid";

    private static final SecureRandom ALEA = new SecureRandom();

    private final UtilisateurRepository utilisateurs;
    private final VehiculeAnonymisationRepository vehicules;
    private final AvisRepository avis;
    private final DevisRepository devis;
    private final EchangesSuppressionRepository echanges;
    private final TracesAuditRepository tracesAudit;
    private final CodeSecoursRepository codesSecours;
    private final AbonnementAgendaRepository abonnementsAgenda;
    private final HistoriqueModificationsCompte historiqueCompte;
    private final PasswordEncoder encodeur;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;
    private final CommandeRepository commandes;
    private final RevocationSessions revocation;
    private final BlocagesSuppressionRepository blocages;
    private final DonneesDuMembreSuppressionRepository donnees;
    private final RdvRepository rendezVous;

    public SuppressionCompteService(UtilisateurRepository utilisateurs,
                                    VehiculeAnonymisationRepository vehicules,
                                    AvisRepository avis,
                                    DevisRepository devis,
                                    EchangesSuppressionRepository echanges,
                                    TracesAuditRepository tracesAudit,
                                    CodeSecoursRepository codesSecours,
                                    AbonnementAgendaRepository abonnementsAgenda,
                                    HistoriqueModificationsCompte historiqueCompte,
                                    PasswordEncoder encodeur,
                                    ApplicationEventPublisher evenements,
                                    Clock horloge,
                                    CommandeRepository commandes,
                                    RevocationSessions revocation,
                                    BlocagesSuppressionRepository blocages,
                                    DonneesDuMembreSuppressionRepository donnees,
                                    RdvRepository rendezVous) {
        this.commandes = commandes;
        this.revocation = revocation;
        this.blocages = blocages;
        this.donnees = donnees;
        this.rendezVous = rendezVous;
        this.utilisateurs = utilisateurs;
        this.vehicules = vehicules;
        this.avis = avis;
        this.devis = devis;
        this.echanges = echanges;
        this.tracesAudit = tracesAudit;
        this.codesSecours = codesSecours;
        this.abonnementsAgenda = abonnementsAgenda;
        this.historiqueCompte = historiqueCompte;
        this.encodeur = encodeur;
        this.evenements = evenements;
        this.horloge = horloge;
    }

    /** Commande payée dont une prestation n'est ni exécutée ni remboursée. */
    public record CommandeBloquante(UUID reference, String numero) {
    }

    /**
     * Tout ce qui suspend la suppression, pour l'écran : prestation payée non exécutée, commande
     * qui attend son paiement, dossier d'atelier ouvert, rétractation non traitée, remboursement
     * dû. Le formulaire ne s'affiche que sans blocage (règle 3), le service refuse aussi.
     */
    @Transactional(readOnly = true)
    public Blocages blocages(String email) {
        return utilisateurs.findByEmail(email)
                .map(membre -> new Blocages(
                        commandes.avecPrestationPayeeNonExecutee(membre.getId()).stream()
                                .map(commande -> new CommandeBloquante(commande.getReference(), commande.getNumero()))
                                .toList(),
                        objets(blocages.commandesAPayer(membre.getId())),
                        objets(blocages.dossiersOuverts(membre.getId())),
                        objets(blocages.retractationsEnAttente(membre.getId())),
                        objets(blocages.remboursementsDus(membre.getId()))))
                .orElse(new Blocages(List.of(), List.of(), List.of(), List.of(), List.of()));
    }

    private static List<ObjetBloquant> objets(List<BlocagesSuppressionRepository.ObjetBloquant> lus) {
        return lus.stream().map(lu -> new ObjetBloquant(lu.getReference(), lu.getNumero())).toList();
    }

    /** Dossier d'atelier ou commande qui suspend la suppression, avec de quoi y mener. */
    public record ObjetBloquant(UUID reference, String numero) {
    }

    /** Ce qui suspend la suppression du compte, par cause. */
    public record Blocages(List<CommandeBloquante> commandes, List<ObjetBloquant> aPayer,
                           List<ObjetBloquant> dossiers, List<ObjetBloquant> retractations,
                           List<ObjetBloquant> remboursements) {

        public boolean aucun() {
            return commandes.isEmpty() && aPayer.isEmpty() && dossiers.isEmpty()
                    && retractations.isEmpty() && remboursements.isEmpty();
        }
    }

    /**
     * Anonymise le compte du membre connecté et son parc, puis publie l'événement de
     * notification.
     *
     * <p>L'identité vient du contexte de sécurité, transmise par le contrôleur : il
     * n'existe aucun paramètre permettant de désigner un autre titulaire, donc aucune
     * URL par laquelle un membre viserait le compte d'autrui.</p>
     *
     * @param motDePasse   mot de passe du compte, re-authentification
     * @param confirmation mot recopié par le membre, l'un des trois de {@link #motDeConfirmation}
     * @throws RessourceIntrouvableException             adresse inconnue
     * @throws ReauthentificationEchoueeException        mot de passe incorrect
     * @throws ConfirmationSuppressionInvalideException  mot de confirmation absent ou faux
     * @throws PrestationPayeeNonExecuteeException       une commande payée porte une prestation
     *                                                   ni exécutée ni remboursée
     * @throws CommandeAPayerException                   une commande attend son paiement
     * @throws IllegalStateException                     compte déjà anonymisé, ou administrateur
     */
    @Transactional
    public void supprimer(String email, String motDePasse, String confirmation) {
        Utilisateur membre = utilisateurs.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));

        exigerMotDePasse(membre, motDePasse);
        exigerConfirmation(membre, confirmation);
        if (!commandes.avecPrestationPayeeNonExecutee(membre.getId()).isEmpty()) {
            throw new PrestationPayeeNonExecuteeException();
        }
        // Même raison pour une commande qui attend son paiement : la page du prestataire reste
        // ouverte après la fermeture de la session, et un paiement reçu après l'anonymisation
        // donnerait une facture sans nom ni adresse et une prestation impossible à faire exécuter.
        // Refus levé par le paiement ou par l'annulation à l'échéance (RM-21).
        if (!blocages.commandesAPayer(membre.getId()).isEmpty()) {
            throw new CommandeAPayerException();
        }
        // Refus temporaires, levés par le garage : un dossier ouvert sert encore à exécuter le
        // contrat (RGPD, art. 6.1.b et 17.1.a), une rétractation non traitée doit pouvoir
        // recevoir sa réponse et son remboursement (CDE, art. VI.50). Décision du 2026-11-26.
        if (!blocages.dossiersOuverts(membre.getId()).isEmpty()) {
            throw new DossierOuvertException();
        }
        if (!blocages.retractationsEnAttente(membre.getId()).isEmpty()) {
            throw new RetractationEnAttenteException();
        }
        // Un remboursement encore dû se convient avec le membre (virement avec son accord exprès,
        // CDE art. VI.50) : sans compte, ni le garage ni le membre ne pourraient y donner suite.
        if (!blocages.remboursementsDus(membre.getId()).isEmpty()) {
            throw new RemboursementDuException();
        }

        // Capture AVANT tout écrasement : après l'anonymisation, l'adresse réelle
        // n'existe plus nulle part et le courriel de confirmation n'aurait plus de
        // destinataire.
        String adresseReelle = membre.getEmail();
        CompteSupprimeEvent evenement =
                new CompteSupprimeEvent(adresseReelle, membre.getPrenom(), membre.getReference(),
                        membre.getLangue());

        // Textes libres d'abord, puis les rendez-vous à venir : leur annulation ne porte pas de
        // motif, le marqueur ne la recouvre donc pas.
        int textes = effacerLesTextesLibres(membre);
        int rendezVousAnnules = annulerLesRendezVousAVenir(membre);
        // Le panier en cours part, les lignes d'une commande restent avec elle.
        int lignesDuPanier = donnees.viderLePanier(membre.getId());
        // L'adresse IP des choix sans commande part. Celle de l'acceptation des conditions
        // générales liée à une commande reste, preuve du contrat (RGPD, art. 17.3.e).
        int adressesIp = donnees.effacerAdressesIpHorsCommande(membre.getId());
        // Les devis partent entiers : aucune obligation ne les fait conserver, et ils
        // recopient le nom, l'adresse et la plaque que l'anonymisation efface ailleurs.
        int devisSupprimes = devis.supprimerDuMembre(membre.getId());
        // Fils, messages et notifications partent aussi : leur texte est celui du membre ou
        // lui est adressé, et l'anonymisation du compte ne le viderait pas.
        int filsSupprimes = echanges.supprimerLesFils(membre.getId());
        int notificationsSupprimees = echanges.supprimerLesNotifications(membre.getId());
        // Les abonnements à l'agenda partent aussi, ce qui coupe l'adresse encore active :
        // un calendrier ne lirait plus rien d'un compte supprimé (F38).
        int abonnementsSupprimes = abonnementsAgenda.supprimerDuMembre(membre.getId());
        int supprimes = anonymiserLeParc(membre);
        int avisNeutralises = anonymiserLesAvis(membre);
        // Un ancien nom ou une ancienne adresse resterait lisible dans l'historique du
        // compte : les valeurs partent, le fait de la modification reste.
        int modifications = historiqueCompte.effacerValeurs(membre);
        membre.anonymiser(jetonEmail(membre), hachageInerte(), horloge.instant());
        // Le secret TOTP part avec anonymiser(). Les codes de secours encore valables
        // sont invalidés, et non supprimés : leur date reste la trace de leur fin.
        codesSecours.invaliderUtilisables(membre.getId(), horloge.instant());
        // Flush avant le balayage : voir TracesAuditRepository, l'ordre est imposé.
        utilisateurs.saveAndFlush(membre);
        int traces = nettoyerLesTracesDAudit(adresseReelle, membre.getEmail())
                + donnees.anonymiserLesRetraitsDeVehicules(membre.getId(), adresseReelle, membre.getEmail());
        // Les autres sessions du membre tombent avec son compte (CdC 5.2.3), comme à la
        // suspension et au changement de mot de passe : un second navigateur resté connecté
        // gardait l'accès à une identité effacée. Après les écritures, pour qu'un refus ne
        // déconnecte pas un compte qui existe encore. La session qui agit est fermée par le
        // contrôleur, après le commit.
        int sessions = revocation.revoquer(adresseReelle);

        // Journal sans donnée personnelle : la référence identifie la ligne, jamais
        // la personne. Une trace de suppression qui contiendrait le nom ou l'adresse
        // recréerait ce que la suppression vient d'effacer.
        JOURNAL.info("Compte {} anonymise : {} vehicule(s) supprime(s), {} devis supprime(s), "
                        + "{} fil(s) et {} notification(s) supprime(s), {} abonnement(s) agenda supprime(s), "
                        + "{} avis neutralise(s), "
                        + "{} modification(s) de compte videe(s), {} trace(s) d audit nettoyee(s), "
                        + "{} session(s) fermee(s), {} rendez-vous annule(s), {} ligne(s) de panier, "
                        + "{} adresse(s) IP, {} texte(s) libre(s) effaces.",
                membre.getReference(), supprimes, devisSupprimes, filsSupprimes,
                notificationsSupprimees, abonnementsSupprimes, avisNeutralises, modifications, traces, sessions,
                rendezVousAnnules, lignesDuPanier, adressesIp, textes);

        evenements.publishEvent(evenement);
    }

    // --- gardes -------------------------------------------------------------------------

    /**
     * Refus si le mot de passe fourni ne correspond pas à l'empreinte du compte.
     * Même mécanique que l'export F22 : la comparaison passe par l'encodeur du projet
     * (BCrypt, coût 12), le {@code null} vaut échec et non exception technique.
     */
    private void exigerMotDePasse(Utilisateur membre, String motDePasse) {
        if (motDePasse == null || motDePasse.isEmpty()
                || !encodeur.matches(motDePasse, membre.getMotDePasseHache())) {
            JOURNAL.warn("Suppression de compte refusee : re-authentification echouee pour {}",
                    membre.getReference());
            throw new ReauthentificationEchoueeException();
        }
    }

    /**
     * Refus si le mot de confirmation manque ou ne correspond à aucun des trois mots.
     * Comparaison sur la valeur nettoyée de ses espaces et sans casse : une dictée vocale
     * ou un clavier de téléphone écrit « Supprimer », et la casse n'ajoute rien à
     * l'intention que le mot recopié prouve déjà.
     */
    private void exigerConfirmation(Utilisateur membre, String confirmation) {
        if (confirmation == null || !MOTS_DE_CONFIRMATION.containsValue(
                confirmation.strip().toUpperCase(Locale.ROOT))) {
            JOURNAL.warn("Suppression de compte refusee : confirmation invalide pour {}",
                    membre.getReference());
            throw new ConfirmationSuppressionInvalideException();
        }
    }

    // --- anonymisation ------------------------------------------------------------------

    /**
     * Traite le parc du membre, véhicules supprimés logiquement compris : ils portent
     * encore leur plaque.
     *
     * <p><b>Écart assumé avec la lettre du CdC</b>, qui dit « suppression des
     * véhicules ». Un véhicule qu'un rendez-vous, une intervention, une réservation de
     * parking, une retenue de créneau ou une ligne de commande référence ne peut pas
     * disparaître sans emporter l'historique que la loi et le garage conservent (le
     * décompte est dans {@code VehiculeAnonymisationRepository}). Le patron est celui de RM-29
     * pour les prestations et pièces : suppression physique si rien ne référence,
     * anonymisation sinon. L'esprit du CdC (plus aucune donnée identifiante) est
     * tenu dans les deux cas.</p>
     *
     * <p>Les interventions conservées perdent leur note interne (A16), seul champ libre
     * de l'atelier qui porte sur la personne.</p>
     *
     * @return le nombre de véhicules réellement supprimés physiquement
     */
    private int anonymiserLeParc(Utilisateur membre) {
        // Avant le parc : un véhicule sans historique disparaît physiquement, et la
        // requête rattache les notes par le véhicule.
        vehicules.effacerNotesInternes(membre.getId());
        // Plaque, châssis et kilométrage relevés à la clôture des dossiers : ils partent
        // avec le véhicule. Les factures gardent les leurs, figés à l'émission.
        vehicules.effacerRelevesDeCloture(membre.getId());
        List<Vehicule> parc = vehicules.tousLesVehicules(membre.getId());
        int supprimes = 0;
        for (Vehicule vehicule : parc) {
            if (vehicules.nombreReferencesHistoriques(vehicule.getId()) == 0) {
                vehicules.supprimerPhysiquement(vehicule.getId());
                supprimes++;
            } else {
                vehicule.anonymiser(plaqueAnonyme(vehicule));
                vehicules.saveAndFlush(vehicule);
            }
        }
        return supprimes;
    }

    /**
     * Neutralise les commentaires d'avis de l'auteur (extension F23).
     *
     * <p><b>Le texte disparaît, la note reste.</b> Le commentaire est du champ libre :
     * le membre a pu y écrire son nom, sa plaque, le nom de son garagiste. La note est
     * un chiffre de 1 à 5, qui ne désigne personne : rattachée à une ligne dont
     * l'auteur porte désormais le jeton anonyme, elle n'est pas plus identifiante
     * après qu'avant. L'effacer fausserait des moyennes publiques déjà affichées, sans
     * rien ajouter au droit à l'effacement.</p>
     *
     * <p>L'avis reste <b>publié</b> : le dépublier ferait disparaître une mauvaise note
     * à la faveur d'une suppression de compte, ce qui serait une décision commerciale
     * déguisée en mesure de protection des données.</p>
     *
     * @return le nombre de commentaires réellement effacés
     */
    private int anonymiserLesAvis(Utilisateur membre) {
        List<Avis> aNeutraliser = avis.avecCommentaireDuMembre(membre.getId());
        aNeutraliser.forEach(Avis::anonymiserCommentaire);
        avis.saveAllAndFlush(aNeutraliser);
        return aNeutraliser.size();
    }

    /**
     * Textes libres écrits par le membre ou par le garage à son sujet : vidés quand le
     * membre les a écrits, remplacés par le marqueur quand le garage les a écrits et que leur
     * présence compte (motif d'annulation lu par le tableau de bord, décision d'une rétractation).
     * Aucun n'est imprimé sur une facture ni sur une note de crédit, qui gardent leurs colonnes.
     *
     * @return le nombre de textes effacés ou remplacés
     */
    private int effacerLesTextesLibres(Utilisateur membre) {
        Long id = membre.getId();
        String marqueur = Utilisateur.MARQUEUR_ANONYME;
        return donnees.effacerCommentairesDesRendezVous(id)
                + donnees.marquerMotifsDesRendezVous(id, marqueur)
                + donnees.effacerMotifsDesRetractations(id)
                + donnees.marquerDecisionsDesRetractations(id, marqueur)
                + donnees.marquerMessagesDesDossiers(id, marqueur)
                + donnees.marquerMotifsDesStatuts(id, marqueur);
    }

    /**
     * Rendez-vous à venir annulés (décision du 2026-11-26) : le créneau se libère pour les
     * autres clients et le garage n'attend plus personne. L'avis part au garage seul, après la
     * validation, par l'origine de l'événement.
     *
     * @return le nombre de rendez-vous annulés
     */
    private int annulerLesRendezVousAVenir(Utilisateur membre) {
        Instant maintenant = horloge.instant();
        List<Rdv> aVenir = rendezVous.aVenirDuMembre(membre.getId(), maintenant);
        for (Rdv rdv : aVenir) {
            rdv.annulerALaSuppressionDuCompte(maintenant);
            rendezVous.saveAndFlush(rdv);
            evenements.publishEvent(new RdvStatutModifieEvent(rdv.getReference(),
                    RdvStatutModifieEvent.Origine.SUPPRESSION_DU_COMPTE, null));
        }
        return aVenir.size();
    }

    private int nettoyerLesTracesDAudit(String adresseReelle, String jeton) {
        Integer modifiees = tracesAudit.anonymiser(adresseReelle, jeton);
        return modifiees == null ? 0 : modifiees;
    }

    /**
     * Adresse de substitution, unique et non routable. L'identifiant technique la rend
     * unique : {@code uq_utilisateur_email} porte sur toute la table, sans exception
     * pour les lignes supprimées logiquement. Conséquence <b>voulue</b> : l'adresse
     * réelle redevient libre, la personne peut se réinscrire.
     */
    private static String jetonEmail(Utilisateur membre) {
        return "anonyme-" + membre.getId() + DOMAINE_ANONYME;
    }

    /**
     * Plaque de substitution, unique parmi les véhicules non supprimés logiquement
     * ({@code uq_vehicule_plaque_active}). Quinze caractères au plus, la colonne ne
     * va pas au-delà.
     */
    private static String plaqueAnonyme(Vehicule vehicule) {
        return "ANON-" + vehicule.getId();
    }

    /**
     * Empreinte BCrypt d'un secret aléatoire immédiatement perdu.
     *
     * <p>Un vrai hachage et non une constante : la colonne fait soixante caractères et
     * l'encodeur compare des empreintes au format attendu. Une chaîne hors format
     * ferait échouer la vérification sur une exception technique au lieu d'un refus
     * propre. Le secret n'est stocké nulle part et n'est jamais retourné : plus
     * personne, y compris le garage, ne peut se connecter à ce compte.</p>
     */
    private String hachageInerte() {
        byte[] secret = new byte[32];
        ALEA.nextBytes(secret);
        return encodeur.encode(Base64.getEncoder().encodeToString(secret));
    }
}
