package be.autoservplus.catalogue.web;

import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.service.AdminCatalogueService;
import be.autoservplus.catalogue.service.DoublonCatalogueException;
import be.autoservplus.catalogue.service.dto.CategorieVueAdmin;
import be.autoservplus.catalogue.service.dto.DonneesCategorie;
import be.autoservplus.common.exception.RefusTraduit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.thymeleaf.ThymeleafAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.ViewResolver;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * WebMvcTest du contrôleur des catégories, même structure que
 * {@code AdminPrestationControllerTest} : sécurité d'URL de test, vues sans rendu.
 */
@WebMvcTest(controllers = AdminCategorieController.class,
        excludeAutoConfiguration = ThymeleafAutoConfiguration.class)
@Import({AdminCategorieControllerTest.SecuriteTest.class, AdminCategorieControllerTest.StubViewResolver.class})
@DisplayName("AdminCategorieController")
class AdminCategorieControllerTest {

    private static final String LISTE = "/admin/catalogue/categories";

    @Autowired private MockMvc mvc;
    @MockitoBean private AdminCatalogueService service;

    @TestConfiguration
    static class SecuriteTest {
        @Bean
        SecurityFilterChain filtresTest(HttpSecurity http) throws Exception {
            return http
                    .authorizeHttpRequests(a -> a
                            .requestMatchers("/admin/**").hasRole("ADMINISTRATEUR")
                            .anyRequest().authenticated())
                    .csrf(Customizer.withDefaults())
                    .build();
        }
    }

    @TestConfiguration
    static class StubViewResolver {
        @Bean
        ViewResolver stubViewResolver() {
            return (viewName, locale) -> (model, request, response) -> { /* aucun rendu */ };
        }
    }

    private CategorieVueAdmin filtres;

    @BeforeEach
    void setUp() {
        Mockito.reset(service);
        filtres = new CategorieVueAdmin("P_FILTRES", "Filtres", null, null, null, TypeCategorie.PIECE,
                Rayon.PIECES_AUTO, (short) 1, true, 3, 2);
    }

    @Test
    @WithMockUser(roles = "ADMINISTRATEUR")
    @DisplayName("la liste expose toutes les catégories")
    void liste() throws Exception {
        doReturn(List.of(filtres)).when(service).categoriesPourAdmin();

        mvc.perform(get(LISTE))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/catalogue/categories"))
                .andExpect(model().attribute("categories", List.of(filtres)));
    }

    @Test
    @WithMockUser(roles = "MEMBRE")
    @DisplayName("un membre obtient 403")
    void interditAuxMembres() throws Exception {
        mvc.perform(get(LISTE)).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMINISTRATEUR")
    @DisplayName("création valide : données transmises au service, puis retour à la liste")
    void creation() throws Exception {
        mvc.perform(post(LISTE).with(csrf())
                        .param("code", "P_LAVE_GLACE").param("type", "PIECE").param("rayon", "ENTRETIEN")
                        .param("libelle", "Lave-glace").param("libelleNl", "Ruitenvloeistof").param("ordre", "4"))
                .andExpect(redirectedUrl(LISTE))
                .andExpect(flash().attributeExists("message"));

        verify(service).creerCategorie(new DonneesCategorie("P_LAVE_GLACE", TypeCategorie.PIECE, Rayon.ENTRETIEN,
                "Lave-glace", "Ruitenvloeistof", null, null, (short) 4));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRATEUR")
    @DisplayName("création : un code hors du format est refusé sur le champ, sans appel au service")
    void codeHorsFormat() throws Exception {
        mvc.perform(post(LISTE).with(csrf())
                        .param("code", "p filtres").param("type", "PIECE").param("rayon", "ENTRETIEN")
                        .param("libelle", "Filtres").param("ordre", "1"))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/catalogue/categorie-formulaire"))
                .andExpect(model().attributeHasFieldErrors("formulaire", "code"));

        verify(service, never()).creerCategorie(any(DonneesCategorie.class));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRATEUR")
    @DisplayName("création : un refus du service revient sur le formulaire, rattaché au champ")
    void refusDuService() throws Exception {
        doThrow(new RefusTraduit(null, "admin.categories.erreur.rayon", "sans rayon"))
                .when(service).creerCategorie(any(DonneesCategorie.class));

        mvc.perform(post(LISTE).with(csrf())
                        .param("code", "P_X").param("type", "PIECE").param("libelle", "X").param("ordre", "0"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("formulaire", "rayon"));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRATEUR")
    @DisplayName("création : un code déjà pris est rattaché au champ code")
    void codeEnDouble() throws Exception {
        doThrow(new DoublonCatalogueException("code", "P_FILTRES", "pris"))
                .when(service).creerCategorie(any(DonneesCategorie.class));

        mvc.perform(post(LISTE).with(csrf())
                        .param("code", "P_FILTRES").param("type", "PIECE").param("rayon", "PIECES_AUTO")
                        .param("libelle", "Filtres").param("ordre", "1"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("formulaire", "code"));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRATEUR")
    @DisplayName("modification : code et type relus en base, jamais pris des champs cachés")
    void modificationIgnoreLesChampsCaches() throws Exception {
        doReturn(filtres).when(service).vueCategorie("P_FILTRES");

        mvc.perform(post(LISTE + "/P_FILTRES/modifier").with(csrf())
                        .param("code", "AUTRE").param("type", "SERVICE").param("rayon", "ACCESSOIRES")
                        .param("libelle", "Filtres et cartouches").param("ordre", "2"))
                .andExpect(redirectedUrl(LISTE));

        verify(service).modifierCategorie("P_FILTRES", new DonneesCategorie("P_FILTRES", TypeCategorie.PIECE,
                Rayon.ACCESSOIRES, "Filtres et cartouches", null, null, null, (short) 2));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRATEUR")
    @DisplayName("désactivation refusée : retour à la liste avec le message du refus")
    void desactivationRefusee() throws Exception {
        doReturn(filtres).when(service).vueCategorie("P_FILTRES");
        doThrow(new RefusTraduit(null, "admin.categories.erreur.desactivation", new Object[]{2L}, "occupée"))
                .when(service).desactiverCategorie("P_FILTRES");

        mvc.perform(post(LISTE + "/P_FILTRES/desactiver").with(csrf()))
                .andExpect(redirectedUrl(LISTE))
                .andExpect(flash().attributeExists("erreur"));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRATEUR")
    @DisplayName("suppression : la page de confirmation reçoit le décompte, le refus revient en message")
    void suppression() throws Exception {
        doReturn(filtres).when(service).vueCategorie("P_FILTRES");
        doThrow(new RefusTraduit("RM-29", "admin.categories.erreur.suppression", new Object[]{3L}, "occupée"))
                .when(service).supprimerCategorie(anyString());

        mvc.perform(get(LISTE + "/P_FILTRES/supprimer"))
                .andExpect(view().name("admin/catalogue/categorie-supprimer"))
                .andExpect(model().attribute("categorie", filtres));
        mvc.perform(post(LISTE + "/P_FILTRES/supprimer").with(csrf()))
                .andExpect(redirectedUrl(LISTE))
                .andExpect(flash().attributeExists("erreur"));
    }
}
