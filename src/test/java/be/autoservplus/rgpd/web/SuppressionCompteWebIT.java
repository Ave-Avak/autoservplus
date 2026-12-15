package be.autoservplus.rgpd.web;

import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.SocleIntegration;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Suppression de compte par le chemin HTTP (F23) : ce que seule la couche web peut
 * prouver, l'impossibilité de viser le compte d'autrui, le refus sans confirmation,
 * et la révocation effective de la session.
 *
 * <p>Séparé de {@code SuppressionCompteIT}, qui exerce le service : celui-ci doit
 * pouvoir compiler et passer sans contrôleur ni configuration de sécurité, pour que
 * le commit qui livre l'anonymisation porte lui-même sa preuve.</p>
 *
 * <p>Volontairement <b>sans</b> {@code @Transactional} de classe : la révocation de
 * session et l'invalidation côté serveur ne se constatent qu'après un vrai cycle de
 * requête. Conséquence : les données restent en base du conteneur, d'où les adresses
 * uniques par test.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Suppression de compte par le web (integration)")
class SuppressionCompteWebIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final String MOT_DE_PASSE = "MonMotDePasse2026!";

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private PasswordEncoder encodeur;
    @Autowired private TransactionTemplate transactions;
    @Autowired private SessionRegistry registre;
    @Autowired private JdbcTemplate jdbc;

    /** Membre neuf, adresse unique : la classe ne rollbacke pas. */
    private Utilisateur membre() {
        String email = "web-" + COMPTEUR.getAndIncrement() + "@exemple.be";
        return transactions.execute(statut -> {
            Utilisateur nouveau = new Utilisateur(email, encodeur.encode(MOT_DE_PASSE),
                    "Dupont", "Marie", TypeUtilisateur.MEMBRE);
            nouveau.confirmerAdresseEmail();
            return utilisateurs.saveAndFlush(nouveau);
        });
    }

    private Utilisateur recharger(Long id) {
        return transactions.execute(statut -> utilisateurs.findById(id).orElseThrow());
    }

    @Test
    @DisplayName("un membre ne peut pas viser le compte d'un autre")
    void pasDeSuppressionDAutrui() throws Exception {
        Utilisateur marie = membre();
        Utilisateur jean = membre();

        // Il n'existe aucun paramètre d'URL désignant un titulaire : le POST ne
        // porte que le mot de passe et la confirmation, l'identité vient du
        // contexte. Jean ne peut donc supprimer que son propre compte, et son mot
        // de passe ne deverrouille pas celui de Marie.
        mvc.perform(post("/supprimer-mon-compte").with(user(jean.getEmail())).with(csrf())
                        .param("motDePasse", MOT_DE_PASSE)
                        .param("confirmation", "SUPPRIMER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/compte-supprime"));

        assertThat(recharger(marie.getId()).estAnonymise()).isFalse();
        assertThat(recharger(jean.getId()).estAnonymise()).isTrue();
    }

    @Test
    @DisplayName("le POST refuse sans confirmation et ne touche rien")
    void refusSansConfirmation() throws Exception {
        Utilisateur marie = membre();

        mvc.perform(post("/supprimer-mon-compte").with(user(marie.getEmail())).with(csrf())
                        .param("motDePasse", MOT_DE_PASSE))
                .andExpect(redirectedUrl("/supprimer-mon-compte?erreur=confirmation"));

        assertThat(recharger(marie.getId()).estAnonymise()).isFalse();
    }

    @Test
    @DisplayName("le POST refuse sur un mauvais mot de passe et ne touche rien")
    void refusMotDePasse() throws Exception {
        Utilisateur marie = membre();

        mvc.perform(post("/supprimer-mon-compte").with(user(marie.getEmail())).with(csrf())
                        .param("motDePasse", "mauvais")
                        .param("confirmation", "SUPPRIMER"))
                .andExpect(redirectedUrl("/supprimer-mon-compte?erreur=motdepasse"));

        assertThat(recharger(marie.getId()).estAnonymise()).isFalse();
    }

    @Test
    @DisplayName("la session est invalidee : l'acces est revoque avec le compte")
    void sessionRevoquee() throws Exception {
        Utilisateur marie = membre();

        HttpSession session = mvc.perform(post("/supprimer-mon-compte")
                        .with(user(marie.getEmail())).with(csrf())
                        .param("motDePasse", MOT_DE_PASSE)
                        .param("confirmation", "SUPPRIMER"))
                .andExpect(redirectedUrl("/compte-supprime"))
                .andReturn().getRequest().getSession(false);

        // SecurityContextLogoutHandler invalide la session côté serveur. Sans cela,
        // l'onglet reste ouvert sur un compte supposé effacé : un accès vivant sur
        // une identité qui n'existe plus.
        assertThat(session == null || !estValide(session))
                .as("La session doit etre morte apres la suppression")
                .isTrue();
    }

    @Test
    @DisplayName("dossier ouvert : l'écran dit pourquoi sans montrer le formulaire, et l'envoi est refusé")
    void dossierOuvertBloqueLaSuppression() throws Exception {
        Utilisateur marie = membre();
        Long vehicule = jdbc.queryForObject("INSERT INTO vehicule (reference, membre_id, plaque, marque, modele, "
                + "motorisation) VALUES (gen_random_uuid(), ?, ?, 'VW', 'Golf', 'DIESEL') RETURNING id",
                Long.class, marie.getId(), "1-SUP-" + marie.getId());
        jdbc.update("INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva) "
                + "VALUES (?, ?, 'EN_COURS', 0)", "INT-SUP-" + marie.getId(), vehicule);

        String page = mvc.perform(get("/supprimer-mon-compte").with(user(marie.getEmail())).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("INT-SUP-" + marie.getId())
                .contains("ni terminée ni annulée")
                .doesNotContain("name=\"motDePasse\"");

        mvc.perform(post("/supprimer-mon-compte")
                        .with(user(marie.getEmail())).with(csrf())
                        .param("motDePasse", MOT_DE_PASSE)
                        .param("confirmation", "SUPPRIMER"))
                .andExpect(redirectedUrl("/supprimer-mon-compte?erreur=dossier"));
        assertThat(recharger(marie.getId()).estAnonymise()).isFalse();
    }

    @Test
    @DisplayName("commande à payer : l'écran mène à la commande sans montrer le formulaire, et l'envoi est refusé")
    void commandeAPayerBloqueLaSuppression() throws Exception {
        Utilisateur marie = membre();
        String reference = jdbc.queryForObject("""
                INSERT INTO commande (numero, membre_id, statut, montant_htva, montant_tva, montant_tvac)
                VALUES (?, ?, 'EN_ATTENTE_PAIEMENT', 10, 2.10, 12.10) RETURNING reference::text""",
                String.class, "CMD-PAY-" + marie.getId(), marie.getId());

        String page = mvc.perform(get("/supprimer-mon-compte").with(user(marie.getEmail())).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("CMD-PAY-" + marie.getId())
                .contains("/commandes/" + reference)
                .contains("attend votre paiement")
                .doesNotContain("name=\"motDePasse\"");

        mvc.perform(post("/supprimer-mon-compte")
                        .with(user(marie.getEmail())).with(csrf())
                        .param("motDePasse", MOT_DE_PASSE)
                        .param("confirmation", "SUPPRIMER"))
                .andExpect(redirectedUrl("/supprimer-mon-compte?erreur=paiement"));
        assertThat(recharger(marie.getId()).estAnonymise()).isFalse();
    }

    @Test
    @DisplayName("deux navigateurs : la suppression faite dans le premier déconnecte le second")
    void autreSessionDeconnectee() throws Exception {
        Utilisateur marie = membre();
        String idSecondNavigateur = "second-navigateur-" + marie.getId();
        registre.registerNewSession(idSecondNavigateur, new User(marie.getEmail(), "x", List.of()));

        mvc.perform(post("/supprimer-mon-compte")
                        .with(user(marie.getEmail())).with(csrf())
                        .param("motDePasse", MOT_DE_PASSE)
                        .param("confirmation", "SUPPRIMER"))
                .andExpect(redirectedUrl("/compte-supprime"));

        assertThat(registre.getSessionInformation(idSecondNavigateur).isExpired())
                .as("la session du second navigateur est fermée").isTrue();
        // Sa requête suivante est renvoyée à la connexion, comme après une suspension.
        mvc.perform(get("/mon-compte").session(new MockHttpSession(null, idSecondNavigateur)))
                .andExpect(redirectedUrl("/connexion?session-fermee"));
    }

    private static boolean estValide(HttpSession session) {
        try {
            session.getAttributeNames();
            return true;
        } catch (IllegalStateException deja) {
            return false;
        }
    }
}
