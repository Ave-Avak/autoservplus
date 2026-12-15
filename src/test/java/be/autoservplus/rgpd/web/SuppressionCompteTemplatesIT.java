package be.autoservplus.rgpd.web;

import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Rendu réel des écrans de suppression de compte (F23) contre le contexte Spring
 * complet : c'est ici qu'une clé i18n manquante se voit, pas dans un
 * {@code @WebMvcTest} qui court-circuite le gabarit.
 *
 * <p>Les requêtes fixent la locale : MockMvc est anglophone par défaut, et un test
 * qui ne la fixerait pas ne prouverait rien sur les fichiers FR et NL.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(username = "marie@exemple.be")
@DisplayName("Ecrans de suppression de compte (integration)")
class SuppressionCompteTemplatesIT extends SocleIntegration {

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;

    @BeforeEach
    void setUp() {
        utilisateurs.save(new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie",
                TypeUtilisateur.MEMBRE));
    }

    @Test
    @DisplayName("l'ecran annonce ce qui est efface ET ce qui est conserve")
    void ecranEnFrancais() throws Exception {
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Supprimer mon compte")))
                // Dire la conservation comptable AVANT l'action : une page qui
                // promettrait un effacement total serait fausse.
                .andExpect(content().string(containsString("sept ans")))
                .andExpect(content().string(containsString("irréversible")))
                // Le mot à recopier vient du service, pas d'une copie du gabarit.
                .andExpect(content().string(containsString("SUPPRIMER")))
                // Rappel de portabilité : exporter avant d'effacer.
                .andExpect(content().string(containsString("/mes-donnees")))
                .andExpect(content().string(not(containsString("??suppression"))));
    }

    @Test
    @DisplayName("l'ecran se rend aussi en neerlandais et en anglais")
    void ecranDansLesTroisLangues() throws Exception {
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.of("nl")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Mijn account verwijderen")))
                // Le mot de la langue de l'écran, et plus le mot français.
                .andExpect(content().string(containsString("Typ VERWIJDEREN om te bevestigen")))
                .andExpect(content().string(not(containsString("SUPPRIMER"))))
                .andExpect(content().string(not(containsString("??suppression"))));

        mvc.perform(get("/supprimer-mon-compte").locale(Locale.ENGLISH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Delete my account")))
                .andExpect(content().string(containsString("right to erasure")))
                .andExpect(content().string(containsString("Type DELETE to confirm")))
                .andExpect(content().string(not(containsString("??suppression"))));
    }

    @Test
    @DisplayName("un code d'erreur inconnu n'affiche rien plutot qu'une page en erreur")
    void codeErreurInconnu() throws Exception {
        // L'URL est modifiable à la main : un code inventé ne doit pas casser l'écran.
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.FRENCH)
                        .param("erreur", "inconnu"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("message-erreur"))));
    }

    @Test
    @DisplayName("chaque code de refus a son message traduit")
    void messagesDeRefus() throws Exception {
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.FRENCH)
                        .param("erreur", "motdepasse"))
                .andExpect(content().string(containsString("Mot de passe incorrect")));
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.FRENCH)
                        .param("erreur", "confirmation"))
                .andExpect(content().string(containsString("Confirmation absente")));
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.FRENCH)
                        .param("erreur", "impossible"))
                .andExpect(content().string(containsString("ne peut pas être supprimé")));
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.FRENCH)
                        .param("erreur", "dossier"))
                .andExpect(content().string(containsString("une intervention sur votre véhicule est en cours")));
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.FRENCH)
                        .param("erreur", "retractation"))
                .andExpect(content().string(containsString("pas encore été traitée par le garage")));
        mvc.perform(get("/supprimer-mon-compte").locale(Locale.FRENCH)
                        .param("erreur", "paiement"))
                .andExpect(content().string(containsString("une commande attend votre paiement")));
    }

    @Test
    @DisplayName("la page de confirmation est PUBLIQUE : la session vient d'etre invalidee")
    void confirmationAccessibleSansSession() throws Exception {
        // À l'instant où elle s'affiche, le compte n'existe plus. Une page
        // authentifiée renverrait vers un formulaire de connexion que plus aucun
        // identifiant ne satisfait.
        mvc.perform(get("/compte-supprime").with(anonymous()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Votre compte a été supprimé")))
                .andExpect(content().string(not(containsString("??suppression"))));

        mvc.perform(get("/compte-supprime").with(anonymous()).locale(Locale.of("nl")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Uw account is verwijderd")));
    }
}
