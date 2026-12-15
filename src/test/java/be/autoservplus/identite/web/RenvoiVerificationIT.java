package be.autoservplus.identite.web;

import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.identite.service.PiegeAntiBot;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Renvoi du courriel de vérification, de bout en bout.
 *
 * <p>Test d'intégration et non {@code @WebMvcTest} : le défaut à corriger était qu'une
 * méthode de service existait sans qu'aucun écran ne l'atteigne. Un test à doublures
 * aurait vérifié la méthode (celle-la était déjà verte) sans jamais dire qu'elle
 * était inatteignable. C'est le rendu HTTP complet qui fait foi.</p>
 *
 * <p>{@code Accept-Language: fr} est fixé partout : sans cela ces cas dépendraient de
 * la langue de la machine de build.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Renvoi du courriel de verification (integration)")
class RenvoiVerificationIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final String MOT_DE_PASSE = "MotDePasseSolide2026!";

    /**
     * IP fixe et propre à cette classe : le plafond de débit compte par adresse IP, et
     * MockMvc attribue {@code 127.0.0.1} à tout le monde. Sans cette épingle, les cas
     * de classes différentes se partageraient un budget et se feraient échouer
     * mutuellement. Plage réservée à la documentation (RFC 5737).
     */
    private static final String IP = "203.0.113.42";

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private PasswordEncoder encodeur;

    @Nested
    @DisplayName("Ecrans reellement servis")
    class Servis {

        /**
         * Anonyme, et pas seulement « non authentifié » : le membre visé ici est
         * précisément celui qui ne PEUT pas se connecter, faute d'avoir activé son
         * compte. Un écran protégé serait inaccessible à son unique destinataire.
         */
        @Test
        @DisplayName("le formulaire est ouvert sans compte")
        void formulaireOuvert() throws Exception {
            mvc.perform(get("/inscription/renvoyer-verification")
                            .with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("text/html"))
                    .andExpect(content().string(containsString(
                            "action=\"/inscription/renvoyer-verification\"")));
        }

        /**
         * Le lien depuis la connexion est la moitié utile de la fonctionnalité : sans
         * lui l'écran existe mais reste introuvable, exactement le défaut que ce lot
         * corrige, déplacé d'un cran.
         */
        @Test
        @DisplayName("la page de connexion y mene")
        void connexionPorteLeLien() throws Exception {
            mvc.perform(get("/connexion").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(containsString("/inscription/renvoyer-verification")));
        }

        /**
         * Second point d'entrée, et le plus naturel : un jeton expiré (24 h) atterrit
         * sur cet écran, et c'est exactement la que le renvoi doit être proposé.
         */
        @Test
        @DisplayName("l echec de verification y mene aussi")
        void echecDeVerificationPorteLeLien() throws Exception {
            mvc.perform(get("/inscription/verification").param("jeton", "jeton-qui-n-existe-pas")
                            .with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(containsString("/inscription/renvoyer-verification")));
        }
    }

    @Nested
    @DisplayName("Neutralite de la reponse")
    class Neutralite {

        /**
         * LE cas qui compte. Les trois situations (adresse inconnue, adresse déjà
         * vérifiée, renvoi réellement effectué) doivent produire la MÊME page. Si
         * elles différaient, ce formulaire public deviendrait un oracle d'existence de
         * compte : il suffirait de le soumettre en boucle pour énumérer les membres.
         *
         * <p>La comparaison porte sur le corps ENTIER, jetons CSRF neutralisés : eux
         * seuls varient légitimement d'une requête a l'autre. Comparer trois fragments
         * choisis à la main laisserait passer une différence ailleurs dans la page.</p>
         */
        @Test
        @DisplayName("inconnue, deja verifiee et renvoi effectif rendent la meme page")
        void troisSituationsIndiscernables() throws Exception {
            String inconnue = corpsApresDemande("inconnu-" + COMPTEUR.getAndIncrement() + "@exemple.be");
            String dejaVerifiee = corpsApresDemande(creerMembre(true));
            String renvoiEffectif = corpsApresDemande(creerMembre(false));

            assertThat(dejaVerifiee).isEqualTo(inconnue);
            assertThat(renvoiEffectif).isEqualTo(inconnue);
        }

        /**
         * L'adresse soumise n'est même pas reaffichee. La reafficher ne dirait rien de
         * plus à son titulaire (il vient de la taper) mais elle ferait de la page un
         * echo exploitable, et rendrait la comparaison ci-dessus impossible à tenir.
         */
        @Test
        @DisplayName("la page n echo pas l adresse soumise")
        void adresseNonReaffichee() throws Exception {
            String email = "echo-" + COMPTEUR.getAndIncrement() + "@exemple.be";

            assertThat(corpsApresDemande(email)).doesNotContain(email);
        }

        @Test
        @DisplayName("une adresse vide ne provoque aucune erreur visible")
        void adresseVideAcceptee() throws Exception {
            mvc.perform(post("/inscription/renvoyer-verification").param(PiegeAntiBot.CHAMP_HORODATAGE, affiche()).param("email", "")
                            .with(anonymous()).with(csrf()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("Effet reel sur le compte")
    class Effet {

        /**
         * La neutralité de l'écran ne doit pas se payer d'une inaction : le compte non
         * vérifié reçoit bien un jeton NEUF. Vérifié en base et non sur la page : la
         * page, elle, a justement pour consigne de n'en rien dire.
         */
        @Test
        @DisplayName("un compte non verifie recoit un nouveau jeton")
        void jetonRegenere() throws Exception {
            String email = creerMembre(false);
            String jetonInitial = utilisateurs.findByEmail(email).orElseThrow()
                    .getJetonVerificationHache();

            corpsApresDemande(email);

            Utilisateur apres = utilisateurs.findByEmail(email).orElseThrow();
            assertThat(apres.getJetonVerificationHache()).isNotNull().isNotEqualTo(jetonInitial);
            assertThat(apres.isEmailVerifie()).isFalse();
        }

        /**
         * Le pendant du cas précédent : un compte déjà vérifié ne doit pas voir son état
         * bouger. Sans ce cas, une implémentation qui regenererait un jeton pour tout le
         * monde passerait le test de neutralité sans que rien ne le signale.
         */
        @Test
        @DisplayName("un compte deja verifie n est pas modifie")
        void compteVerifieIntact() throws Exception {
            String email = creerMembre(true);

            corpsApresDemande(email);

            Utilisateur apres = utilisateurs.findByEmail(email).orElseThrow();
            assertThat(apres.isEmailVerifie()).isTrue();
        }
    }

    /** Corps de la réponse, jetons CSRF neutralisés : eux seuls varient légitimement. */
    private String corpsApresDemande(String email) throws Exception {
        String corps = mvc.perform(post("/inscription/renvoyer-verification").param(PiegeAntiBot.CHAMP_HORODATAGE, affiche()).param("email", email)
                        .with(anonymous()).with(csrf()).header("Accept-Language", "fr")
                        .with(brute -> {
                            brute.setRemoteAddr(IP);
                            return brute;
                        }))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return corps.replaceAll("name=\"_csrf\" value=\"[^\"]*\"", "name=\"_csrf\" value=\"X\"");
    }

    private String creerMembre(boolean verifie) {
        String email = "renvoi-" + COMPTEUR.getAndIncrement() + "@exemple.be";
        Utilisateur membre = new Utilisateur(email, encodeur.encode(MOT_DE_PASSE),
                "Test", "Alex", TypeUtilisateur.MEMBRE);
        if (verifie) {
            membre.confirmerAdresseEmail();
            membre.setStatut(StatutUtilisateur.ACTIF);
        } else {
            membre.enregistrerJetonVerification("jeton-initial-" + COMPTEUR.getAndIncrement(),
                    Instant.now().plusSeconds(3600));
        }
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
