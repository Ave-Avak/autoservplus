package be.autoservplus.reservation.web;

import be.autoservplus.catalogue.service.dto.ArticleVue;
import be.autoservplus.catalogue.service.dto.CategorieVue;
import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.StatutRdv;
import be.autoservplus.reservation.service.CreneauIndisponibleException;
import org.hamcrest.Matchers;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.validation.BindingResult;
import be.autoservplus.reservation.service.AdresseRequisePourReserverException;
import be.autoservplus.reservation.service.LimiteDemandesEnAttenteException;
import be.autoservplus.reservation.service.PrestationIndisponibleException;
import be.autoservplus.reservation.service.ExportAgendaService;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.reservation.service.VehiculeService;
import be.autoservplus.reservation.web.dto.RdvForm;
import be.autoservplus.reservation.web.dto.VehiculeVue;
import be.autoservplus.reservation.service.dto.ConditionsReservation;
import be.autoservplus.vente.service.RendezVousCommandeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Rendu du formulaire de prise de rendez-vous.
 *
 * <p>Vérifie que les bornes de la fenêtre de réservation sont poussées dans le HTML au
 * format ISO yyyy-MM-dd. C'est ce format qu'attend l'input HTML5 <code>type="date"</code> :
 * le rendre au format belge dd/MM/yyyy casserait la validation côté navigateur. Les
 * valeurs viennent du service. Le test fige la fenêtre pour vérifier la sortie exacte.</p>
 */
@WebMvcTest(RdvController.class)
@DisplayName("RdvController : formulaire")
class RdvControllerFormulaireTest {

    /**
     * Le formulaire est rendu au gabarit du site, dont le titre et le pied lisent l'identité
     * du garage. Un @WebMvcTest ne charge pas la configuration qui la construit.
     */
    @TestConfiguration
    static class Garage {
        @Bean
        IdentiteGarage identiteGarage() {
            return new IdentiteGarage("Garage Test", "Garage de démonstration", "SRL",
                    "Rue de l'Atelier", "12", "1000", "Bruxelles", "Belgique", "0123.456.789",
                    "RPM Bruxelles", "BE0123456789", "BE68 5390 0754 7034", "+32 2 000 00 00",
                    "atelier@exemple.be");
        }
    }

    @Autowired private MockMvc mvc;
    @MockitoBean private RdvService rdvs;
    @MockitoBean private VehiculeService vehicules;
    @MockitoBean private ExportAgendaService agendas;
    @MockitoBean private RendezVousCommandeService commandesAPlanifier;

    @BeforeEach
    void confirmationAutomatique() {
        when(rdvs.conditions()).thenReturn(new ConditionsReservation(true, 24, "+32 2 000 00 00"));
    }

