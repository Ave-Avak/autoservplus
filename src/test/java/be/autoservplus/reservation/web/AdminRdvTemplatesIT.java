package be.autoservplus.reservation.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.*;
import be.autoservplus.reservation.repository.*;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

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
 * Rendu Thymeleaf des trois templates admin contre le contexte Spring Boot complet.
 *
 * <p>Complémentaire de {@code AdminRdvControllerTest} qui vit dans un slice
 * @WebMvcTest sans templates. Ici on charge le vrai moteur Thymeleaf : une erreur
 * de parsing, un accesseur de record oublié ou un attribut de modèle mal nommé
 * font échouer le test au premier rendu, plutôt qu'au premier clic en prod.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(AdminRdvTemplatesIT.HorlogeFixe.class)
@WithMockUser(username = "admin@garage.be", roles = "ADMINISTRATEUR")
@DisplayName("Templates admin (integration)")
class AdminRdvTemplatesIT extends SocleIntegration {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");

    /**
     * Mardi 24 novembre 2026, midi à Bruxelles. Les dates du test se comptent depuis cet
     * instant, et non depuis l'horloge réelle : le rendez-vous à venir était fixé au
     * 1er décembre 2026, et dès cette heure-là le lien de confirmation disparaissait du détail.
     */
    private static final Instant INSTANT_FIGE = LocalDate.of(2026, 11, 24).atTime(12, 0).atZone(BRUXELLES).toInstant();
    private static final LocalDate JOUR_A_VENIR = INSTANT_FIGE.atZone(BRUXELLES).toLocalDate().plusWeeks(1);
    private static final Instant PASSE = JOUR_A_VENIR.minusWeeks(4).atTime(10, 0).atZone(BRUXELLES).toInstant();

