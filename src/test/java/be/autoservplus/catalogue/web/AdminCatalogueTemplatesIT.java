package be.autoservplus.catalogue.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.service.PanierService;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Rendu des écrans du back-office catalogue (A1-A6) contre le contexte Spring
 * complet : i18n FR/NL par le MessageSource (y compris les messages de contrainte
 * Bean Validation en clés i18n), diagnostic RM-29 à l'écran, sécurité d'URL réelle
 * de SecuriteConfig et CSRF. Les requêtes fixent la locale : MockMvc est anglophone
 * par défaut.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(username = "admin@garage.be", roles = "ADMINISTRATEUR")
@DisplayName("Templates back-office catalogue (integration)")
class AdminCatalogueTemplatesIT extends SocleIntegration {

    @Autowired private MockMvc mvc;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private PieceRepository pieces;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private PanierService panierService;

    private Categorie entretien;
    private Categorie freinage;
    private Prestation vidange;
    private Piece plaquettes;

    @BeforeEach
    void setUp() {
        entretien = categories.save(new Categorie("IT-TPL-ENT", "Entretien", TypeCategorie.SERVICE));
        freinage = categories.save(new Categorie("IT-TPL-FRE", "Freinage", TypeCategorie.PIECE));
        vidange = prestations.save(new Prestation(entretien, "IT-TPL-VID", "Vidange",
                new BigDecimal("49.00"), 30));
        Prestation diagnostic = new Prestation(entretien, "IT-TPL-DIA", "Diagnostic",
                new BigDecimal("39.00"), 20);
        diagnostic.desactiver();
        prestations.save(diagnostic);
        plaquettes = new Piece(freinage, "IT-TPL-001", "Plaquettes avant", new BigDecimal("19.99"));
        plaquettes.setQuantiteStock(10);
        plaquettes = pieces.save(plaquettes);
    }

