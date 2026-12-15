package be.autoservplus.legal.web;

import be.autoservplus.support.SocleIntegration;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Mentions légales : hébergeur lu de la configuration de la plateforme, documents liés.
 *
 * <p>Contexte à part, l'hébergeur étant posé comme le ferait un déploiement. Sans lui, la
 * page dit une version de développement (cas des autres tests, sous {@code dev}).</p>
 */
@SpringBootTest(properties = {
        "autoservplus.plateforme.hebergeur.nom=Railway Corporation",
        "autoservplus.plateforme.hebergeur.adresse=548 Market St PMB 68956, San Francisco, CA 94104, États-Unis",
        "autoservplus.plateforme.hebergeur.site=https://railway.com",
        "autoservplus.plateforme.hebergeur.hors-union=true"})
@AutoConfigureMockMvc
@DisplayName("Mentions légales : hébergeur et documents liés (intégration)")
class MentionsLegalesHebergeurIT extends SocleIntegration {

    @Autowired private MockMvc mvc;

    private String page(Locale langue) throws Exception {
        return mvc.perform(get("/mentions-legales").locale(langue))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("l'hébergeur configuré est nommé avec son adresse et son site, en FR et en NL")
    void hebergeurNomme() throws Exception {
        assertThat(page(Locale.FRENCH))
                .contains("Le site est hébergé par Railway Corporation, 548 Market St PMB 68956, San Francisco, "
                        + "CA 94104, États-Unis.")
                .contains("href=\"https://railway.com\"")
                .doesNotContain("Hetzner");
        assertThat(page(Locale.forLanguageTag("nl"))).contains("De site wordt gehost door Railway Corporation");
    }

    @Test
    @DisplayName("politique de confidentialité : transfert de l'hébergeur hors Union et sous-traitants situés")
    void transfertsDeLHebergeur() throws Exception {
        String page = mvc.perform(get("/confidentialite").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(Jsoup.parse(page).text())
                .contains("Vos données sont stockées dans l'Union européenne.")
                .contains("L'hébergeur Railway Corporation (États-Unis) stocke les données dans l'Union. Ses "
                        + "transferts reposent sur le cadre de protection des données UE-États-Unis, auquel il est certifié.")
                .contains("Le paiement (Mollie, Pays-Bas) et l'envoi des courriels (Brevo, France) restent dans l'Union.")
                .contains("Railway Corporation Sous-traitant : hébergement de l'application et de la base de données "
                        + "États-Unis (données stockées dans l'Union européenne")
                .doesNotContain("Hetzner")
                .doesNotContain("Aucun transfert");
    }

    @Test
    @DisplayName("« Documents liés » mène aux conditions, à la confidentialité, aux cookies, à la garantie et à la rétractation")
    void documentsLies() throws Exception {
        // Le bloc de la page, pas le pied, qui porte aussi ces liens.
        assertThat(Jsoup.parse(page(Locale.FRENCH)).select("main nav a").eachAttr("href"))
                .containsExactly("/cgv", "/confidentialite", "/cookies", "/garantie-legale", "/retractation/formulaire");
    }
}