    @TestConfiguration
    static class HorlogeFixe {
        @Bean
        @Primary
        Clock horlogeFigee() {
            return Clock.fixed(INSTANT_FIGE, BRUXELLES);
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private PosteAtelierRepository postes;
    @Autowired private RdvRepository rdvs;

    private UUID reference;
    private UUID passeEnAttente;
    private UUID passeConfirme;

    @BeforeEach
    void setUp() {
        Utilisateur marie = utilisateurs.save(new Utilisateur(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE));
        Vehicule golf = vehicules.save(new Vehicule(marie, "1-ABC-123", "VW", "Golf", Motorisation.DIESEL));
        Categorie entretien = categories.save(new Categorie("IT-TPL", "Entretien", TypeCategorie.SERVICE));
        Prestation vidange = prestations.save(new Prestation(entretien, "IT-TPL-VID", "Vidange", new BigDecimal("49.00"), 30));
        PosteAtelier pont = postes.save(new PosteAtelier("Pont de test"));

        Rdv rdv = new Rdv("RDV-TPL-0001", marie, golf, pont,
                JOUR_A_VENIR.atTime(10, 0).atZone(BRUXELLES).toInstant(),
                Duration.ofMinutes(30), List.of(vidange), "Contrôle annuel");
        reference = rdvs.saveAndFlush(rdv).getReference();

        // Début passé pour l'horloge figée : seule la garde du début est en jeu.
        Instant passe = PASSE;
        passeEnAttente = rdvs.saveAndFlush(new Rdv("RDV-TPL-0002", marie, golf, pont, passe,
                Duration.ofMinutes(30), List.of(vidange), null)).getReference();
        Rdv confirme = new Rdv("RDV-TPL-0003", marie, golf, pont, passe.plus(Duration.ofHours(1)),
                Duration.ofMinutes(30), List.of(vidange), null);
        confirme.confirmer(passe.minus(Duration.ofDays(1)));
        passeConfirme = rdvs.saveAndFlush(confirme).getReference();
    }

    @Test
    @DisplayName("GET /admin/rendez-vous rend la liste sans erreur de template")
    void listeRendezVous() throws Exception {
        mvc.perform(get("/admin/rendez-vous").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Administration des rendez-vous")))
                .andExpect(content().string(containsString("Demandes en attente")))
                .andExpect(content().string(containsString("Rendez-vous du jour à traiter")))
                // Une ligne par demande, le montant sous un en-tête qui dit s'il est TVA comprise.
                .andExpect(content().string(containsString("<caption id=\"legende-en-attente\"")))
                .andExpect(content().string(containsString(">Montant TVAC</th>")))
                .andExpect(content().string(containsString("/admin/rendez-vous/" + reference + "/confirmer")));
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/{ref}/refuser rend le formulaire avec le contexte")
    void formulaireRefuser() throws Exception {
        mvc.perform(get("/admin/rendez-vous/{ref}/refuser", reference).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Refuser un rendez-vous")))
                .andExpect(content().string(containsString("RDV-TPL-0001")))
                .andExpect(content().string(containsString("marie@exemple.be")));
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/{ref}/annuler rend le formulaire avec le contexte")
    void formulaireAnnuler() throws Exception {
        mvc.perform(get("/admin/rendez-vous/{ref}/annuler", reference).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Annuler un rendez-vous")))
                .andExpect(content().string(containsString("RDV-TPL-0001")))
                .andExpect(content().string(containsString("marie@exemple.be")));
    }

    @Test
    @DisplayName("GET /admin/rendez-vous rend aussi la section des rendez-vous passés sans issue")
    void listeSectionPasses() throws Exception {
        mvc.perform(get("/admin/rendez-vous").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Rendez-vous passés sans issue")))
                .andExpect(content().string(containsString("href=\"/admin/rendez-vous/agenda\"")));
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/agenda rend la période et le lien vers le détail")
    void agenda() throws Exception {
        mvc.perform(get("/admin/rendez-vous/agenda").param("du", JOUR_A_VENIR.toString()).param("au", JOUR_A_VENIR.toString()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Agenda des rendez-vous")))
                .andExpect(content().string(containsString("value=\"" + JOUR_A_VENIR + "\"")))
                .andExpect(content().string(containsString("RDV-TPL-0001")))
                .andExpect(content().string(containsString("href=\"/admin/rendez-vous/" + reference + "\"")))
                .andExpect(content().string(containsString("Pont de test")));
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/agenda sans paramètre : période du jour, sans erreur")
    void agendaParDefaut() throws Exception {
        mvc.perform(get("/admin/rendez-vous/agenda").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"du\"")))
                .andExpect(content().string(containsString("Agenda des rendez-vous")));
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/agenda sur une période vide : message")
    void agendaVide() throws Exception {
        mvc.perform(get("/admin/rendez-vous/agenda").param("du", JOUR_A_VENIR.minusDays(1).toString()).param("au", JOUR_A_VENIR.minusDays(1).toString()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Aucun rendez-vous sur cette période.")));
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/agenda avec une fin avant le début : message, aucun tableau")
    void agendaPeriodeInversee() throws Exception {
        mvc.perform(get("/admin/rendez-vous/agenda").param("du", JOUR_A_VENIR.plusDays(1).toString()).param("au", JOUR_A_VENIR.toString()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("La date de fin précède la date de début.")))
                .andExpect(content().string(not(containsString("RDV-TPL-0001"))));
    }

    @Test
    @DisplayName("agenda et fiche : l'auteur de chaque annulation, traduit depuis son origine (V1002)")
    void auteurDesAnnulations() throws Exception {
        Utilisateur marie = utilisateurs.findByEmail("marie@exemple.be").orElseThrow();
        Vehicule golf = vehicules.findByMembre("marie@exemple.be").getFirst();
        PosteAtelier pont = postes.findAll().stream()
                .filter(p -> "Pont de test".equals(p.getLibelle())).findFirst().orElseThrow();
        Prestation vidange = prestations.findAll().stream()
                .filter(p -> "IT-TPL-VID".equals(p.getCode())).findFirst().orElseThrow();
        Rdv parLeMembre = new Rdv("RDV-TPL-0011", marie, golf, pont,
                JOUR_A_VENIR.atTime(13, 0).atZone(BRUXELLES).toInstant(), Duration.ofMinutes(30), List.of(vidange), null);
        parLeMembre.annulerParLeMembre(INSTANT_FIGE, Duration.ofHours(24));
        Rdv parLeGarage = new Rdv("RDV-TPL-0012", marie, golf, pont,
                JOUR_A_VENIR.atTime(14, 0).atZone(BRUXELLES).toInstant(), Duration.ofMinutes(30), List.of(vidange), null);
        parLeGarage.annulerParLeGarage("Pont en panne", INSTANT_FIGE);
        Rdv compteSupprime = new Rdv("RDV-TPL-0013", marie, golf, pont,
                JOUR_A_VENIR.atTime(15, 0).atZone(BRUXELLES).toInstant(), Duration.ofMinutes(30), List.of(vidange), null);
        compteSupprime.annulerALaSuppressionDuCompte(INSTANT_FIGE);
        rdvs.saveAndFlush(parLeMembre);
        rdvs.saveAndFlush(parLeGarage);
        UUID supprime = rdvs.saveAndFlush(compteSupprime).getReference();

        String jour = JOUR_A_VENIR.toString();
        mvc.perform(get("/admin/rendez-vous/agenda").param("du", jour).param("au", jour).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("Annulé par le client")))
                .andExpect(content().string(containsString("Annulé par le garage")))
                .andExpect(content().string(containsString("Annulé : compte supprimé par le client")));
        mvc.perform(get("/admin/rendez-vous/agenda").param("du", jour).param("au", jour).locale(Locale.forLanguageTag("nl")))
                .andExpect(content().string(containsString("Geannuleerd: account verwijderd door de klant")));
        mvc.perform(get("/admin/rendez-vous/agenda").param("du", jour).param("au", jour).locale(Locale.ENGLISH))
                .andExpect(content().string(containsString("Cancelled: account deleted by the customer")));
        mvc.perform(get("/admin/rendez-vous/{ref}", supprime).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Annulé : compte supprimé par le client")));
        assertThat(rdvs.findByReference(supprime).orElseThrow().getOrigineAnnulation())
                .isEqualTo(OrigineAnnulation.SUPPRESSION_COMPTE);
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/agenda en néerlandais")
    void agendaNeerlandais() throws Exception {
        mvc.perform(get("/admin/rendez-vous/agenda").locale(Locale.forLanguageTag("nl")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Agenda van de afspraken")));
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/{ref} rend le détail et les actions du statut")
    void detail() throws Exception {
        mvc.perform(get("/admin/rendez-vous/{ref}", reference).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Rendez-vous RDV-TPL-0001")))
                .andExpect(content().string(containsString("Pont de test")))
                .andExpect(content().string(containsString("Contrôle annuel")))
                .andExpect(content().string(containsString("/admin/rendez-vous/" + reference + "/confirmer")))
                .andExpect(content().string(containsString("name=\"retour\" value=\"detail\"")))
                .andExpect(content().string(containsString("/admin/rendez-vous/" + reference + "/refuser")));
    }

    @Test
    @DisplayName("demande dont le début est passé : refus proposé, confirmation absente")
    void detailDemandePassee() throws Exception {
        mvc.perform(get("/admin/rendez-vous/{ref}", passeEnAttente).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/admin/rendez-vous/" + passeEnAttente + "/refuser")))
                .andExpect(content().string(not(containsString("/admin/rendez-vous/" + passeEnAttente + "/confirmer"))))
                .andExpect(content().string(not(containsString("/admin/rendez-vous/" + passeEnAttente + "/annuler"))));
    }

    @Test
    @DisplayName("confirmation forcée d'une demande passée : message, statut inchangé")
    void confirmationForceeRefusee() throws Exception {
        mvc.perform(post("/admin/rendez-vous/{ref}/confirmer", passeEnAttente)
                        .param("retour", "detail").with(csrf()).locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/rendez-vous/" + passeEnAttente))
                .andExpect(flash().attribute("erreur", containsString("ne peut plus être confirmé")));
        assertThat(rdvs.findByReference(passeEnAttente).orElseThrow().getStatut()).isEqualTo(StatutRdv.EN_ATTENTE);
    }

    @Test
    @DisplayName("rendez-vous confirmé dont le début est passé : honoré proposé, annulation absente")
    void detailConfirmePasse() throws Exception {
        mvc.perform(get("/admin/rendez-vous/{ref}", passeConfirme).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/admin/rendez-vous/" + passeConfirme + "/honorer")))
                .andExpect(content().string(not(containsString("/admin/rendez-vous/" + passeConfirme + "/annuler"))));
        mvc.perform(get("/admin/rendez-vous").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/admin/rendez-vous/" + passeConfirme + "/annuler"))))
                .andExpect(content().string(not(containsString("/admin/rendez-vous/" + passeEnAttente + "/confirmer"))));
    }

    @Test
    @DisplayName("annulation forcée d'un rendez-vous passé : message, statut inchangé")
    void annulationForceeRefusee() throws Exception {
        mvc.perform(post("/admin/rendez-vous/{ref}/annuler", passeConfirme)
                        .param("motif", "Panne du pont").with(csrf()).locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/rendez-vous/" + passeConfirme))
                .andExpect(flash().attribute("erreur", containsString("honoré ou absent")));
        assertThat(rdvs.findByReference(passeConfirme).orElseThrow().getStatut()).isEqualTo(StatutRdv.CONFIRME);
    }

    @Test
    @DisplayName("GET /admin/rendez-vous/{ref} inconnu : 404")
    void detailInconnu() throws Exception {
        mvc.perform(get("/admin/rendez-vous/{ref}", UUID.randomUUID()).locale(Locale.FRENCH))
                .andExpect(status().isNotFound());
    }
}
