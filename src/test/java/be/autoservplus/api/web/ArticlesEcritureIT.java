package be.autoservplus.api.web;

import be.autoservplus.api.domain.PorteeClefApi;
import be.autoservplus.api.service.ClefsApiService;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.support.SocleIntegration;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Écriture de {@code /api/v1/articles} de bout en bout : la requête passe la chaîne de
 * l'API avec une vraie clé, le service du catalogue applique ses règles, et la base garde
 * la trace de la clé qui a écrit.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Écriture des articles par l'API (integration)")
class ArticlesEcritureIT extends SocleIntegration {

    private static final String ARTICLES = "/api/v1/articles";
    private static final String PROBLEME = "application/problem+json";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ClefsApiService clefs;
    @Autowired private CategorieRepository categories;

    private String clef;
    private String debutDeLaClef;
    private int numero;

    @BeforeEach
    void preparer() {
        // CASCADE : idempotence_api référence les clés.
        jdbc.update("TRUNCATE clef_api CASCADE");
        if (categories.findByCode("IT-API-FREINS").isEmpty()) {
            categories.save(new Categorie("IT-API-FREINS", "Freinage", Rayon.PIECES_AUTO));
            categories.save(new Categorie("IT-API-ENTRETIEN", "Entretiens", TypeCategorie.SERVICE));
        }
        clef = clefs.creer("Logiciel de stock", Set.of(PorteeClefApi.ECRITURE, PorteeClefApi.SUPPRESSION),
                UUID.randomUUID()).clefEnClair();
        debutDeLaClef = clef.substring(0, 12);
    }

    /** Référence de fabricant neuve à chaque appel : la colonne est unique et la base dure toute la classe. */
    private String code() {
        return "IT-API-" + UUID.randomUUID().toString().substring(0, 8) + "-" + (++numero);
    }

    private static String corps(String code, String libelle, String prix) {
        return """
                {"code":"%s","libelle":"%s","codeCategorie":"IT-API-FREINS","marque":"Bosch",
                 "prixHtva":%s,"quantiteStock":4,"nl":{"libelle":"Remblokken"}}
                """.formatted(code, libelle, prix);
    }

    private MockHttpServletRequestBuilder avecClef(MockHttpServletRequestBuilder requete, String corps) {
        return requete.header("Authorization", "Bearer " + clef)
                .contentType(MediaType.APPLICATION_JSON).content(corps)
                .with(brute -> {
                    brute.setRemoteAddr("198.51.100.78");
                    return brute;
                });
    }

    private UUID creer(String code) throws Exception {
        MvcResult cree = mvc.perform(avecClef(post(ARTICLES), corps(code, "Plaquettes avant", "39.90")))
                .andExpect(status().isCreated())
                .andReturn();
        String adresse = cree.getResponse().getHeader("Location");
        return UUID.fromString(adresse.substring(adresse.lastIndexOf('/') + 1));
    }

