package be.autoservplus.intervention.web;

import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.common.exception.ConflitConcurrenceException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.web.PagesBackOffice;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.service.ClotureRefuseeException;
import be.autoservplus.intervention.service.InterventionService;
import be.autoservplus.intervention.service.ReleveDeCloture;
import be.autoservplus.intervention.service.dto.ClotureIntervention;
import be.autoservplus.intervention.web.dto.InterventionVueAdmin;
import be.autoservplus.messagerie.service.AdminMessagerieService;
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
import org.springframework.data.domain.PageImpl;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.ViewResolver;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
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
 * WebMvcTest du contrôleur admin des interventions. Même structure que
 * {@code AdminRdvControllerTest} : sécurité d'URL test-only sans
 * {@code @EnableMethodSecurity} (l'AOP interfere avec @MockitoBean), stub
 * ViewResolver pour ne pas dépendre des templates a ce niveau, doReturn/doThrow
 * pour éviter les invocations phantom.
 */
@WebMvcTest(controllers = AdminInterventionController.class,
        excludeAutoConfiguration = ThymeleafAutoConfiguration.class)
@Import({AdminInterventionControllerTest.SecuriteTest.class, AdminInterventionControllerTest.StubViewResolver.class,
        PagesBackOffice.class})
@DisplayName("AdminInterventionController")
class AdminInterventionControllerTest {

    private static final UUID REF = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Autowired private MockMvc mvc;
    @MockitoBean private InterventionService service;
    @MockitoBean private AdminMessagerieService echanges;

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
            return (viewName, locale) -> (model, request, response) -> { /* no-op */ };
        }
    }

    private InterventionVueAdmin vueDemo;
    private Intervention interventionMock;

    @BeforeEach
    void setUp() {
        Mockito.reset(service);
        vueDemo = new InterventionVueAdmin(REF, "INT-2026-0001",
                "PLANIFIEE",
                "RDV-2026-0001",
                null,
                "VW Golf (1-ABC-123)",
                "Marie Dupont", "marie@exemple.be",
                null, null, null,
                List.of(),
                "49,00 €", "59,29 €",
                // peutDemarrer, peutSuspendre, peutReprendre, peutTerminer, peutAnnuler,
                // estEditable, peutAjouterLigne (faux : PLANIFIEE, RM-14), enAttenteValidationMembre
                true, false, false, false, false, true, false,
                false, "49,00 €", "49,00 €", null, null, null, null, null);
        interventionMock = mock(Intervention.class);
        when(interventionMock.getNumero()).thenReturn("INT-2026-0001");
    }

    @Nested
    @DisplayName("liste")
    class Liste {

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("expose les interventions en cours dans le modele")
        void afficheListe() throws Exception {
            when(service.interventions(isNull(), any())).thenReturn(new PageImpl<>(List.of(vueDemo)));

            mvc.perform(get("/admin/interventions"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("admin/interventions"))
                    .andExpect(model().attribute("interventions", List.of(vueDemo)));
        }

        @Test
        @WithMockUser(roles = "MEMBRE")
        @DisplayName("un membre sans role ADMINISTRATEUR obtient 403")
        void interditAuxMembres() throws Exception {
            mvc.perform(get("/admin/interventions"))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("transitions")
    class Transitions {

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("demarrer redirige avec flash message et appelle le service")
        void demarrer() throws Exception {
            doReturn(interventionMock).when(service).demarrer(REF, false);

            mvc.perform(post("/admin/interventions/{ref}/demarrer", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/interventions/" + REF))
                    .andExpect(flash().attributeExists("message"));

            verify(service).demarrer(REF, false);
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("conflit concurrence -> flash erreur")
        void conflit() throws Exception {
            doThrow(new ConflitConcurrenceException("stale"))
                    .when(service).demarrer(REF, false);

            mvc.perform(post("/admin/interventions/{ref}/demarrer", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(flash().attributeExists("erreur"));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("transition interdite (IllegalState) -> flash erreur")
        void transitionInterdite() throws Exception {
            doThrow(new IllegalStateException("Transition d intervention interdite : PLANIFIEE vers TERMINEE."))
                    .when(service).terminer(eq(REF), any());

            mvc.perform(post("/admin/interventions/{ref}/terminer", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(flash().attributeExists("erreur"));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("clôture : la confirmation nomme les pièces ramenées à zéro (Q-H-31)")
        void clotureAvecPlancher() throws Exception {
            doReturn(new ClotureIntervention("INT-2026-0001", List.of("Plaquettes avant", "Disques")))
                    .when(service).terminer(eq(REF), any());

            mvc.perform(post("/admin/interventions/{ref}/terminer", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(flash().attribute("message", containsString("INT-2026-0001")))
                    .andExpect(flash().attribute("message", containsString("Plaquettes avant, Disques")));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("clôture : le relevé saisi arrive au service, kilométrage lu et châssis normalisé")
        void releveTransmis() throws Exception {
            doReturn(new ClotureIntervention("INT-2026-0001", List.of())).when(service).terminer(eq(REF), any());

            mvc.perform(post("/admin/interventions/{ref}/terminer", REF).with(csrf())
                            .param("kilometrage", "123 456").param("numeroChassis", "wvwzzz1kzaw000001"))
                    .andExpect(status().is3xxRedirection());

            verify(service).terminer(REF, new ReleveDeCloture(123_456, "WVWZZZ1KZAW000001"));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("relevé inférieur au précédent : la phrase nomme ce relevé et sa date, le formulaire montre la confirmation")
        void releveInferieur() throws Exception {
            ClotureRefuseeException refus = mock(ClotureRefuseeException.class);
            when(refus.getCleMessage()).thenReturn("admin.intervention.erreur.releve-inferieur");
            when(refus.attendUneConfirmation()).thenReturn(true);
            when(refus.getDernierKilometrage()).thenReturn(987);
            when(refus.getDernierReleveLe()).thenReturn(LocalDate.of(2026, 11, 12));
            doThrow(refus).when(service).terminer(eq(REF), any());

            mvc.perform(post("/admin/interventions/{ref}/terminer", REF).with(csrf())
                            .locale(Locale.FRENCH)
                            .param("kilometrage", "900").param("numeroChassis", "WVWZZZ1KZAW000001"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(flash().attribute("erreur", containsString("dernier relevé de 987 km du 12/11/2026")))
                    .andExpect(flash().attribute("releveAConfirmer", true))
                    .andExpect(flash().attribute("kilometrageSaisi", "900"));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("case de confirmation cochée : elle arrive au service avec le relevé")
        void confirmationTransmise() throws Exception {
            doReturn(new ClotureIntervention("INT-2026-0001", List.of())).when(service).terminer(eq(REF), any());

            mvc.perform(post("/admin/interventions/{ref}/terminer", REF).with(csrf())
                            .param("kilometrage", "900").param("numeroChassis", "WVWZZZ1KZAW000001")
                            .param("confirmeReleveInferieur", "true"))
                    .andExpect(status().is3xxRedirection());

            verify(service).terminer(REF, new ReleveDeCloture(900, "WVWZZZ1KZAW000001", true));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("kilométrage qui n'est pas un nombre : refus avec sa phrase, la saisie revient au formulaire")
        void kilometrageInvalide() throws Exception {
            mvc.perform(post("/admin/interventions/{ref}/terminer", REF).with(csrf())
                            .locale(Locale.FRENCH)
                            .param("kilometrage", "beaucoup").param("numeroChassis", "WVWZZZ1KZAW000001"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(flash().attribute("erreur", containsString("nombre entier")))
                    .andExpect(flash().attribute("kilometrageSaisi", "beaucoup"))
                    .andExpect(flash().attribute("chassisSaisi", "WVWZZZ1KZAW000001"));

            verify(service, Mockito.never()).terminer(any(), any());
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("clôture sans plancher : la confirmation ne parle pas du stock")
        void clotureSansPlancher() throws Exception {
            doReturn(new ClotureIntervention("INT-2026-0001", List.of())).when(service).terminer(eq(REF), any());

            mvc.perform(post("/admin/interventions/{ref}/terminer", REF).with(csrf()).locale(Locale.FRENCH))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(flash().attribute("message", containsString("INT-2026-0001")))
                    .andExpect(flash().attribute("message", not(containsString("stock"))));
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("suspendre redirige avec flash message et appelle le service")
        void suspendre() throws Exception {
            doReturn(interventionMock).when(service).suspendre(REF);

            mvc.perform(post("/admin/interventions/{ref}/suspendre", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/interventions/" + REF))
                    .andExpect(flash().attributeExists("message"));

            verify(service).suspendre(REF);
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("annuler redirige avec flash message et appelle le service")
        void annuler() throws Exception {
            doReturn(interventionMock).when(service).annuler(REF);

            mvc.perform(post("/admin/interventions/{ref}/annuler", REF).with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/interventions/" + REF))
                    .andExpect(flash().attributeExists("message"));

            verify(service).annuler(REF);
        }
    }

    @Nested
    @DisplayName("commentaire et lignes")
    class Edition {

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("POST commentaire appelle le service et redirige")
        void modifierCommentaire() throws Exception {
            doReturn(interventionMock).when(service).modifierCommentaireAdmin(REF, "Piece commandee");

            mvc.perform(post("/admin/interventions/{ref}/commentaire", REF)
                            .param("commentaire", "Piece commandee")
                            .with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(flash().attributeExists("message"));

            verify(service).modifierCommentaireAdmin(REF, "Piece commandee");
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("POST ajouter ligne appelle le service avec les parametres du formulaire")
        void ajouterLigne() throws Exception {
            UUID prestation = UUID.fromString("33333333-3333-3333-3333-333333333333");

            mvc.perform(post("/admin/interventions/{ref}/lignes", REF)
                            .param("prestation", prestation.toString())
                            .param("quantite", "2")
                            .param("choix", "APPORTEES_PAR_CLIENT")
                            .with(csrf()))
                    .andExpect(status().is3xxRedirection());

            verify(service).ajouterLigneMainOeuvre(REF, prestation, BigDecimal.valueOf(2),
                    ChoixPieces.APPORTEES_PAR_CLIENT);
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("POST ajouter une pièce appelle le service et confirme l'ajout (RM-14)")
        void ajouterPiece() throws Exception {
            UUID piece = UUID.fromString("44444444-4444-4444-4444-444444444444");

            mvc.perform(post("/admin/interventions/{ref}/lignes/piece", REF)
                            .param("piece", piece.toString())
                            .param("quantite", "3")
                            .with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/admin/interventions/" + REF))
                    .andExpect(flash().attributeExists("message"));

            verify(service).ajouterLignePiece(REF, piece, (short) 3);
        }

        @Test
        @WithMockUser(roles = "ADMINISTRATEUR")
        @DisplayName("une pièce retirée de la vente entre-temps : message d'erreur, retour au détail")
        void pieceRetiree() throws Exception {
            UUID piece = UUID.fromString("44444444-4444-4444-4444-444444444444");
            doThrow(new RessourceIntrouvableException("Piece", piece))
                    .when(service).ajouterLignePiece(REF, piece, (short) 1);

            mvc.perform(post("/admin/interventions/{ref}/lignes/piece", REF)
                            .param("piece", piece.toString())
                            .param("quantite", "1")
                            .with(csrf()))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(flash().attributeExists("erreur"));
        }
    }
}
