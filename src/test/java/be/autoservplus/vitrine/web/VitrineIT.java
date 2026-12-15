package be.autoservplus.vitrine.web;

import be.autoservplus.support.SocleIntegration;
import org.assertj.core.api.Assertions;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Vitrine publique : accueil et page de contact.
 *
 * <p>Tests d <b>intégration</b> et non {@code @WebMvcTest}, pour la même raison que
 * les documents légaux : ce qui doit être prouvé n'est pas qu'une route est
 * déclarée, mais qu'elle rend un document contenant réellement les coordonnées du
 * garage et ses horaires. Un test à doublures resterait vert si la page se
 * construisait à vide.</p>
 *
 * <p>Les horaires attendus sont ceux du seed V10 : ouverture du lundi au vendredi
 * plus le samedi matin, dimanche fermé. Le test lit donc la même source que
 * l'agenda de réservation, ce qui est précisément le point défendu : deux sources
 * finiraient par diverger.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Vitrine publique (integration)")
class VitrineIT extends SocleIntegration {

    @Autowired private MockMvc mvc;

    @Nested
    @DisplayName("Page de contact")
    class Contact {

        /**
         * Anonyme, et pas seulement « non authentifié » : l'article VI.45 CDE veut
         * que ces informations soient accessibles avant que le consommateur ne soit
         * lié, donc avant toute création de compte.
         */
        @Test
        @DisplayName("est servie au visiteur sans compte")
        void serviePubliquement() throws Exception {
            mvc.perform(get("/contact").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("text/html"));
        }

        /**
         * Les mentions de l'article VI.45 viennent de la configuration
         * {@code autoservplus.garage.*}, celle qui imprime l'en-tête des factures.
         * Les valeurs attendues sont les valeurs de démonstration livrées : le test
         * échouerait si la page se mettait à écrire ses propres coordonnées.
         */
        @Test
        @DisplayName("porte l identite legale lue de la configuration")
        void identiteLegale() throws Exception {
            mvc.perform(get("/contact").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(containsString("Bielle Bleue")))
                    .andExpect(content().string(containsString("BE0123456789")))
                    .andExpect(content().string(containsString("0123.456.789")))
                    .andExpect(content().string(containsString("1000 Bruxelles")));
        }

        @Test
        @DisplayName("affiche les horaires derives de plage_ouverture")
        void horairesDeLaBase() throws Exception {
            mvc.perform(get("/contact").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(containsString("Lundi")))
                    // Matin et après-midi restent distincts : le seed pose deux plages
                    // le lundi, les fusionner annoncerait une ouverture à midi.
                    .andExpect(content().string(containsString("08:00 - 12:00")))
                    .andExpect(content().string(containsString("13:00 - 18:00")));
        }

        /**
         * Le dimanche n'a aucune plage au seed. La ligne doit exister et dire
         * « Fermé » : une ligne absente ne distingue pas une fermeture d'une saisie
         * oubliée, et c'est le lecteur qui paie la différence en se deplacant.
         */
        @Test
        @DisplayName("annonce Ferme le jour sans plage plutot que d omettre la ligne")
        void dimancheFerme() throws Exception {
            mvc.perform(get("/contact").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(containsString("Dimanche")))
                    .andExpect(content().string(containsString("Fermé")));
        }

        /**
         * WCAG 3.1.1 : l'attribut de langue suit la locale servie. Le libellé traduit
         * et l'attribut sont vérifiés <b>ensemble</b> : les dissocier laisserait
         * revenir le défaut que F6 a corrigé, une page annonçant une langue et en
         * servant une autre.
         */
        @Test
        @DisplayName("se traduit et declare la langue servie")
        void traduiteEtEtiquetee() throws Exception {
            mvc.perform(get("/contact?lang=nl").with(anonymous()))
                    .andExpect(content().string(containsString("lang=\"nl\"")))
                    .andExpect(content().string(containsString("Openingsuren")))
                    .andExpect(content().string(containsString("Gesloten")));
        }

        /**
         * Le plan d'accès est un lien sortant, pas une carte embarquée : aucune
         * ressource tierce n'est chargée, donc la CSP {@code script-src 'self'} reste
         * intacte et aucun traceur ne s'installe sur une page publique.
         */
        @Test
        @DisplayName("propose un plan sans charger de ressource tierce")
        void planSansRessourceTierce() throws Exception {
            String page = mvc.perform(get("/contact").with(anonymous()).header("Accept-Language", "fr"))
                    .andReturn().getResponse().getContentAsString();

            Assertions.assertThat(page)
                    .contains("openstreetmap.org/search")
                    .doesNotContain("<script src=\"http")
                    .doesNotContain("<iframe");
        }

        @Test
        @DisplayName("trois itinéraires en liens sortants, adresse encodée, nouvel onglet annoncé, plan servi par le site")
        void troisItineraires() throws Exception {
            Document page = Jsoup.parse(mvc.perform(get("/contact").with(anonymous())
                    .header("Accept-Language", "fr")).andReturn().getResponse().getContentAsString());

            var liens = page.select(".contact-itineraires a");
            Assertions.assertThat(liens).hasSize(3);
            Assertions.assertThat(liens.eachAttr("href")).satisfiesExactly(
                    google -> Assertions.assertThat(google)
                            .startsWith("https://www.google.com/maps/dir/?api=1&destination=").doesNotContain(" "),
                    waze -> Assertions.assertThat(waze)
                            .startsWith("https://waze.com/ul?q=").endsWith("&navigate=yes").doesNotContain(" "),
                    osm -> Assertions.assertThat(osm)
                            .startsWith("https://www.openstreetmap.org/search?query=").doesNotContain(" "));
            Assertions.assertThat(liens).allSatisfy(lien -> {
                Assertions.assertThat(lien.attr("rel")).isEqualTo("noopener noreferrer");
                Assertions.assertThat(lien.select(".visually-hidden").text())
                        .isEqualTo("(s'ouvre dans un nouvel onglet)");
            });
            // Profil dev des tests : la mention de démonstration est active, le plan fictif aussi.
            Assertions.assertThat(page.select(".contact-plan img").attr("src"))
                    .isEqualTo("/images/plan/plan-quartier.webp");
            Assertions.assertThat(page.select("a[href^=tel:]")).isNotEmpty();
        }
    }

    @Nested
    @DisplayName("Accueil")
    class Accueil {

        /**
         * L'accueil ne portait aucun lien public : ni catalogue, ni contact. La
         * moitié « vitrine » du site n'était atteignable qu'en connaissant les
         * adresses.
         */
        @Test
        @DisplayName("mene au catalogue et a la page de contact")
        void navigationPublique() throws Exception {
            mvc.perform(get("/").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("href=\"/services\"")))
                    .andExpect(content().string(containsString("href=\"/contact\"")));
        }

        @Test
        @DisplayName("presente le garage, en langue servie")
        void presentationTraduite() throws Exception {
            mvc.perform(get("/?lang=en").with(anonymous()))
                    .andExpect(content().string(containsString("lang=\"en\"")))
                    .andExpect(content().string(containsString("Your car service at the displayed price, booked online")));
        }
    }
}
