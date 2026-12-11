package be.autoservplus.reservation.web;

import be.autoservplus.catalogue.service.dto.PrestationRetenueVue;
import be.autoservplus.common.exception.ConflitConcurrenceException;
import be.autoservplus.common.web.PagesBackOffice;
import be.autoservplus.common.web.PeriodeFiltre;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.StatutRdv;
import be.autoservplus.reservation.service.AdminRdvService;
import be.autoservplus.reservation.service.dto.AgendaAdmin;
import be.autoservplus.reservation.web.dto.MotifForm;
import be.autoservplus.reservation.web.dto.RdvVueAdmin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.thymeleaf.ThymeleafAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.ViewResolver;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Tests web du controleur admin.
 *
 * <p>Une config de securite dediee au test reproduit uniquement la regle d URL
 * {@code /admin/**} de {@code SecuriteConfig}, SANS {@code @EnableMethodSecurity} :
 * le {@code @PreAuthorize} du service reste en prod (defense en profondeur), mais
 * n est pas active ici pour eviter que l AOP wrappe le {@link MockitoBean} et
 * cause des appels vers le vrai code depuis les stubbings.</p>
 *
 * <p>Les templates admin n existent pas encore (arrivent au commit suivant).
 * {@code ThymeleafAutoConfiguration} est exclu du slice, et un {@link ViewResolver}
 * stub prend sa place : le test verifie le nom de vue et le contenu du modele,
 * pas le HTML rendu.</p>
 */
@WebMvcTest(controllers = AdminRdvController.class,
        excludeAutoConfiguration = ThymeleafAutoConfiguration.class)
@Import({AdminRdvControllerTest.SecuriteTest.class, AdminRdvControllerTest.StubViewResolver.class,
        PagesBackOffice.class})
@DisplayName("AdminRdvController")
class AdminRdvControllerTest {

    private static final UUID REF = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired private MockMvc mvc;
    @MockitoBean private AdminRdvService adminRdvs;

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
            // Sans Thymeleaf, ce ViewResolver est le seul de la chaine. Il renvoie
            // pour tout nom de vue une View no-op : le DispatcherServlet appelle
            // render() qui n ecrit rien, le test verifie modele et view name.
            return (viewName, locale) -> (model, request, response) -> { /* no-op */ };
        }
    }

    private RdvVueAdmin vueEnAttente;
    private Rdv rdvMock;

    @BeforeEach
    void setUp() {
        // Reset explicite : le mock adminRdvs est partage entre les @Nested au
        // sein du meme contexte Spring, et le reset automatique de @MockitoBean
        // peut ne pas nettoyer les invocations enregistrees si un stubbing via
        // when() a laisse une invocation « phantom ».
        Mockito.reset(adminRdvs);
        vueEnAttente = new RdvVueAdmin(REF, "RDV-2026-0001",
                "EN_ATTENTE", "10:00", "10:30",
                LocalDateTime.of(2026, 9, 13, 10, 0),
                LocalDateTime.of(2026, 9, 13, 10, 30),
                "Pont 1",
                "Marie Dupont", "marie@exemple.be",
                "VW Golf (1-ABC-123)",
                List.of("Vidange"),
                List.of(new PrestationRetenueVue("Vidange", null, false)),
                "49,00 €", null, null,
                true, true, true, false, false, true, false, null, null);
        rdvMock = mock(Rdv.class);
        when(rdvMock.getNumero()).thenReturn("RDV-2026-0001");
    }

    @Nested
    @DisplayName("liste")
    class Liste {

        @Test
        @DisplayName("expose les trois sections dans le modèle")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void afficheLesTroisSections() throws Exception {
            when(adminRdvs.demandesEnAttente()).thenReturn(List.of(vueEnAttente));
            when(adminRdvs.rendezVousDuJour()).thenReturn(List.of());
            when(adminRdvs.rendezVousPassesSansIssue()).thenReturn(List.of());

            mvc.perform(get("/admin/rendez-vous"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("admin/rendez-vous"))
                    .andExpect(model().attribute("demandesEnAttente", List.of(vueEnAttente)))
                    .andExpect(model().attribute("rendezVousDuJour", List.of()))
                    .andExpect(model().attribute("rendezVousPassesSansIssue", List.of()));
        }

        @Test
        @DisplayName("un membre sans role ADMINISTRATEUR obtient 403")
        @WithMockUser(roles = "MEMBRE")
        void interditAuxMembres() throws Exception {
            mvc.perform(get("/admin/rendez-vous"))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("historique")
    class Historique {

        @Test
        @DisplayName("statut, dates ISO et numéro de page transmis au service")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void filtresTransmis() throws Exception {
            LocalDate du = LocalDate.of(2026, 9, 1);
            LocalDate au = LocalDate.of(2026, 9, 30);
            PeriodeFiltre periode = PeriodeFiltre.de(du, au, LocalDate.of(2026, 10, 1));
            when(adminRdvs.periodeHistorique(du, au)).thenReturn(periode);
            when(adminRdvs.historique(eq(StatutRdv.HONORE), eq(periode),
                    argThat(page -> page.getPageNumber() == 1)))
                    .thenReturn(new PageImpl<>(List.of(vueEnAttente)));

            mvc.perform(get("/admin/rendez-vous/historique")
                            .param("statut", "HONORE").param("du", "2026-09-01").param("au", "2026-09-30")
                            .param("page", "2"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("admin/rendez-vous-historique"))
                    .andExpect(model().attribute("rendezVous", List.of(vueEnAttente)))
                    .andExpect(model().attribute("statut", StatutRdv.HONORE));
        }

        @Test
        @DisplayName("statut vide : tous les statuts, sans erreur de conversion")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void statutVide() throws Exception {
            PeriodeFiltre periode = PeriodeFiltre.de(null, null, LocalDate.of(2026, 10, 1));
            when(adminRdvs.periodeHistorique(null, null)).thenReturn(periode);
            when(adminRdvs.historique(isNull(), eq(periode), any())).thenReturn(Page.empty());

            mvc.perform(get("/admin/rendez-vous/historique").param("statut", ""))
                    .andExpect(status().isOk())
                    .andExpect(model().attribute("rendezVous", List.of()));
        }
    }

    @Nested
    @DisplayName("agenda et détail")
    class AgendaEtDetail {

        @Test
        @DisplayName("agenda sans paramètre : bornes nulles transmises au service")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void agendaParDefaut() throws Exception {
            AgendaAdmin agenda = new AgendaAdmin(LocalDate.of(2026, 9, 13), LocalDate.of(2026, 9, 27),
                    false, List.of(vueEnAttente));
            when(adminRdvs.agenda(null, null)).thenReturn(agenda);

            mvc.perform(get("/admin/rendez-vous/agenda"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("admin/rendez-vous-agenda"))
                    .andExpect(model().attribute("agenda", agenda));
        }

        @Test
        @DisplayName("agenda : dates ISO lues dans la requête")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void agendaBornes() throws Exception {
            LocalDate du = LocalDate.of(2026, 10, 1);
            LocalDate au = LocalDate.of(2026, 10, 3);
            when(adminRdvs.agenda(du, au)).thenReturn(new AgendaAdmin(du, au, false, List.of()));

            mvc.perform(get("/admin/rendez-vous/agenda").param("du", "2026-10-01").param("au", "2026-10-03"))
                    .andExpect(status().isOk());

            verify(adminRdvs).agenda(du, au);
        }

        @Test
        @DisplayName("détail : la vue du rendez-vous est au modèle")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void detail() throws Exception {
            when(adminRdvs.vue(REF)).thenReturn(vueEnAttente);

            mvc.perform(get("/admin/rendez-vous/{ref}", REF))
                    .andExpect(status().isOk())
                    .andExpect(view().name("admin/rendez-vous-detail"))
                    .andExpect(model().attribute("rdv", vueEnAttente));
        }

        @Test
        @DisplayName("un membre n'ouvre ni l'agenda ni le détail")
        @WithMockUser(roles = "MEMBRE")
        void interditAuxMembres() throws Exception {
            mvc.perform(get("/admin/rendez-vous/agenda")).andExpect(status().isForbidden());
            mvc.perform(get("/admin/rendez-vous/{ref}", REF)).andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("confirmer")
    class Confirmer {

        @Test
        @DisplayName("succes : redirect vers la liste avec un flash message")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void confirme() throws Exception {
            doReturn(rdvMock).when(adminRdvs).confirmer(REF);

            doReturn(rdvMock).when(adminRdvs).confirmer(REF);

            mvc.perform(post("/admin/rendez-vous/{ref}/confirmer", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/rendez-vous"))
                    .andExpect(flash().attributeExists("message"));

            verify(adminRdvs).confirmer(REF);
        }

        @Test
        @DisplayName("depuis le détail : retour au détail")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void retourAuDetail() throws Exception {
            doReturn(rdvMock).when(adminRdvs).confirmer(REF);

            mvc.perform(post("/admin/rendez-vous/{ref}/confirmer", REF).param("retour", "detail").with(csrf()))
                    .andExpect(redirectedUrl("/admin/rendez-vous/" + REF));
        }

        @Test
        @DisplayName("retour inconnu : la liste, jamais une adresse fournie par la requête")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void retourInconnu() throws Exception {
            doReturn(rdvMock).when(adminRdvs).confirmer(REF);

            mvc.perform(post("/admin/rendez-vous/{ref}/confirmer", REF)
                            .param("retour", "https://exemple.invalid/").with(csrf()))
                    .andExpect(redirectedUrl("/admin/rendez-vous"));
        }

        @Test
        @DisplayName("conflit de concurrence : redirect avec flash erreur")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void conflitConcurrence() throws Exception {
            doThrow(new ConflitConcurrenceException("Ce rendez-vous a été mis à jour par un autre administrateur."))
                    .when(adminRdvs).confirmer(REF);

            mvc.perform(post("/admin/rendez-vous/{ref}/confirmer", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/rendez-vous"))
                    .andExpect(flash().attributeExists("erreur"));
        }

        @Test
        @DisplayName("transition interdite (RM-10) : redirect avec flash erreur")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void transitionInterdite() throws Exception {
            doThrow(new IllegalStateException("Transition interdite : REFUSE vers CONFIRME (RM-10)."))
                    .when(adminRdvs).confirmer(REF);

            mvc.perform(post("/admin/rendez-vous/{ref}/confirmer", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/rendez-vous"))
                    .andExpect(flash().attributeExists("erreur"));
        }
    }

    @Nested
    @DisplayName("refuser")
    class Refuser {

        @Test
        @DisplayName("GET affiche le formulaire motif avec la vue du RDV")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void afficheFormulaire() throws Exception {
            when(adminRdvs.vue(REF)).thenReturn(vueEnAttente);

            mvc.perform(get("/admin/rendez-vous/{ref}/refuser", REF))
                    .andExpect(status().isOk())
                    .andExpect(view().name("admin/refuser"))
                    .andExpect(model().attributeExists("formulaire"))
                    .andExpect(model().attribute("rdv", vueEnAttente));
        }

        @Test
        @DisplayName("POST motif vide : re-render sans appel au service, avec FieldError")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void motifBlankReRender() throws Exception {
            when(adminRdvs.vue(REF)).thenReturn(vueEnAttente);

            mvc.perform(post("/admin/rendez-vous/{ref}/refuser", REF)
                            .param("motif", "   ")
                            .with(csrf()))
                    .andExpect(status().isOk())
                    .andExpect(view().name("admin/refuser"))
                    .andExpect(model().attributeHasFieldErrors("formulaire", "motif"));

            verify(adminRdvs, never()).refuser(any(), any());
        }

        @Test
        @DisplayName("POST motif valide : redirection vers le détail, service appelé avec le motif")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void motifValideRefuse() throws Exception {
            when(adminRdvs.refuser(REF, "Piece indisponible")).thenReturn(rdvMock);

            mvc.perform(post("/admin/rendez-vous/{ref}/refuser", REF)
                            .param("motif", "Piece indisponible")
                            .with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/rendez-vous/" + REF))
                    .andExpect(flash().attributeExists("message"));

            verify(adminRdvs).refuser(REF, "Piece indisponible");
        }
    }

    @Nested
    @DisplayName("POST /admin/rendez-vous/{ref}/modifier")
    class Deplacer {

        @Test
        @DisplayName("motif au-delà de la borne : écran rendu avec l'erreur, aucun déplacement")
        @WithMockUser(roles = "ADMINISTRATEUR")
        void motifTropLong() throws Exception {
            when(adminRdvs.vue(REF)).thenReturn(vueEnAttente);
            when(adminRdvs.aujourdhui()).thenReturn(LocalDate.of(2026, 9, 1));

            mvc.perform(post("/admin/rendez-vous/{ref}/modifier", REF)
                            .param("motif", "x".repeat(MotifForm.LONGUEUR_MAX + 1))
                            .param("debut", "2026-09-14T08:00:00Z")
                            .param("version", "0")
                            .with(csrf()))
                    .andExpect(status().isOk())
                    .andExpect(view().name("admin/rendez-vous-deplacer"))
                    .andExpect(model().attributeExists("erreurMotif"));

            verify(adminRdvs, never()).deplacer(any(), any(), any(), anyLong());
        }
    }
}