    @Test
    @DisplayName("la liste des prestations affiche actifs ET inactifs avec leur statut")
    void listePrestationsCompleTe() throws Exception {
        mvc.perform(get("/admin/catalogue/prestations").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Vidange")))
                .andExpect(content().string(containsString("Diagnostic")))
                .andExpect(content().string(containsString("Inactif")))
                .andExpect(content().string(containsString("Nouvelle prestation")));
    }

    @Test
    @DisplayName("prix et taux du catalogue en français : virgule décimale, taux sans décimales nulles")
    void prixEtTauxEnFrancais() throws Exception {
        String liste = mvc.perform(get("/admin/catalogue/prestations").locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(liste).contains("<td>49,00\u00A0€</td>").contains("<td>21\u00A0%</td>")
                .doesNotContain("49.00").doesNotContain("21.00");

        String formulaire = mvc.perform(get("/admin/catalogue/prestations/nouvelle").locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        // HTML brut : le texte lu par jsoup remplace l'espace insécable par une espace simple.
        assertThat(formulaire).contains(">6\u00A0%</option>").contains(">12\u00A0%</option>")
                .contains(">21\u00A0%</option>").doesNotContain(".00 %");
    }

    @Test
    @DisplayName("modification : le code et la référence figés n'ont qu'un id, celui du champ visible")
    void idUniqueDuChampFige() throws Exception {
        Document prestation = Jsoup.parse(mvc.perform(get("/admin/catalogue/prestations/{ref}/modifier",
                        vidange.getReference()).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(prestation.select("[id=code]")).hasSize(1);
        assertThat(prestation.selectFirst("#code").hasAttr("disabled")).isTrue();
        assertThat(prestation.select("input[type=hidden][name=code]").attr("value")).isEqualTo("IT-TPL-VID");
        assertThat(prestation.select("input[type=hidden][name=code]").hasAttr("id")).isFalse();

        Document piece = Jsoup.parse(mvc.perform(get("/admin/catalogue/pieces/{ref}/modifier",
                        plaquettes.getReference()).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(piece.select("[id=referenceFabricant]")).hasSize(1);
        assertThat(piece.selectFirst("#referenceFabricant").hasAttr("disabled")).isTrue();
        assertThat(piece.select("input[type=hidden][name=referenceFabricant]").attr("value")).isEqualTo("IT-TPL-001");
        assertThat(piece.select("input[type=hidden][name=referenceFabricant]").hasAttr("id")).isFalse();
    }

    @Test
    @DisplayName("A1 : la creation aboutit de bout en bout et la prestation est en base")
    void creationDeBoutEnBout() throws Exception {
        mvc.perform(get("/admin/catalogue/prestations/nouvelle").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Nouvelle prestation")))
                .andExpect(content().string(containsString("Entretien")));

        mvc.perform(post("/admin/catalogue/prestations").with(csrf()).locale(Locale.FRENCH)
                        .param("codeCategorie", "IT-TPL-ENT")
                        .param("code", "IT-TPL-GEO")
                        .param("libelle", "Géométrie")
                        .param("prixHtva", "89.00")
                        .param("tauxTva", "21.00")
                        .param("dureeMinutes", "45")
                        .param("actif", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/catalogue/prestations"))
                .andExpect(flash().attributeExists("message"));

        assertThat(prestations.existsByCode("IT-TPL-GEO")).isTrue();
        assertThat(prestations.existsByLibelleIgnoreCase("Géométrie")).isTrue();
    }

    @Test
    @DisplayName("la validation serveur re-affiche le formulaire avec le message i18n de contrainte")
    void validationServeurAvecMessageI18n() throws Exception {
        mvc.perform(post("/admin/catalogue/prestations").with(csrf()).locale(Locale.FRENCH)
                        .param("codeCategorie", "IT-TPL-ENT")
                        .param("code", "IT-TPL-X")
                        .param("libelle", "")
                        .param("prixHtva", "10.00")
                        .param("tauxTva", "21.00")
                        .param("dureeMinutes", "30"))
                .andExpect(status().isOk())
                // Clé {admin.catalogue.validation.libelle} résolue par le MessageSource.
                .andExpect(content().string(containsString("Le nom est obligatoire")));
    }

    @Test
    @DisplayName("A1 : un nom deja pris re-affiche le formulaire avec l erreur sur le champ")
    void nomDupliqueSignaleAuChamp() throws Exception {
        mvc.perform(post("/admin/catalogue/prestations").with(csrf()).locale(Locale.FRENCH)
                        .param("codeCategorie", "IT-TPL-ENT")
                        .param("code", "IT-TPL-VID2")
                        .param("libelle", "Vidange")
                        .param("prixHtva", "59.00")
                        .param("tauxTva", "21.00")
                        .param("dureeMinutes", "30"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("porte déjà ce nom")));

        assertThat(prestations.existsByCode("IT-TPL-VID2")).isFalse();
    }

    @Test
    @DisplayName("RM-29 : la confirmation d une piece au panier ne propose QUE la desactivation")
    void ecranSuppressionPieceReferencee() throws Exception {
        utilisateurs.save(new Utilisateur(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE));
        panierService.ajouterPiece("marie@exemple.be", plaquettes.getReference(), 2);

        mvc.perform(get("/admin/catalogue/pieces/{ref}/supprimer", plaquettes.getReference())
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("seule la désactivation est proposée")))
                .andExpect(content().string(containsString("Désactiver")))
                .andExpect(content().string(not(containsString("Oui, supprimer définitivement"))));
    }

    @Test
    @DisplayName("RM-29 : suppression forcée d'une pièce au panier, refus expliqué, la pièce reste")
    void suppressionForceeDUnePieceReferencee() throws Exception {
        utilisateurs.save(new Utilisateur(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE));
        panierService.ajouterPiece("marie@exemple.be", plaquettes.getReference(), 2);

        mvc.perform(post("/admin/catalogue/pieces/{ref}/supprimer", plaquettes.getReference())
                        .with(csrf()).locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/catalogue/pieces"))
                .andExpect(flash().attribute("erreur", containsString("Suppression impossible")));

        assertThat(pieces.findByReference(plaquettes.getReference())).isPresent();
    }

    @Test
    @DisplayName("RM-29 : suppression forcée d'une prestation au panier, refus expliqué, la prestation reste")
    void suppressionForceeDUnePrestationReferencee() throws Exception {
        utilisateurs.save(new Utilisateur(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE));
        panierService.ajouterService("marie@exemple.be", vidange.getReference(), 1);

        mvc.perform(post("/admin/catalogue/prestations/{ref}/supprimer", vidange.getReference())
                        .with(csrf()).locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/catalogue/prestations"))
                .andExpect(flash().attribute("erreur", containsString("Suppression impossible")));

        assertThat(prestations.findByReference(vidange.getReference())).isPresent();
    }

    @Test
    @DisplayName("RM-29 : la confirmation d une piece jamais referencee propose la suppression definitive")
    void ecranSuppressionPieceLibre() throws Exception {
        mvc.perform(get("/admin/catalogue/pieces/{ref}/supprimer", plaquettes.getReference())
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Oui, supprimer définitivement")))
                .andExpect(content().string(not(containsString("seule la désactivation est proposée"))));
    }

    @Test
    @DisplayName("RM-28 : la desactivation aboutit et la piece disparait du catalogue public")
    void desactivationDeBoutEnBout() throws Exception {
        mvc.perform(post("/admin/catalogue/pieces/{ref}/desactiver", plaquettes.getReference())
                        .with(csrf()).locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("message"));

        assertThat(pieces.findByReference(plaquettes.getReference()).orElseThrow().isActif())
                .isFalse();

        // RM-28 côté public : la pièce n'apparaît plus dans la liste du catalogue.
        mvc.perform(get("/pieces").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Plaquettes avant"))));
    }

    @Test
    @DisplayName("la liste des pièces se filtre par rayon et montre le rayon de chaque pièce")
    void filtreParRayon() throws Exception {
        Categorie interieur = categories.save(new Categorie("IT-TPL-INT", "Intérieur", Rayon.ACCESSOIRES));
        Piece tapis = new Piece(interieur, "IT-TPL-002", "Tapis de sol", new BigDecimal("29.00"));
        pieces.save(tapis);

        mvc.perform(get("/admin/catalogue/pieces").param("rayon", "ACCESSOIRES").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tapis de sol")))
                .andExpect(content().string(not(containsString("Plaquettes avant"))))
                .andExpect(content().string(containsString("<option value=\"ACCESSOIRES\" selected=\"selected\">")));
        mvc.perform(get("/admin/catalogue/pieces").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tapis de sol")))
                .andExpect(content().string(containsString("Plaquettes avant")))
                .andExpect(content().string(containsString("<td>Accessoires</td>")));
    }

    @Test
    @DisplayName("les ecrans sont traduits : la liste rendue en neerlandais")
    void listeEnNeerlandais() throws Exception {
        mvc.perform(get("/admin/catalogue/prestations").locale(Locale.forLanguageTag("nl")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Catalogus van diensten")))
                .andExpect(content().string(containsString("Nieuwe dienst")));
    }

    @Test
    @WithMockUser(username = "membre@exemple.be", roles = "MEMBRE")
    @DisplayName("la securite d URL reelle refuse un membre (403) sur tout /admin/catalogue")
    void interditAuxMembres() throws Exception {
        mvc.perform(get("/admin/catalogue/prestations"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/catalogue/pieces/nouvelle"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("la liste des pièces se filtre par statut et par recherche, et propose d'effacer les filtres")
    void filtresDesPieces() throws Exception {
        mvc.perform(get("/admin/catalogue/pieces").param("actif", "true").param("recherche", "PLAQ")
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Plaquettes avant")))
                .andExpect(content().string(containsString("Effacer les filtres")));
        mvc.perform(get("/admin/catalogue/pieces").param("actif", "false").param("recherche", "IT-TPL-001")
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Plaquettes avant"))))
                .andExpect(content().string(containsString("Aucun article ne correspond à ces filtres.")));
    }

    @Test
    @DisplayName("la liste des prestations se filtre par catégorie et par code")
    void filtresDesPrestations() throws Exception {
        mvc.perform(get("/admin/catalogue/prestations").param("categorie", "IT-TPL-ENT")
                        .param("recherche", "it-tpl-dia").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Diagnostic")))
                .andExpect(content().string(not(containsString("Vidange"))));
    }

    @Test
    @DisplayName("l'écran des catégories liste les catégories avec leurs articles")
    void listeDesCategories() throws Exception {
        mvc.perform(get("/admin/catalogue/categories").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Catégories du catalogue")))
                .andExpect(content().string(containsString("IT-TPL-FRE")))
                .andExpect(content().string(containsString("Nouvelle catégorie")));
    }

    @Test
    @DisplayName("création d'une catégorie de produits de bout en bout, avec son rayon")
    void creationDeCategorie() throws Exception {
        mvc.perform(get("/admin/catalogue/categories/nouvelle").locale(Locale.FRENCH))
                .andExpect(status().isOk());
        mvc.perform(post("/admin/catalogue/categories").with(csrf()).locale(Locale.FRENCH)
                        .param("code", "IT_TPL_LAVE").param("type", "PIECE").param("rayon", "ENTRETIEN")
                        .param("libelle", "Lave-glace").param("ordre", "3"))
                .andExpect(redirectedUrl("/admin/catalogue/categories"))
                .andExpect(flash().attributeExists("message"));

        assertThat(categories.findByCode("IT_TPL_LAVE").orElseThrow().getRayon()).contains(Rayon.ENTRETIEN);
    }

    @Test
    @DisplayName("RM-29 : une catégorie qui porte des articles ne se supprime ni ne se désactive")
    void categorieOccupee() throws Exception {
        mvc.perform(get("/admin/catalogue/categories/{code}/supprimer", "IT-TPL-FRE").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("elle ne peut pas être supprimée")))
                .andExpect(content().string(not(containsString("Oui, supprimer définitivement"))));
        mvc.perform(post("/admin/catalogue/categories/{code}/supprimer", "IT-TPL-FRE").with(csrf())
                        .locale(Locale.FRENCH))
                .andExpect(redirectedUrl("/admin/catalogue/categories"))
                .andExpect(flash().attributeExists("erreur"));
        mvc.perform(post("/admin/catalogue/categories/{code}/desactiver", "IT-TPL-FRE").with(csrf())
                        .locale(Locale.FRENCH))
                .andExpect(flash().attributeExists("erreur"));

        assertThat(categories.findByCode("IT-TPL-FRE").orElseThrow().isActif()).isTrue();
    }

    @Test
    @DisplayName("une catégorie vide se supprime après confirmation")
    void categorieVideSupprimee() throws Exception {
        categories.save(new Categorie("IT-TPL-VIDE", "Vide", Rayon.ACCESSOIRES));

        mvc.perform(get("/admin/catalogue/categories/{code}/supprimer", "IT-TPL-VIDE").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Oui, supprimer définitivement")));
        mvc.perform(post("/admin/catalogue/categories/{code}/supprimer", "IT-TPL-VIDE").with(csrf())
                        .locale(Locale.FRENCH))
                .andExpect(redirectedUrl("/admin/catalogue/categories"))
                .andExpect(flash().attributeExists("message"));

        assertThat(categories.findByCode("IT-TPL-VIDE")).isEmpty();
    }

    @Test
    @DisplayName("POST sans jeton CSRF est rejete")
    void csrfRequis() throws Exception {
        mvc.perform(post("/admin/catalogue/prestations")
                        .param("libelle", "Vidange"))
                .andExpect(status().isForbidden());
    }
}
