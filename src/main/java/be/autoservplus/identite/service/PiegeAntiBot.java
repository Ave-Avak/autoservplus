package be.autoservplus.identite.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Deux contrôles passifs sur les formulaires publics : un champ piège et un délai
 * minimal de soumission.
 *
 * <h2>Ce qu'ils valent, et ce qu'ils ne valent pas</h2>
 *
 * <p>Ils arrêtent les robots simples (ceux qui remplissent tous les champs d'un
 * formulaire et le postent aussitôt) et <b>rien d'autre</b>. Un robot écrit pour ce
 * site les contourne en une ligne. Ils sont la première couche d'un dispositif dont
 * Turnstile est la seconde, et la limitation de débit la troisième. Aucune ne suffit
 * seule.</p>
 *
 * <p>Leur intérêt tient à ce qu'ils ne coûtent rien au visiteur : ni épreuve, ni
 * tiers, ni donnée supplémentaire. Une couche invisible qui elimine le bruit de fond
 * laisse aux couches suivantes moins de travail.</p>
 *
 * <h2>Le champ piège</h2>
 *
 * <p>Un champ de formulaire ordinaire, masqué par le CSS et retiré du parcours
 * d'accessibilité. Un humain ne le voit pas et ne le remplit pas. Un robot qui
 * remplit tout le trahit. Le nom du champ évite délibérément {@code honeypot} et
 * consorts, qu'un robot pourrait reconnaître : {@code societe} passe pour un champ
 * métier plausible sur un site de garage.</p>
 *
 * <p><b>Accessibilité</b> : le champ porte {@code autocomplete="off"},
 * {@code tabindex="-1"} et {@code aria-hidden="true"}. Sans cela un lecteur d'écran
 * l'annoncerait et un gestionnaire de mots de passe pourrait le remplir : le piège se
 * refermerait sur les utilisateurs qu'il est censé servir.</p>
 *
 * <h2>Le délai minimal</h2>
 *
 * <p>Le formulaire porte l'horodatage de son affichage. Une soumission plus rapide que
 * {@link #DELAI_MINIMAL} n'a pas été saisie par un humain. Le seuil est volontairement
 * bas : il s'agit d'écarter la soumission instantanée, pas de mesurer une vitesse de
 * frappe. Un utilisateur rapide, ou qui colle des valeurs depuis un gestionnaire de
 * mots de passe, ne doit jamais être refusé.</p>
 *
 * <p>L'horodatage n'est ni signé ni chiffré : le falsifier est trivial. Le signer
 * donnerait une fausse impression de solidité pour une couche qui n'en revendique
 * aucune : c'est Turnstile qui porte la résistance à un adversaire déterminé.</p>
 */
@Service
public class PiegeAntiBot {

    private static final Logger JOURNAL = LoggerFactory.getLogger(PiegeAntiBot.class);

    /** Nom du champ piège, employé par les gabarits et par les tests. */
    public static final String CHAMP_PIEGE = "societe";

    /** Nom du champ portant l'horodatage d'affichage. */
    public static final String CHAMP_HORODATAGE = "affiche";

    /**
     * Seuil sous lequel une soumission n'est pas humaine. Trois secondes : de quoi
     * écarter la soumission instantanée sans jamais gêner quelqu'un qui colle ses
     * valeurs depuis un gestionnaire de mots de passe.
     */
    public static final Duration DELAI_MINIMAL = Duration.ofSeconds(3);

    private final Clock horloge;
    private final boolean actif;

    public PiegeAntiBot(Clock horloge,
                        @Value("${autoservplus.securite.antibot.passif-actif:true}") boolean actif) {
        this.horloge = horloge;
        this.actif = actif;
    }

    /** Horodatage à poser dans le formulaire au moment de l'afficher. */
    public long horodatageActuel() {
        return horloge.instant().toEpochMilli();
    }

    /**
     * Dit si la soumission a l'allure d'un envoi automatique.
     *
     * @param piege      valeur du champ piège. Toute valeur non vide condamne
     * @param horodatage valeur du champ d'horodatage, telle que reçue, illisible ou
     *                   absente, elle est traitée comme suspecte : un formulaire
     *                   légitime la porte toujours
     */
    public boolean soumissionAutomatique(String piege, String horodatage) {
        if (!actif) {
            return false;
        }
        if (piege != null && !piege.isBlank()) {
            JOURNAL.info("Soumission ecartee : champ piege rempli.");
            return true;
        }
        if (tropRapide(horodatage)) {
            JOURNAL.info("Soumission ecartee : formulaire renvoye en moins de {} secondes.",
                    DELAI_MINIMAL.toSeconds());
            return true;
        }
        return false;
    }

    private boolean tropRapide(String horodatage) {
        if (horodatage == null || horodatage.isBlank()) {
            return true;
        }
        long affiche;
        try {
            affiche = Long.parseLong(horodatage.trim());
        } catch (NumberFormatException illisible) {
            return true;
        }
        // Un horodatage dans le futur ne vient pas d'un formulaire servi par ce site :
        // il a été fabriqué. Le traiter comme « assez ancien » laisserait passer la
        // falsification la plus évidente.
        Instant maintenant = horloge.instant();
        Instant affichage = Instant.ofEpochMilli(affiche);
        return affichage.isAfter(maintenant)
                || affichage.isAfter(maintenant.minus(DELAI_MINIMAL));
    }
}