    @Test
    @DisplayName("propose les jours réservables des prestations, au format ISO yyyy-MM-dd, le premier coché (K14)")
    @WithMockUser(username = "membre@exemple.be")
    void joursReservablesProposes() throws Exception {
        LocalDate premier = LocalDate.of(2026, 9, 15);
        LocalDate suivant = LocalDate.of(2026, 9, 17);
        UUID vidange = UUID.randomUUID();

        when(rdvs.premierJourReservable()).thenReturn(premier);
        when(rdvs.dernierJourReservable()).thenReturn(LocalDate.of(2026, 11, 14));
        when(rdvs.prestationsProposees()).thenReturn(Map.of());
        when(rdvs.prestationPreselectionnee(vidange.toString())).thenReturn(Optional.of(vidange));
        when(rdvs.joursReservablesPour(List.of(vidange))).thenReturn(List.of(premier, suivant));
        when(rdvs.creneauxPour(premier, List.of(vidange))).thenReturn(List.of());
        when(vehicules.vuesDuMembre("membre@exemple.be")).thenReturn(List.of(
                new VehiculeVue(UUID.randomUUID(), "1-ABC-123", "VW", "Golf",
                        "DIESEL", (short) 2020, 100000, null, "VW Golf (1-ABC-123)")));

        mvc.perform(get("/mes-rendez-vous/nouveau").param("prestation", vidange.toString())
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"2026-09-15\" checked")))
                .andExpect(content().string(containsString("value=\"2026-09-17\"")))
                // Le client qui ne connaît pas sa panne est mené au diagnostic dès l'étape 2.
                .andExpect(content().string(containsString("dans la catégorie Diagnostic, puis décrivez ce que vous constatez")))
                // Le premier jour listé est la prochaine disponibilité : aucune mention ne le dit.
                .andExpect(content().string(Matchers.not(containsString("Prochaine disponibilité"))))
                .andExpect(content().string(Matchers.not(containsString("type=\"date\""))));
    }

    @Test
    @DisplayName("une prestation reçue de sa fiche est cochée d'avance")
    @WithMockUser(username = "membre@exemple.be")
    void prestationPreselectionnee() throws Exception {
        UUID vidange = UUID.randomUUID();
        stubsFormulaire();
        when(rdvs.prestationPreselectionnee(vidange.toString())).thenReturn(Optional.of(vidange));

        mvc.perform(get("/mes-rendez-vous/nouveau").param("prestation", vidange.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("formulaire",
                        Matchers.hasProperty("prestations", Matchers.contains(vidange))));
    }

    @Test
    @DisplayName("une prestation inconnue ou malformée n'empêche pas d'ouvrir le formulaire")
    @WithMockUser(username = "membre@exemple.be")
    void prestationIgnoree() throws Exception {
        stubsFormulaire();
        when(rdvs.prestationPreselectionnee("pas-une-reference")).thenReturn(Optional.empty());

        mvc.perform(get("/mes-rendez-vous/nouveau").param("prestation", "pas-une-reference"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("formulaire",
                        Matchers.hasProperty("prestations", Matchers.empty())));
    }

    // --- routage des refus métier vers les champs du formulaire -----------------------
    //
    // Le routage se fait par TYPE d'exception, plus par le code de règle : chaque
    // branche est testée contre le rendu réel du template, préfixe [RM-xx] banni.

    /** Stubs nécessaires au re-rendu du formulaire après un refus (retourFormulaire). */
    /** Deux catégories : la vidange en entretien, les plaquettes au freinage. */
    private static Map<CategorieVue, List<ArticleVue>> deuxCategories(UUID vidange, UUID plaquettes) {
        Map<CategorieVue, List<ArticleVue>> offre = new LinkedHashMap<>();
        offre.put(new CategorieVue("ENTRETIEN", "Entretien courant", null), List.of(prestation(vidange, "Vidange")));
        offre.put(new CategorieVue("FREINAGE", "Freinage", null), List.of(prestation(plaquettes, "Plaquettes avant")));
        return offre;
    }

    private static ArticleVue prestation(UUID reference, String libelle) {
        return new ArticleVue(reference, "P-" + libelle, libelle, null, "Entretien",
                new BigDecimal("49.00"), new BigDecimal("59.29"), 30, null, true);
    }

    @Test
    @DisplayName("sections repliables : seule celle de la prestation arrivée par son lien est ouverte, avec son compte")
    @WithMockUser(username = "membre@exemple.be")
    void sectionDeLaPrestationChoisieOuverte() throws Exception {
        UUID vidange = UUID.randomUUID();
        UUID plaquettes = UUID.randomUUID();
        stubsFormulaire();
        when(rdvs.prestationsProposees()).thenReturn(deuxCategories(vidange, plaquettes));
        when(rdvs.prestationPreselectionnee(vidange.toString())).thenReturn(Optional.of(vidange));
        when(rdvs.joursReservablesPour(List.of(vidange))).thenReturn(List.of(LocalDate.of(2026, 9, 15)));

        Document page = Jsoup.parse(mvc.perform(get("/mes-rendez-vous/nouveau")
                        .param("prestation", vidange.toString()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        Element entretien = page.selectFirst("button[aria-controls=categorie-ENTRETIEN]");
        assertThat(entretien).isNotNull();
        assertThat(entretien.attr("aria-expanded")).isEqualTo("true");
        assertThat(entretien.attr("data-bs-toggle")).isEqualTo("collapse");
        assertThat(entretien.attr("data-bs-target")).isEqualTo("#categorie-ENTRETIEN");
        assertThat(entretien.hasClass("collapsed")).isFalse();
        assertThat(entretien.parent().tagName()).isEqualTo("h2");
        assertThat(entretien.text()).isEqualTo("Entretien courant 1 choisie");
        assertThat(page.getElementById("categorie-ENTRETIEN").classNames()).contains("collapse", "show");
        assertThat(page.selectFirst("#categorie-ENTRETIEN #p-" + vidange).hasAttr("checked")).isTrue();

        Element freinage = page.selectFirst("button[aria-controls=categorie-FREINAGE]");
        assertThat(freinage.attr("aria-expanded")).isEqualTo("false");
        assertThat(freinage.hasClass("collapsed")).isTrue();
        assertThat(freinage.text()).isEqualTo("Freinage");
        assertThat(page.getElementById("categorie-FREINAGE").classNames()).contains("collapse").doesNotContain("show");
        // Variante toujours ouverte : ouvrir une section ne referme pas les autres.
        assertThat(page.select(".categories-prestations [data-bs-parent]")).isEmpty();

        assertThat(page.select(".resume-choix li")).extracting(Element::text).containsExactly("Vidange");
    }

    @Test
    @DisplayName("sections repliables : un formulaire refusé rouvre les sections des cases cochées")
    @WithMockUser(username = "membre@exemple.be")
    void sectionsRouvertesApresUneErreur() throws Exception {
        UUID vidange = UUID.randomUUID();
        UUID plaquettes = UUID.randomUUID();
        stubsFormulaire();
        when(rdvs.prestationsProposees()).thenReturn(deuxCategories(vidange, plaquettes));

        // Sans véhicule ni heure : le formulaire revient en erreur, les deux cases cochées.
        Document page = Jsoup.parse(mvc.perform(post("/mes-rendez-vous/nouveau").with(csrf())
                        .param("prestations", vidange.toString(), plaquettes.toString())
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        assertThat(page.select(".categories-prestations button.accordion-button"))
                .allSatisfy(bouton -> assertThat(bouton.attr("aria-expanded")).isEqualTo("true"));
        assertThat(page.select(".categories-prestations .accordion-collapse"))
                .allSatisfy(section -> assertThat(section.classNames()).contains("show"));
        assertThat(page.select(".resume-choix li")).extracting(Element::text)
                .containsExactly("Vidange", "Plaquettes avant");
    }

    @Test
    @DisplayName("sections repliables : cocher une case renvoie le résumé et le compte de chaque section, hors bande")
    @WithMockUser(username = "membre@exemple.be")
    void compteRenvoyeHorsBande() throws Exception {
        UUID vidange = UUID.randomUUID();
        UUID plaquettes = UUID.randomUUID();
        when(rdvs.prestationsProposees()).thenReturn(deuxCategories(vidange, plaquettes));
        when(rdvs.joursReservablesPour(List.of(plaquettes))).thenReturn(List.of(LocalDate.of(2026, 9, 15)));
        when(rdvs.creneauxPour(any(), any())).thenReturn(List.of());

        Document fragment = Jsoup.parseBodyFragment(mvc.perform(get("/mes-rendez-vous/nouveau/jours")
                        .param("prestations", plaquettes.toString()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        Element freinage = fragment.getElementById("compte-FREINAGE");
        assertThat(freinage.attr("hx-swap-oob")).isEqualTo("true");
        assertThat(freinage.text()).isEqualTo("1 choisie");
        Element entretien = fragment.getElementById("compte-ENTRETIEN");
        assertThat(entretien.attr("hx-swap-oob")).isEqualTo("true");
        assertThat(entretien.text()).isEmpty();
        assertThat(fragment.select(".resume-choix li")).extracting(Element::text).containsExactly("Plaquettes avant");
    }

    private void stubsFormulaire() {
        when(rdvs.premierJourReservable()).thenReturn(LocalDate.of(2026, 9, 15));
        when(rdvs.dernierJourReservable()).thenReturn(LocalDate.of(2026, 11, 14));
        when(rdvs.prestationsProposees()).thenReturn(Map.of());
        when(rdvs.creneauxPour(any(), any())).thenReturn(List.of());
        // Au moins un véhicule : sans lui, le template court-circuite le formulaire
        // (« enregistrez d'abord un véhicule ») et aucune erreur de champ ne s'affiche.
        when(vehicules.vuesDuMembre("membre@exemple.be")).thenReturn(List.of(
                new VehiculeVue(UUID.randomUUID(), "1-ABC-123", "VW", "Golf",
                        "DIESEL", (short) 2020, 100000, null, "VW Golf (1-ABC-123)")));
    }

    private MockHttpServletRequestBuilder
            postReservation() {
        return post("/mes-rendez-vous/nouveau").with(csrf())
                .param("vehicule", UUID.randomUUID().toString())
                .param("prestations", UUID.randomUUID().toString())
                .param("date", "2026-09-15")
                .param("debut", "2026-09-15T08:00:00Z")
                .locale(Locale.FRENCH);
    }

    @Test
    @WithMockUser(username = "membre@exemple.be")
    @DisplayName("prestation indisponible : erreur sous « prestations », message sans prefixe [RM-...]")
    void prestationIndisponibleSousLeChampPrestations() throws Exception {
        stubsFormulaire();
        when(rdvs.reserver(any(), any(), any(), any(), any(), any()))
                .thenThrow(new PrestationIndisponibleException("Vidange"));

        mvc.perform(postReservation())
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("formulaire", "prestations"))
                .andExpect(content().string(containsString("La prestation Vidange n&#39;est plus proposée.")))
                .andExpect(content().string(not(containsString("[RM-"))));
    }

    @Test
    @WithMockUser(username = "membre@exemple.be")
    @DisplayName("adresse incomplète : l'avis s'affiche avec le formulaire, et le lien du profil ramène ici")
    void avisAdresseIncomplete() throws Exception {
        stubsFormulaire();
        when(rdvs.adresseACompleter("membre@exemple.be")).thenReturn(true);

        mvc.perform(get("/mes-rendez-vous/nouveau").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Votre adresse est incomplète.")))
                .andExpect(content().string(containsString("/mon-profil?retour=/mes-rendez-vous/nouveau")));
    }

    @Test
    @WithMockUser(username = "membre@exemple.be")
    @DisplayName("adresse complète : aucun avis sur le formulaire")
    void sansAvisAdresse() throws Exception {
        stubsFormulaire();

        mvc.perform(get("/mes-rendez-vous/nouveau").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Votre adresse est incomplète."))));
    }

    @Test
    @WithMockUser(username = "membre@exemple.be")
    @DisplayName("réservation refusée faute d'adresse : un seul message, le refus, et les choix gardés pour le retour")
    void adresseRequiseUnSeulMessage() throws Exception {
        stubsFormulaire();
        when(rdvs.adresseACompleter("membre@exemple.be")).thenReturn(true);
        when(rdvs.reserver(any(), any(), any(), any(), any(), any()))
                .thenThrow(new AdresseRequisePourReserverException());
        MockHttpSession session = new MockHttpSession();

        mvc.perform(postReservation().session(session))
                .andExpect(status().isOk())
                .andExpect(resultat -> {
                    BindingResult liaison = (BindingResult) resultat.getModelAndView()
                            .getModel().get(BindingResult.MODEL_KEY_PREFIX + "formulaire");
                    assertThat(liaison.getErrorCount()).isZero();
                })
                .andExpect(content().string(containsString("Complétez votre adresse dans votre profil avant de réserver")))
                // Ni l'avis d'avant l'envoi, ni le cadre des erreurs de champ, vide ici.
                .andExpect(content().string(not(containsString("Votre adresse est incomplète."))))
                .andExpect(content().string(not(containsString("Corrigez les points suivants"))));

        // Au retour du profil, le formulaire reprend le créneau choisi, une seule fois.
        mvc.perform(get("/mes-rendez-vous/nouveau").session(session).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(resultat -> {
                    RdvForm repris = (RdvForm) resultat.getModelAndView().getModel().get("formulaire");
                    assertThat(repris.getDebut()).isEqualTo("2026-09-15T08:00:00Z");
                    assertThat(repris.getPrestations()).hasSize(1);
                });
        assertThat(session.getAttribute("reservationEnAttente")).isNull();
    }

    @Test
    @WithMockUser(username = "membre@exemple.be")
    @DisplayName("plafond de demandes : erreur GLOBALE, pas sous « prestations »")
    void plafondDemandesEnErreurGlobale() throws Exception {
        stubsFormulaire();
        when(rdvs.reserver(any(), any(), any(), any(), any(), any()))
                .thenThrow(new LimiteDemandesEnAttenteException(3));

        mvc.perform(postReservation())
                .andExpect(status().isOk())
                // Le plafond porte sur le COMPTE : l'ancrer sous « prestations »
                // disait au membre de corriger un choix qui n'est pas en cause.
                // Zéro erreur de CHAMP, exactement une erreur GLOBALE.
                .andExpect(resultat -> {
                    BindingResult liaison = (BindingResult) resultat.getModelAndView()
                            .getModel().get(BindingResult.MODEL_KEY_PREFIX + "formulaire");
                    assertThat(liaison.getFieldErrorCount()).isZero();
                    assertThat(liaison.getGlobalErrorCount()).isEqualTo(1);
                })
                // ... et le message doit rester visible : le gabarit ne rendait
                // aucune erreur globale avant cette correction.
                .andExpect(content().string(containsString("3 demandes en attente")))
                // Aucune erreur de champ : le cadre qui les résume ne s'affiche pas vide.
                .andExpect(content().string(not(containsString("Corrigez les points suivants"))));
    }

    @Test
    @WithMockUser(username = "membre@exemple.be")
    @DisplayName("confirmé d'office : le message dit que le rendez-vous est confirmé")
    void messageRendezVousConfirme() throws Exception {
        Rdv cree = rdv(StatutRdv.CONFIRME);
        when(rdvs.reserver(any(), any(), any(), any(), any(), any())).thenReturn(cree);

        mvc.perform(postReservation().locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("message", "Votre rendez-vous RDV-2026-0042 est confirmé."));
        mvc.perform(postReservation().locale(Locale.of("nl")))
                .andExpect(flash().attribute("message", "Uw afspraak RDV-2026-0042 is bevestigd."));
    }

    @Test
    @WithMockUser(username = "membre@exemple.be")
    @DisplayName("en attente : le message annonce la confirmation du garage")
    void messageDemandeEnAttente() throws Exception {
        Rdv cree = rdv(StatutRdv.EN_ATTENTE);
        when(rdvs.reserver(any(), any(), any(), any(), any(), any())).thenReturn(cree);

        mvc.perform(postReservation().locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("message",
                        "Votre demande RDV-2026-0042 a bien été enregistrée. Le garage vous confirmera le rendez-vous."));
    }

    private static Rdv rdv(StatutRdv statut) {
        Rdv rdv = mock(Rdv.class);
        when(rdv.getNumero()).thenReturn("RDV-2026-0042");
        when(rdv.getStatut()).thenReturn(statut);
        return rdv;
    }

    @Test
    @WithMockUser(username = "membre@exemple.be")
    @DisplayName("creneau indisponible : erreur sous « debut », message sans prefixe [RM-...]")
    void creneauIndisponibleSousLeChampDebut() throws Exception {
        stubsFormulaire();
        when(rdvs.reserver(any(), any(), any(), any(), any(), any()))
                .thenThrow(new CreneauIndisponibleException(CreneauIndisponibleException.PRIS,
                        "Ce créneau vient d'être pris. Choisissez-en un autre."));

        mvc.perform(postReservation())
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("formulaire", "debut"))
                .andExpect(content().string(containsString("Ce créneau vient d&#39;être pris. Choisissez-en un autre.")))
                .andExpect(content().string(not(containsString("[RM-"))));
    }

    @Test
    @DisplayName("mode manuel : délai de réponse et téléphone du garage annoncés")
    @WithMockUser(username = "membre@exemple.be")
    void conditionsModeManuel() throws Exception {
        stubsFormulaire();
        when(rdvs.conditions()).thenReturn(new ConditionsReservation(false, 36, "+32 2 123 45 67"));

        mvc.perform(get("/mes-rendez-vous/nouveau").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Le garage vous répond sous 36 heures.")))
                .andExpect(content().string(containsString("Attendez sa confirmation avant de vous organiser.")))
                .andExpect(content().string(containsString("href=\"tel:+3221234567\"")));
    }

    @Test
    @DisplayName("confirmation automatique : téléphone annoncé, aucun délai de réponse")
    @WithMockUser(username = "membre@exemple.be")
    void conditionsConfirmationAutomatique() throws Exception {
        stubsFormulaire();

        mvc.perform(get("/mes-rendez-vous/nouveau").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Pour un rendez-vous plus rapproché, appelez le garage au")))
                .andExpect(content().string(not(containsString("Le garage vous répond sous"))));
    }
}
