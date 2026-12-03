package be.autoservplus.api.web;

import be.autoservplus.api.domain.PorteeClefApi;
import be.autoservplus.api.service.ClefsApiService;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Chaîne sans état de {@code /api/**} contre le contexte complet (D1, Q-S-8).
 *
 * <p>Aucune requête de cette classe ne passe par {@code user()} ni {@code @WithMockUser} :
 * ces aides posent l'identité à côté de la chaîne, et prouveraient donc autre chose que ce
 * qu'un client envoie. L'identité vient ici de l'en-tête {@code Authorization}, ou d'une
 * vraie session construite comme le fait la connexion.</p>
 *
 * <p>Les requêtes d'écriture portent ici un corps vide : celle que la chaîne laisse passer
 * arrive au contrôleur, qui la refuse en 400 (corps sans champ) ou en 404 (référence
 * inconnue). Ces statuts distinguent « autorisée » de 401 et de 403. Le contenu de
 * l'écriture est tenu par {@code ArticlesEcritureIT}.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Chaîne sans état de l'API (integration)")
class ChaineApiIT extends SocleIntegration {

    private static final String ARTICLES = "/api/v1/articles";
    private static final String UN_ARTICLE = "/api/v1/articles/" + UUID.randomUUID();
    private static final String CLEF_INCONNUE = "asp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8S9t0U1v";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ClefsApiService clefs;

    @BeforeEach
    void baseVide() {
        jdbc.update("TRUNCATE clef_api CASCADE");
    }

    private String clef(PorteeClefApi... portees) {
        return clefs.creer("Logiciel de stock", Set.of(portees), UUID.randomUUID()).clefEnClair();
    }

    /** Adresse propre à cette classe : les plafonds par IP ne se mêlent pas à ceux d'une autre. */
    private static MockHttpServletRequestBuilder appel(MockHttpServletRequestBuilder requete) {
        return requete.with(brute -> {
            brute.setRemoteAddr("198.51.100.77");
            return brute;
        }).contentType(MediaType.APPLICATION_JSON).content("{}");
    }

    private static MockHttpServletRequestBuilder avec(String clef, MockHttpServletRequestBuilder requete) {
        return appel(requete).header("Authorization", "Bearer " + clef);
    }

    /** Aucune session ouverte, aucun cookie posé. */
    private static ResultMatcher sansSession() {
        return resultat -> {
            assertThat(resultat.getRequest().getSession(false)).as("session").isNull();
            assertThat(resultat.getResponse().getHeaders("Set-Cookie")).as("Set-Cookie").isEmpty();
        };
    }

    @Test
    @DisplayName("une écriture sans clé reçoit 401 et WWW-Authenticate: Bearer, en JSON, sans redirection ni session")
    void ecritureSansClef() throws Exception {
        for (MockHttpServletRequestBuilder ecriture : new MockHttpServletRequestBuilder[]{
                post(ARTICLES), put(UN_ARTICLE), delete(UN_ARTICLE)}) {
            mvc.perform(appel(ecriture))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Bearer"))
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(content().json("{\"status\":401,\"title\":\"Unauthorized\"}"))
                    .andExpect(sansSession());
        }
    }

    @Test
    @DisplayName("le cookie de session d'un administrateur connecté n'authentifie rien sur /api : 401 sans Bearer")
    void sessionAdministrateurSeule() throws Exception {
        UserDetails gerant = User.withUsername("gerant.api@exemple.be").password("{noop}x")
                .roles("ADMINISTRATEUR").build();
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(
                        gerant, null, gerant.getAuthorities())));

        // Témoin : la même session ouvre bien le back-office par la chaîne du site.
        mvc.perform(get("/admin/cles-api").session(session)).andExpect(status().isOk());

        for (MockHttpServletRequestBuilder ecriture : new MockHttpServletRequestBuilder[]{
                post(ARTICLES), put(UN_ARTICLE), delete(UN_ARTICLE)}) {
            mvc.perform(appel(ecriture).session(session).with(csrf()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Bearer"));
        }
    }

    @Test
    @DisplayName("une clé d'écriture passe sur POST et PUT, et reçoit 403 insufficient_scope sur DELETE")
    void porteeEcriture() throws Exception {
        String clef = clef(PorteeClefApi.ECRITURE);

        mvc.perform(avec(clef, post(ARTICLES))).andExpect(status().isBadRequest());
        mvc.perform(avec(clef, put(UN_ARTICLE))).andExpect(status().isBadRequest());
        mvc.perform(avec(clef, delete(UN_ARTICLE)))
                .andExpect(status().isForbidden())
                .andExpect(header().string("WWW-Authenticate", "Bearer error=\"insufficient_scope\""))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(content().json("{\"status\":403,\"title\":\"Forbidden\"}"))
                .andExpect(sansSession());
    }

    @Test
    @DisplayName("une clé de suppression passe sur DELETE, et reçoit 403 sur POST et PUT")
    void porteeSuppression() throws Exception {
        String clef = clef(PorteeClefApi.SUPPRESSION);

        mvc.perform(avec(clef, delete(UN_ARTICLE))).andExpect(status().isNotFound());
        mvc.perform(avec(clef, post(ARTICLES))).andExpect(status().isForbidden());
        mvc.perform(avec(clef, put(UN_ARTICLE))).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("une clé inconnue, révoquée ou expirée reçoit 401 invalid_token, sur une lecture publique aussi")
    void clefRefusee() throws Exception {
        ResultMatcher refus = header().string("WWW-Authenticate", "Bearer error=\"invalid_token\"");
        mvc.perform(avec(CLEF_INCONNUE, post(ARTICLES))).andExpect(status().isUnauthorized()).andExpect(refus);
        mvc.perform(avec(CLEF_INCONNUE, get("/api/v1/prestations")))
                .andExpect(status().isUnauthorized()).andExpect(refus);

        String revoquee = clef(PorteeClefApi.ECRITURE);
        clefs.revoquer(jdbc.queryForObject("SELECT reference FROM clef_api", UUID.class), "gerant.api@exemple.be");
        mvc.perform(avec(revoquee, post(ARTICLES))).andExpect(status().isUnauthorized()).andExpect(refus);

        jdbc.update("TRUNCATE clef_api CASCADE");
        String expiree = clef(PorteeClefApi.ECRITURE);
        mvc.perform(avec(expiree, post(ARTICLES))).andExpect(status().isBadRequest());
        jdbc.update("UPDATE clef_api SET date_expiration = now() - interval '1 second'");
        mvc.perform(avec(expiree, post(ARTICLES))).andExpect(status().isUnauthorized()).andExpect(refus);
    }

    @Test
    @DisplayName("une clé dans l'adresse ou dans un corps de formulaire est refusée en 400, dans un corps JSON elle n'authentifie rien")
    void clefHorsEnTete() throws Exception {
        String clef = clef(PorteeClefApi.ECRITURE);
        ResultMatcher refus = header().string("WWW-Authenticate", "Bearer error=\"invalid_request\"");

        mvc.perform(appel(post(ARTICLES)).queryParam("access_token", clef))
                .andExpect(status().isBadRequest()).andExpect(refus);
        mvc.perform(avec(clef, post(ARTICLES)).queryParam("cle", clef))
                .andExpect(status().isBadRequest()).andExpect(refus);
        mvc.perform(post(ARTICLES).contentType(MediaType.APPLICATION_FORM_URLENCODED).param("cle", clef))
                .andExpect(status().isBadRequest()).andExpect(refus);
        mvc.perform(appel(post(ARTICLES)).content("{\"cle\":\"" + clef + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"));
    }

    @Test
    @DisplayName("le quota de la clé épuisé donne 429 et Retry-After")
    void quotaDeLaClef() throws Exception {
        String clef = clef(PorteeClefApi.ECRITURE);
        jdbc.update("UPDATE clef_api SET quota_minute = 2");

        mvc.perform(avec(clef, get("/api/v1/garages"))).andExpect(status().isOk());
        mvc.perform(avec(clef, get("/api/v1/garages"))).andExpect(status().isOk());
        MvcResult refus = mvc.perform(avec(clef, get("/api/v1/garages")))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(content().json("{\"status\":429,\"title\":\"Too Many Requests\"}"))
                .andReturn();

        assertThat(Long.parseLong(refus.getResponse().getHeader("Retry-After"))).isBetween(1L, 60L);
    }

    @Test
    @DisplayName("la dernière utilisation s'écrit une fois, sans toucher aux colonnes d'audit de la clé")
    void derniereUtilisation() throws Exception {
        String clef = clef(PorteeClefApi.ECRITURE);
        Map<String, Object> avant = jdbc.queryForMap("SELECT updated_at, derniere_utilisation FROM clef_api");
        assertThat(avant.get("derniere_utilisation")).isNull();

        mvc.perform(avec(clef, get("/api/v1/garages"))).andExpect(status().isOk());
        Map<String, Object> premiere = jdbc.queryForMap("SELECT updated_at, derniere_utilisation FROM clef_api");
        mvc.perform(avec(clef, get("/api/v1/garages"))).andExpect(status().isOk());
        Map<String, Object> seconde = jdbc.queryForMap("SELECT updated_at, derniere_utilisation FROM clef_api");

        assertThat(premiere.get("derniere_utilisation")).isNotNull();
        assertThat(premiere.get("updated_at")).isEqualTo(avant.get("updated_at"));
        assertThat(seconde).isEqualTo(premiere);
    }

    @Test
    @DisplayName("une lecture publique sans cookie n'ouvre aucune session et ne pose aucun cookie")
    void lectureSansSession() throws Exception {
        mvc.perform(appel(get("/api/v1/prestations")))
                .andExpect(status().isOk())
                .andExpect(sansSession())
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    @DisplayName("une route de /api non déclarée est fermée : 401 sans clé, 403 avec une clé valide")
    void routeNonDeclaree() throws Exception {
        String clef = clef(PorteeClefApi.ECRITURE, PorteeClefApi.SUPPRESSION);

        mvc.perform(appel(get("/api/v1/membres"))).andExpect(status().isUnauthorized());
        mvc.perform(appel(get("/api/interne"))).andExpect(status().isUnauthorized());
        mvc.perform(avec(clef, get("/api/v1/membres"))).andExpect(status().isForbidden());
        mvc.perform(avec(clef, post("/api/v1/prestations"))).andExpect(status().isForbidden());
        mvc.perform(avec(clef, delete("/api/v1/articles"))).andExpect(status().isForbidden());
    }
}
