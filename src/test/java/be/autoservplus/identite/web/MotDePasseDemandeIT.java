package be.autoservplus.identite.web;

import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.identite.service.PiegeAntiBot;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Neutralité du formulaire public de réinitialisation de mot de passe.
 *
 * <p>Ce formulaire est anonyme : tout ce qui distingue une adresse servie d'une
 * adresse inconnue en fait un oracle d'existence de compte, donc un moyen d'énumérer
 * les membres. Le service portait déjà cette neutralité. Le contrôleur la rompait en
 * renvoyant l'adresse saisie au modèle.</p>
 *
 * <p>Test d'intégration et non {@code @WebMvcTest} : c'est le HTML réellement rendu
 * qui doit taire l'adresse, et un test à doublures ne rendrait aucun HTML. Même
 * raisonnement que {@link RenvoiVerificationIT}, dont ce parcours est le jumeau.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Demande de reinitialisation de mot de passe (integration)")
class MotDePasseDemandeIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final String MOT_DE_PASSE = "MotDePasseSolide2026!";

    /**
     * IP fixe et propre à cette classe. Le plafond de débit des formulaires publics
     * compte par adresse IP. Sans cette épingle, tous les cas de tous les tests
     * partageraient le budget de {@code 127.0.0.1}, que MockMvc attribue par défaut,
     * et un cas ajouté plus tard ferait échouer un cas écrit avant lui.
     * {@code 203.0.113.0/24} est la plage réservée à la documentation (RFC 5737).
     */
    private static final String IP = "203.0.113.41";

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private PasswordEncoder encodeur;

    @Test
    @DisplayName("l'adresse soumise n'est jamais reaffichee")
    void adresseJamaisReaffichee() throws Exception {
        String email = creerMembreActif();

        assertThat(corpsApresDemande(email)).doesNotContain(email);
        // Une adresse inconnue non plus : sinon un lien forgé menant ici donnerait à
        // n'importe quelle saisie l'apparence d'une confirmation émise par le site.
        String inconnue = adresseInconnue();
        assertThat(corpsApresDemande(inconnue)).doesNotContain(inconnue);
    }

    /**
     * Le cas qui fait le travail. Comparer les deux corps, et pas seulement vérifier
     * que chacun tait son adresse : une page qui dirait « compte introuvable » sans
     * citer l'adresse passerait le cas précédent tout en restant un oracle parfait.
     */
    @Test
    @DisplayName("adresse connue et adresse inconnue rendent exactement la meme page")
    void memePageDansLesDeuxCas() throws Exception {
        String email = creerMembreActif();

        assertThat(corpsApresDemande(email)).isEqualTo(corpsApresDemande(adresseInconnue()));
    }

    /**
     * Le pendant : la neutralité ne doit pas être obtenue en ne faisant rien. Une
     * adresse servie voit son jeton posé, une inconnue ne crée évidemment rien : la
     * différence existe en base, elle ne sort simplement pas par la réponse.
     */
    @Test
    @DisplayName("le compte existant recoit bien un jeton, la neutralite n'est pas de l'inaction")
    void laNeutraliteNEstPasDeLInaction() throws Exception {
        String email = creerMembreActif();
        assertThat(utilisateurs.findByEmail(email).orElseThrow()
                .getJetonReinitialisationHache()).isNull();

        corpsApresDemande(email);

        assertThat(utilisateurs.findByEmail(email).orElseThrow()
                .getJetonReinitialisationHache()).isNotNull();
    }

    /**
     * Corps de la réponse, <b>jetons CSRF neutralisés</b> : ils changent à chaque
     * requête pour des raisons qui n'ont rien à voir avec la neutralité, et les
     * comparer ferait échouer le test pour la seule différence légitime entre deux
     * réponses. La normalisation est écrite ici, en clair, plutôt que cachee dans un
     * utilitaire : ce qu'un test de neutralité choisit d'ignorer fait partie de ce
     * qu'il affirme.
     */
    private String corpsApresDemande(String email) throws Exception {
        String corps = mvc.perform(post("/mot-de-passe/oublie").param(PiegeAntiBot.CHAMP_HORODATAGE, affiche()).param("email", email)
                        .with(anonymous()).with(csrf()).header("Accept-Language", "fr")
                        .with(brute -> {
                            brute.setRemoteAddr(IP);
                            return brute;
                        }))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return corps.replaceAll("name=\"_csrf\" value=\"[^\"]*\"", "name=\"_csrf\" value=\"X\"");
    }

    /**
     * Adresse inconnue NEUVE à chaque appel. Une constante partagée verrait son quota
     * de débit consommé par les cas précédents : le dernier à s'exécuter recevrait la
     * page de plafond quand son terme de comparaison recevrait celle du succès, et la
     * comparaison de neutralité échouerait pour une raison étrangère à la neutralité.
     */
    private String adresseInconnue() {
        return "personne-sans-compte-" + COMPTEUR.getAndIncrement() + "@exemple.be";
    }

    private String creerMembreActif() {
        String email = "reinit-" + COMPTEUR.getAndIncrement() + "@exemple.be";
        Utilisateur membre = new Utilisateur(email, encodeur.encode(MOT_DE_PASSE),
                "Test", "Alex", TypeUtilisateur.MEMBRE);
        membre.confirmerAdresseEmail();
        membre.setStatut(StatutUtilisateur.ACTIF);
        return utilisateurs.save(membre).getEmail();
    }

    /**
     * Horodatage d'affichage d'un formulaire, placé assez loin dans le passé pour
     * satisfaire le délai minimal de {@code PiegeAntiBot} sans faire attendre le test.
     * Un formulaire servi par l'application porte ce champ. Ne pas l'envoyer
     * reviendrait à tester un robot.
     */
    private static String affiche() {
        return String.valueOf(System.currentTimeMillis()
                - PiegeAntiBot.DELAI_MINIMAL.plusSeconds(7).toMillis());
    }

}
