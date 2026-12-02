package be.autoservplus.api.web;

import be.autoservplus.api.service.ClefsApiService;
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
 * qu'une fois et ne passe jamais par la session, la base n'en garde que l'empreinte, la
 * révocation est définitive, et l'écran reste fermé à un membre.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Clés d'API au back-office (integration)")
class AdminClesApiIT extends SocleIntegration {

    private static final Pattern CLEF = Pattern.compile("asp_[A-Za-z0-9_-]{43}");

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void baseVide() {
        jdbc.update("DELETE FROM clef_api");
    }

    private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder requete) {
        return requete.with(user("admin.cles@exemple.be").roles("ADMINISTRATEUR")).with(csrf())
                .locale(Locale.FRENCH);
    }

    private String creer(String libelle, boolean suppression) throws Exception {
        MvcResult resultat = mvc.perform(admin(post("/admin/cles-api"))
                        .param("libelle", libelle).param("ecriture", "true")
                        .param("suppression", String.valueOf(suppression)))
                .andExpect(status().isOk())
                .andReturn();
        Matcher clef = CLEF.matcher(resultat.getResponse().getContentAsString());
        assertThat(clef.find()).as("clé affichée à la création").isTrue();
        return clef.group();
    }

    @Test
    @DisplayName("la clé est affichée une fois, sans session, et la base n'en garde que l'empreinte et le début")
    void creationAfficheeUneFois() throws Exception {
        MvcResult resultat = mvc.perform(admin(post("/admin/cles-api"))
                        .param("libelle", "Logiciel de stock").param("ecriture", "true"))
                .andExpect(status().isOk())
                .andExpect(request().sessionAttributeDoesNotExist("creee"))
                .andReturn();
        Matcher trouvee = CLEF.matcher(resultat.getResponse().getContentAsString());
        assertThat(trouvee.find()).isTrue();
        String enClair = trouvee.group();
        assertThat(resultat.getFlashMap().isEmpty()).as("aucun attribut de redirection").isTrue();

        Map<String, Object> ligne = jdbc.queryForMap(
                "SELECT clef_hachee, prefixe, portee_ecriture, portee_suppression, actif, created_by FROM clef_api");
        assertThat(ligne.get("clef_hachee")).isEqualTo(ClefsApiService.empreinte(enClair));
        assertThat(ligne.get("prefixe")).isEqualTo(enClair.substring(0, 12));
        assertThat(ligne.get("portee_ecriture")).isEqualTo(true);
        assertThat(ligne.get("portee_suppression")).isEqualTo(false);
        assertThat(ligne.get("actif")).isEqualTo(true);
        assertThat(ligne.get("created_by")).isEqualTo("admin.cles@exemple.be");

        String liste = mvc.perform(admin(get("/admin/cles-api")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(liste).contains("Logiciel de stock", enClair.substring(0, 12)).doesNotContain(enClair);
    }

    @Test
    @DisplayName("une clé sans portée ou sans libellé est refusée, aucune ligne créée")
    void creationRefusee() throws Exception {
        mvc.perform(admin(post("/admin/cles-api")).param("libelle", "Stock").param("ecriture", "false"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Cochez au moins une autorisation.")));
        mvc.perform(admin(post("/admin/cles-api")).param("libelle", " ").param("ecriture", "true"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM clef_api", Long.class)).isZero();
    }

    @Test
    @DisplayName("la révocation est datée, définitive, et la clé reste listée")
    void revocation() throws Exception {
        String enClair = creer("Logiciel de stock", true);
        UUID reference = jdbc.queryForObject("SELECT reference FROM clef_api", UUID.class);

        mvc.perform(admin(get("/admin/cles-api/{ref}/revoquer", reference)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(enClair.substring(0, 12))));
        mvc.perform(admin(post("/admin/cles-api/{ref}/revoquer", reference)))
                .andExpect(redirectedUrl("/admin/cles-api"))
                .andExpect(flash().attribute("message", "La clé « Logiciel de stock » est révoquée."));
        Object premiere = jdbc.queryForObject("SELECT revoquee_le FROM clef_api", Object.class);
        mvc.perform(admin(post("/admin/cles-api/{ref}/revoquer", reference)))
                .andExpect(redirectedUrl("/admin/cles-api"));

        assertThat(jdbc.queryForMap("SELECT actif, revoquee_le FROM clef_api"))
                .containsEntry("actif", false).containsEntry("revoquee_le", premiere);
        assertThat(mvc.perform(admin(get("/admin/cles-api"))).andReturn().getResponse().getContentAsString())
                .contains("Logiciel de stock").doesNotContain("/revoquer\"");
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
                        .param("libelle", "Stock").param("ecriture", "true"))
                .andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM clef_api", Long.class)).isZero();
    }
}