    @Test
    @DisplayName("création : 201, Location vers l'article, servi ensuite par la lecture publique, signé par la clé")
    void creation() throws Exception {
        String code = code();
        MvcResult cree = mvc.perform(avecClef(post(ARTICLES), corps(code, "Plaquettes avant", "39.90")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/articles/")))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.prixHtva").value(39.90))
                .andExpect(jsonPath("$.prixTvac").value(48.28))
                .andExpect(jsonPath("$.disponible").value(true))
                .andExpect(jsonPath("$._links.self.href").exists())
                .andExpect(jsonPath("$.quantiteStock").doesNotExist())
                .andReturn();
        String adresse = cree.getResponse().getHeader("Location");
        assertThat(adresse).isEqualTo(JsonPath.<String>read(
                cree.getResponse().getContentAsString(), "$._links.self.href"));

        String chemin = adresse.substring(adresse.indexOf("/api/"));
        mvc.perform(get(chemin).header("Accept-Language", "nl"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.libelle").value("Remblokken"));

        Map<String, Object> ligne = jdbc.queryForMap(
                "SELECT created_by, quantite_stock, taux_tva, actif FROM piece WHERE reference_fabricant = ?", code);
        assertThat(ligne.get("created_by")).isEqualTo("clef-api:" + debutDeLaClef);
        assertThat(ligne.get("quantite_stock")).isEqualTo(4);
        assertThat(ligne.get("taux_tva").toString()).isEqualTo("21.00");
        assertThat(ligne.get("actif")).isEqualTo(true);
    }

    @Test
    @DisplayName("validation : 400 en problem+json avec les champs fautifs, rien n'est créé")
    void validation() throws Exception {
        String code = code();
        mvc.perform(avecClef(post(ARTICLES), """
                        {"code":"%s","libelle":" ","codeCategorie":"IT-API-FREINS","prixHtva":-1,"quantiteStock":-3}
                        """.formatted(code)).locale(Locale.FRENCH))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEME))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.erreurs[*].champ", hasItem("libelle")))
                .andExpect(jsonPath("$.erreurs[*].champ", hasItem("prixHtva")))
                .andExpect(jsonPath("$.erreurs[*].champ", hasItem("quantiteStock")));
        mvc.perform(avecClef(post(ARTICLES), "{\"code\": 12, \"prixHtva\": \"cher\""))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEME));
        mvc.perform(avecClef(post(ARTICLES), corps(code, "Plaquettes", "39.90")).header("Idempotency-Key", "pas-un-uuid"))
                .andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM piece WHERE reference_fabricant = ?", Long.class, code))
                .isZero();
    }

    @Test
    @DisplayName("refus métier : 422 pour une catégorie inconnue, une catégorie de prestations ou un taux de TVA non belge")
    void refusMetier() throws Exception {
        String code = code();
        for (String corps : new String[]{
                corps(code, "Plaquettes", "39.90").replace("IT-API-FREINS", "N-EXISTE-PAS"),
                corps(code, "Plaquettes", "39.90").replace("IT-API-FREINS", "IT-API-ENTRETIEN"),
                corps(code, "Plaquettes", "39.90").replace("\"quantiteStock\":4", "\"quantiteStock\":4,\"tauxTva\":20")}) {
            mvc.perform(avecClef(post(ARTICLES), corps))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(PROBLEME))
                    .andExpect(jsonPath("$.detail").isNotEmpty());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM piece WHERE reference_fabricant = ?", Long.class, code))
                .isZero();
    }

    @Test
    @DisplayName("référence du fabricant déjà prise : 409")
    void doublon() throws Exception {
        String code = code();
        creer(code);

        mvc.perform(avecClef(post(ARTICLES), corps(code, "Autre libellé", "10.00")))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(PROBLEME));
    }

    @Test
    @DisplayName("idempotence : la réponse rejouée est identique octet pour octet, montants à deux décimales")
    void rejeuIdentique() throws Exception {
        String code = code();
        String cle = UUID.randomUUID().toString();
        // Prix à une décimale : la première réponse le lit dans la requête, le rejeu en base.
        String premiere = mvc.perform(avecClef(post(ARTICLES), corps(code, "Plaquettes arrière", "39.9"))
                        .header("Idempotency-Key", cle))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String rejouee = mvc.perform(avecClef(post(ARTICLES), corps(code, "Plaquettes arrière", "39.9"))
                        .header("Idempotency-Key", cle))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(rejouee).isEqualTo(premiere);
        assertThat(premiere).contains("\"prixHtva\":39.90", "\"prixTvac\":48.28");
    }

    @Test
    @DisplayName("idempotence : le renvoi de la même création rend le même article sans en créer un second")
    void idempotence() throws Exception {
        String code = code();
        String cle = UUID.randomUUID().toString();
        MvcResult premiere = mvc.perform(avecClef(post(ARTICLES), corps(code, "Plaquettes avant", "39.90"))
                        .header("Idempotency-Key", cle))
                .andExpect(status().isCreated())
                .andReturn();

        // Même contenu, autre mise en forme : c'est la même requête.
        MvcResult renvoi = mvc.perform(avecClef(post(ARTICLES),
                        corps(code, "Plaquettes avant", "39.90").replace("\n", " ").replace(",\"", ", \""))
                        .header("Idempotency-Key", cle))
                .andExpect(status().isCreated())
                .andReturn();

        assertThat(renvoi.getResponse().getHeader("Location")).isEqualTo(premiere.getResponse().getHeader("Location"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM piece WHERE reference_fabricant = ?", Long.class, code))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotence_api", Long.class)).isEqualTo(1);

        // Même clé, autre contenu : refusé, la réponse d'une autre requête n'est pas rendue.
        mvc.perform(avecClef(post(ARTICLES), corps(code(), "Disques avant", "89.00")).header("Idempotency-Key", cle))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail", containsString("idempotence")));

        // La même clé d'idempotence sous une autre clé d'API est une autre création.
        clef = clefs.creer("Autre logiciel", Set.of(PorteeClefApi.ECRITURE), UUID.randomUUID()).clefEnClair();
        mvc.perform(avecClef(post(ARTICLES), corps(code(), "Disques arrière", "79.00")).header("Idempotency-Key", cle))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("remplacement : 200, chaque champ changé à l'historique, signé par la clé au journal d'audit")
    void remplacement() throws Exception {
        String code = code();
        UUID reference = creer(code);

        mvc.perform(avecClef(put(ARTICLES + "/" + reference), corps(code, "Plaquettes avant céramique", "44.50")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.libelle").value("Plaquettes avant céramique"))
                .andExpect(jsonPath("$.prixHtva").value(44.50));

        assertThat(jdbc.queryForList("""
                SELECT h.champ_modifie FROM historique_modification_catalogue h
                JOIN piece p ON p.id = h.entite_id AND h.type_entite = 'PIECE'
                WHERE p.reference = ? AND h.created_by = ? ORDER BY h.champ_modifie
                """, String.class, reference, "clef-api:" + debutDeLaClef))
                .containsExactly("creation", "libelle", "prixHtva");
        assertThat(jdbc.queryForObject("SELECT updated_by FROM piece WHERE reference = ?", String.class, reference))
                .isEqualTo("clef-api:" + debutDeLaClef);

        String journal = mvc.perform(get("/admin/journal").param("type", "CATALOGUE")
                        .with(user("gerant.api@exemple.be").roles("ADMINISTRATEUR")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(journal)
                .contains("Clé d&#39;API " + debutDeLaClef + "...")
                .contains("creation : (vide), puis " + code)
                .contains("prixHtva : 39.90, puis 44.50")
                .doesNotContain(clef);
    }

    @Test
    @DisplayName("remplacement refusé : 422 si la référence du fabricant change, 404 pour une référence inconnue")
    void remplacementRefuse() throws Exception {
        String code = code();
        UUID reference = creer(code);

        mvc.perform(avecClef(put(ARTICLES + "/" + reference), corps(code + "-X", "Plaquettes", "39.90")))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(avecClef(put(ARTICLES + "/" + UUID.randomUUID()), corps(code, "Plaquettes", "39.90")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(PROBLEME));
    }

    @Test
    @DisplayName("retrait : 204, l'article sort de la lecture mais reste en base, retiré deux fois sans erreur")
    void retrait() throws Exception {
        String code = code();
        UUID reference = creer(code);

        mvc.perform(avecClef(delete(ARTICLES + "/" + reference), "")).andExpect(status().isNoContent());
        mvc.perform(avecClef(delete(ARTICLES + "/" + reference), "")).andExpect(status().isNoContent());

        mvc.perform(get(ARTICLES + "/" + reference)).andExpect(status().isNotFound());
        assertThat(jdbc.queryForMap("SELECT actif, deleted_at FROM piece WHERE reference = ?", reference))
                .containsEntry("actif", false).containsEntry("deleted_at", null);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM historique_modification_catalogue h JOIN piece p ON p.id = h.entite_id
                WHERE p.reference = ? AND h.champ_modifie = 'actif' AND h.created_by = ?
                """, Long.class, reference, "clef-api:" + debutDeLaClef)).isEqualTo(1);

        // Un article retiré n'existe plus pour l'écriture, et une référence inconnue ne se retire pas.
        mvc.perform(avecClef(put(ARTICLES + "/" + reference), corps(code, "Plaquettes", "39.90")))
                .andExpect(status().isNotFound());
        mvc.perform(avecClef(delete(ARTICLES + "/" + UUID.randomUUID()), "")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("une clé d'écriture seule ne retire pas : 403, l'article reste en vente")
    void retraitSansPortee() throws Exception {
        UUID reference = creer(code());
        clef = clefs.creer("Écriture seule", Set.of(PorteeClefApi.ECRITURE), UUID.randomUUID()).clefEnClair();

        mvc.perform(avecClef(delete(ARTICLES + "/" + reference), "")).andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("SELECT actif FROM piece WHERE reference = ?", Boolean.class, reference))
                .isTrue();
    }
}
