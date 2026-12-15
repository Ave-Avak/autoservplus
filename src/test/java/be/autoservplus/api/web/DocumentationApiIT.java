package be.autoservplus.api.web;

import be.autoservplus.support.SocleIntegration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Documentation de l'API : les adresses annoncées, le contrat servi, la politique de
 * contenu de la page, et la fermeture des anciennes adresses. L'affichage de Swagger UI
 * sous cette politique se vérifie dans un navigateur ({@code DocumentationApiNavigateurIT}).
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Documentation de l'API (integration)")
class DocumentationApiIT extends SocleIntegration {

    private static final String CONTRAT = "/api/v1/openapi.json";
    private static final String FICHIERS = "/api/v1/swagger-ui/";

    @Autowired private MockMvc mvc;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping routes;
    @Value("${autoservplus.url-publique}") private String urlPublique;

    @Test
    @DisplayName("le contrat est servi en OpenAPI 3.1, sans clé ni session, avec l'adresse de l'instance")
    void contrat() throws Exception {
        MvcResult contrat = mvc.perform(get(CONTRAT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi", startsWith("3.1")))
                .andExpect(jsonPath("$.servers[0].url").value(urlPublique))
                .andExpect(jsonPath("$.paths./api/v1/prestations.get").exists())
                .andExpect(jsonPath("$.paths./webhooks/paiement").doesNotExist())
                .andExpect(jsonPath("$.paths./admin/cles-api").doesNotExist())
                .andReturn();

        assertThat(contrat.getRequest().getSession(false)).isNull();
        assertThat(contrat.getResponse().getHeaders("Set-Cookie")).isEmpty();
    }

    @Test
    @DisplayName("le contrat est aussi servi en YAML à /api/v1/openapi.yaml, et l'adresse native de springdoc reste fermée")
    void contratEnYaml() throws Exception {
        String yaml = mvc.perform(get("/api/v1/openapi.yaml"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", startsWith("application/yaml")))
                .andReturn().getResponse().getContentAsString();
        assertThat(yaml).startsWith("openapi: 3.1").contains("/api/v1/prestations:", "clefApi:")
                .doesNotContain("/webhooks/paiement");

        mvc.perform(get(CONTRAT + ".yaml")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("les trois écritures déclarent la clé d'API, les lectures ne demandent rien")
    void schemaDeSecurite() throws Exception {
        mvc.perform(get(CONTRAT))
                .andExpect(jsonPath("$.components.securitySchemes.clefApi.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.clefApi.scheme").value("bearer"))
                .andExpect(jsonPath("$.paths./api/v1/articles.post.security[0].clefApi").exists())
                .andExpect(jsonPath("$.paths['/api/v1/articles/{reference}'].put.security[0].clefApi").exists())
                .andExpect(jsonPath("$.paths['/api/v1/articles/{reference}'].delete.security[0].clefApi").exists())
                .andExpect(jsonPath("$.paths./api/v1/articles.post.responses.401").exists())
                .andExpect(jsonPath("$.paths./api/v1/articles.get.security").doesNotExist())
                .andExpect(jsonPath("$.paths./api/v1/prestations.get.security").doesNotExist());
    }

    @Test
    @DisplayName("la page est à /api/v1/docs, et sa politique de contenu n'admet que le site, sans rien en ligne")
    void page() throws Exception {
        mvc.perform(get("/api/v1/docs"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(FICHIERS + "index.html"));

        String politique = mvc.perform(get(FICHIERS + "index.html"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Content-Security-Policy");
        assertThat(politique)
                .contains("default-src 'none'", "script-src 'self'", "style-src 'self'", "connect-src 'self'",
                        "frame-ancestors 'none'")
                .doesNotContain("unsafe-inline", "unsafe-eval", "http");

        mvc.perform(get(CONTRAT + "/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value(CONTRAT))
                // Sans ce réglage, Swagger UI demande un badge à validator.swagger.io pour tout
                // hôte autre que localhost : un appel à un tiers, que la politique refuserait.
                .andExpect(jsonPath("$.validatorUrl").value("none"))
                // Sans la barre du haut, dont le logo porte la seule balise <style> en ligne.
                .andExpect(jsonPath("$.layout").value("BaseLayout"));
    }

    @Test
    @DisplayName("hors de la page de documentation, l'API garde sa politique fermée")
    void politiqueDuReste() throws Exception {
        mvc.perform(get(CONTRAT))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"));
        mvc.perform(get("/api/v1/garages"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"));
    }

    @Test
    @DisplayName("le préfixe des fichiers de Swagger UI ne sert que des fichiers : aucun contrôleur n'y répond")
    void aucunControleurSousLesFichiers() throws Exception {
        List<String> sousLePrefixe = routes.getHandlerMethods().keySet().stream()
                .map(RequestMappingInfo::getPatternValues)
                .flatMap(Set::stream)
                .filter(route -> route.startsWith("/api/v1/swagger-ui"))
                .toList();
        assertThat(sousLePrefixe).as("routes de contrôleur sous /api/v1/swagger-ui").isEmpty();

        // Le joker n'ouvre donc rien d'autre : une adresse sans fichier y répond 404.
        mvc.perform(get(FICHIERS + "n-existe-pas.js")).andExpect(status().isNotFound());
        mvc.perform(get(FICHIERS + "../articles/secrets")).andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("la collection Postman du dépôt n'appelle que des opérations du contrat")
    void collectionPostman() throws Exception {
        JsonNode contrat = new ObjectMapper().readTree(
                mvc.perform(get(CONTRAT)).andReturn().getResponse().getContentAsString()).get("paths");
        JsonNode collection = new ObjectMapper().readTree(
                Path.of("docs", "api", "autoservplus.postman_collection.json").toFile());

        List<String> appels = new ArrayList<>();
        for (JsonNode dossier : collection.get("item")) {
            for (JsonNode requete : dossier.get("item")) {
                String chemin = "/" + String.join("/", new ObjectMapper().convertValue(
                        requete.at("/request/url/path"), String[].class)).replace("{{reference}}", "{reference}");
                appels.add(requete.at("/request/method").asText().toLowerCase() + " " + chemin);
            }
        }

        assertThat(appels).hasSizeGreaterThan(10).allSatisfy(appel -> {
            String[] parties = appel.split(" ");
            if (!parties[1].equals(CONTRAT)) {
                assertThat(contrat.path(parties[1]).has(parties[0])).as(appel).isTrue();
            }
        });
    }

    @Test
    @DisplayName("les anciennes adresses ne sont plus servies : connexion demandée à l'anonyme, 404 à l'administrateur")
    void anciennesAdresses() throws Exception {
        for (String ancienne : new String[]{"/v3/api-docs", "/v3/api-docs/public", "/swagger-ui.html",
                "/swagger-ui/index.html"}) {
            mvc.perform(get(ancienne))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrlPattern("**/connexion"));
            mvc.perform(get(ancienne).with(user("gerant.doc@exemple.be").roles("ADMINISTRATEUR")))
                    .andExpect(status().isNotFound());
        }
    }
}
