package be.autoservplus.api.web;

import be.autoservplus.api.service.ClefsApiService;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Écran des clés d'API (D1, Q-S-8) contre le contexte complet : la clé n'est montrée
 * qu'une fois et ne passe jamais par la session, un second envoi du formulaire est refusé,
 * la base n'en garde que l'empreinte, la révocation est définitive, le journal d'audit
 * garde qui a créé et révoqué, et l'écran reste fermé à un membre.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Clés d'API au back-office (integration)")
class AdminClesApiIT extends SocleIntegration {

    private static final Pattern CLEF = Pattern.compile("asp_[A-Za-z0-9_-]{43}");
    private static final Pattern JETON = Pattern.compile("name=\"jeton\" value=\"([0-9a-f-]{36})\"");
    private static final String GERANT = "gerant.cles@exemple.be";
    private static final String ASSOCIE = "associe.cles@exemple.be";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UtilisateurRepository utilisateurs;

    @BeforeEach
    void baseVide() {
        // TRUNCATE et non DELETE : une clé ne se supprime pas (V86), le déclencheur de ligne
        // le refuse. La base est dédiée à la classe.
        jdbc.update("TRUNCATE clef_api CASCADE");
        if (utilisateurs.findByEmail(GERANT).isEmpty()) {
            utilisateurs.save(new Utilisateur(GERANT, "{noop}x", "Peeters", "Jan", TypeUtilisateur.ADMINISTRATEUR));
            utilisateurs.save(new Utilisateur(ASSOCIE, "{noop}x", "Janssens", "An", TypeUtilisateur.ADMINISTRATEUR));
        }
    }

    private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder requete) {
        return en(GERANT, requete);
    }

    private static MockHttpServletRequestBuilder en(String adresse, MockHttpServletRequestBuilder requete) {
        return requete.with(user(adresse).roles("ADMINISTRATEUR")).with(csrf()).locale(Locale.FRENCH);
    }

    /** Le jeton du formulaire tel que le serveur le rend, comme le navigateur le renverrait. */
    private String jetonDuFormulaire() throws Exception {
        Matcher jeton = JETON.matcher(mvc.perform(admin(get("/admin/cles-api/nouvelle")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(jeton.find()).as("jeton dans le formulaire de création").isTrue();
        return jeton.group(1);
    }

    private static String clefAffichee(MvcResult resultat) throws Exception {
        Matcher clef = CLEF.matcher(resultat.getResponse().getContentAsString());
        assertThat(clef.find()).as("clé affichée à la création").isTrue();
        return clef.group();
    }

    private String creer(String libelle, boolean suppression) throws Exception {
        return clefAffichee(mvc.perform(admin(post("/admin/cles-api"))
                        .param("libelle", libelle).param("ecriture", "true")
                        .param("suppression", String.valueOf(suppression)).param("jeton", jetonDuFormulaire()))
                .andExpect(status().isOk())
                .andReturn());
    }

    @Test
    @DisplayName("la clé est affichée une fois, sans session, et la base n'en garde que l'empreinte et le début")
    void creationAfficheeUneFois() throws Exception {
        MvcResult resultat = mvc.perform(admin(post("/admin/cles-api"))
                        .param("libelle", "Logiciel de stock").param("ecriture", "true")
                        .param("jeton", jetonDuFormulaire()))
                .andExpect(status().isOk())
                .andExpect(request().sessionAttributeDoesNotExist("creee"))
                .andReturn();
        String enClair = clefAffichee(resultat);
        assertThat(resultat.getFlashMap().isEmpty()).as("aucun attribut de redirection").isTrue();

        Map<String, Object> ligne = jdbc.queryForMap(
                "SELECT clef_hachee, prefixe, portee_ecriture, portee_suppression, actif, created_by FROM clef_api");
        assertThat(ligne.get("clef_hachee")).isEqualTo(ClefsApiService.empreinte(enClair));
        assertThat(ligne.get("prefixe")).isEqualTo(enClair.substring(0, 12));
        assertThat(ligne.get("portee_ecriture")).isEqualTo(true);
        assertThat(ligne.get("portee_suppression")).isEqualTo(false);
        assertThat(ligne.get("actif")).isEqualTo(true);
        assertThat(ligne.get("created_by")).isEqualTo(GERANT);

        String liste = mvc.perform(admin(get("/admin/cles-api")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(liste).contains("Logiciel de stock", enClair.substring(0, 12)).doesNotContain(enClair);
    }

    @Test
    @DisplayName("un second envoi du même formulaire est refusé : aucune seconde clé, la première n'est pas réaffichée")
    void secondEnvoiRefuse() throws Exception {
        String jeton = jetonDuFormulaire();
        String enClair = clefAffichee(mvc.perform(admin(post("/admin/cles-api"))
                        .param("libelle", "Logiciel de stock").param("ecriture", "true").param("jeton", jeton))
                .andExpect(status().isOk())
                .andReturn());

        // Le rechargement de la page de la clé : même corps, même jeton.
        String refus = mvc.perform(admin(post("/admin/cles-api"))
                        .param("libelle", "Logiciel de stock").param("ecriture", "true").param("jeton", jeton))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("Ce formulaire a déjà créé une clé.")))
                .andExpect(content().string(containsString("href=\"/admin/cles-api\"")))
                .andReturn().getResponse().getContentAsString();

        assertThat(refus).doesNotContain(enClair);
        assertThat(CLEF.matcher(refus).find()).as("aucune clé dans la page de refus").isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clef_api", Long.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("un envoi sans jeton ne crée rien et ramène au formulaire")
    void envoiSansJeton() throws Exception {
        mvc.perform(admin(post("/admin/cles-api")).param("libelle", "Stock").param("ecriture", "true"))
                .andExpect(redirectedUrl("/admin/cles-api/nouvelle"));
        mvc.perform(admin(post("/admin/cles-api")).param("libelle", "Stock").param("ecriture", "true")
                        .param("jeton", "pas-un-jeton"))
                .andExpect(redirectedUrl("/admin/cles-api/nouvelle"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM clef_api", Long.class)).isZero();
    }

    @Test
    @DisplayName("une clé sans portée ou sans libellé est refusée, et le formulaire corrigé garde son jeton")
    void creationRefusee() throws Exception {
        String jeton = jetonDuFormulaire();
        mvc.perform(admin(post("/admin/cles-api")).param("libelle", "Stock").param("ecriture", "false")
                        .param("jeton", jeton))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Cochez au moins une autorisation.")))
                .andExpect(content().string(containsString("value=\"" + jeton + "\"")));
        mvc.perform(admin(post("/admin/cles-api")).param("libelle", " ").param("ecriture", "true")
                        .param("jeton", jeton))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clef_api", Long.class)).isZero();

        // Le refus de validation n'a pas consommé le jeton : l'envoi corrigé passe.
        mvc.perform(admin(post("/admin/cles-api")).param("libelle", "Stock").param("ecriture", "true")
                        .param("jeton", jeton))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clef_api", Long.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("la révocation est datée, signée, définitive, et la clé reste listée")
    void revocation() throws Exception {
        String enClair = creer("Logiciel de stock", true);
        UUID reference = jdbc.queryForObject("SELECT reference FROM clef_api", UUID.class);

        mvc.perform(admin(get("/admin/cles-api/{ref}/revoquer", reference)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(enClair.substring(0, 12))));
        mvc.perform(en(ASSOCIE, post("/admin/cles-api/{ref}/revoquer", reference)))
                .andExpect(redirectedUrl("/admin/cles-api"))
                .andExpect(flash().attribute("message", "La clé « Logiciel de stock » est révoquée."));
        Object premiere = jdbc.queryForObject("SELECT revoquee_le FROM clef_api", Object.class);
        mvc.perform(admin(post("/admin/cles-api/{ref}/revoquer", reference)))
                .andExpect(redirectedUrl("/admin/cles-api"));

        assertThat(jdbc.queryForMap("SELECT actif, revoquee_le, revoquee_par FROM clef_api"))
                .containsEntry("actif", false).containsEntry("revoquee_le", premiere)
                .containsEntry("revoquee_par", ASSOCIE);
        assertThat(mvc.perform(admin(get("/admin/cles-api"))).andReturn().getResponse().getContentAsString())
                .contains("Logiciel de stock").doesNotContain("/revoquer\"");
    }

    @Test
    @DisplayName("le journal d'audit garde la création et la révocation : qui, le début de la clé, ses portées, jamais la clé")
    void journalDAudit() throws Exception {
        String enClair = creer("Logiciel de stock", true);
        UUID reference = jdbc.queryForObject("SELECT reference FROM clef_api", UUID.class);
        mvc.perform(en(ASSOCIE, post("/admin/cles-api/{ref}/revoquer", reference)))
                .andExpect(redirectedUrl("/admin/cles-api"));

        String journal = mvc.perform(admin(get("/admin/journal").param("type", "CLEF_API")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(journal)
                .contains("Jan Peeters", "An Janssens", enClair.substring(0, 12) + "...")
                .contains("Clé « Logiciel de stock » créée, autorise : Ajout et modification, Suppression")
                .contains("Clé « Logiciel de stock » révoquée, autorisait : Ajout et modification, Suppression")
                .doesNotContain(enClair)
                .doesNotContain(ClefsApiService.empreinte(enClair));
        // Le journal complet et le filtre par acteur lisent la même source.
        assertThat(mvc.perform(admin(get("/admin/journal").param("acteur", "Janssens")))
                .andReturn().getResponse().getContentAsString())
                .contains("révoquée, autorisait").doesNotContain("créée, autorise");
    }

    @Test
    @DisplayName("une référence inconnue répond 404")
    void referenceInconnue() throws Exception {
        mvc.perform(admin(get("/admin/cles-api/{ref}/revoquer", UUID.randomUUID())))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("un membre ne voit pas l'écran et ne crée aucune clé")
    void fermeAUnMembre() throws Exception {
        mvc.perform(get("/admin/cles-api").with(user("marie@exemple.be").roles("MEMBRE")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/cles-api").with(user("marie@exemple.be").roles("MEMBRE")).with(csrf())
                        .param("libelle", "Stock").param("ecriture", "true")
                        .param("jeton", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM clef_api", Long.class)).isZero();
    }
}
