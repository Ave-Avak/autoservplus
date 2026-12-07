package be.autoservplus.reservation.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.PosteAtelierRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Retrait d'un véhicule par le membre (AUD-28) : refusé tant qu'un rendez-vous à venir ou un
 * dossier ouvert le désigne, la raison remplaçant le bouton. Et un véhicule retiré reste
 * lisible au garage avec ses rendez-vous et ses dossiers, l'entité ne portant plus de
 * restriction de suppression logique.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Retrait d'un véhicule : refus motivé, historique toujours lisible au garage (intégration)")
class RetraitDuVehiculeIT extends SocleIntegration {

    private static final String MEMBRE = "retrait-vehicule@exemple.be";
    private static final String ADMIN = "retrait-admin@exemple.be";

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private PosteAtelierRepository postes;
    @Autowired private RdvRepository rdvs;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Clock horloge;

    private Utilisateur membre;
    private Vehicule golf;
    private Rdv rdv;

    @BeforeEach
    void semer() {
        String suffixe = UUID.randomUUID().toString().substring(0, 8);
        membre = utilisateurs.save(MembresDeTest.membre(MEMBRE, "$2a$12$h", "Peeters", "An"));
        golf = vehicules.save(new Vehicule(membre, "1-RET-123", "Volkswagen", "Golf", Motorisation.DIESEL));
        Categorie entretien = categories.save(new Categorie("IT-RET-" + suffixe, "Entretien du test", TypeCategorie.SERVICE));
        Prestation vidange = prestations.save(new Prestation(entretien, "IT-RET-VID-" + suffixe, "Vidange du test",
                new BigDecimal("49.00"), 60));
        PosteAtelier poste = postes.save(new PosteAtelier("Pont " + suffixe));
        Instant debut = horloge.instant().plus(Duration.ofDays(3)).truncatedTo(ChronoUnit.HOURS);
        Rdv nouveau = new Rdv("RDV-RET-" + suffixe.substring(0, 4), membre, golf, poste, debut,
                Duration.ofMinutes(60), List.of(vidange), null);
        nouveau.confirmer(horloge.instant());
        rdv = rdvs.saveAndFlush(nouveau);
    }

    private String listeDuMembre() throws Exception {
        return mvc.perform(get("/mes-vehicules").with(user(MEMBRE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    @DisplayName("rendez-vous à venir : la raison remplace le bouton, et le retrait envoyé quand même est refusé")
    void retraitRefuseAvecUnRendezVousAVenir() throws Exception {
        assertThat(listeDuMembre()).contains("Ce véhicule a un rendez-vous à venir")
                .doesNotContain("/mes-vehicules/" + golf.getReference() + "/supprimer");

        mvc.perform(post("/mes-vehicules/{ref}/supprimer", golf.getReference())
                        .with(user(MEMBRE).roles("MEMBRE")).with(csrf()).locale(Locale.FRENCH))
                .andExpect(redirectedUrl("/mes-vehicules"))
                .andExpect(flash().attribute("erreur", containsString("rendez-vous à venir")));
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NULL FROM vehicule WHERE id = ?", Boolean.class,
                golf.getId())).isTrue();
    }

    @Test
    @DisplayName("dossier ouvert au garage : retrait refusé, raison dite")
    void retraitRefuseAvecUnDossierOuvert() throws Exception {
        jdbc.update("UPDATE rdv SET statut = 'ANNULE', origine_annulation = 'MEMBRE' WHERE id = ?", rdv.getId());
        jdbc.update("INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva) VALUES (?, ?, 'EN_COURS', 0)",
                "INT-RET-" + golf.getId(), golf.getId());

        assertThat(listeDuMembre()).contains("Ce véhicule a des travaux en cours au garage");
        mvc.perform(post("/mes-vehicules/{ref}/supprimer", golf.getReference())
                        .with(user(MEMBRE).roles("MEMBRE")).with(csrf()).locale(Locale.FRENCH))
                .andExpect(flash().attribute("erreur", containsString("travaux en cours")));
    }

    @Test
    @DisplayName("sans rendez-vous ni dossier ouvert : le retrait passe, le véhicule quitte la liste du membre")
    void retraitAccepte() throws Exception {
        jdbc.update("UPDATE rdv SET statut = 'ANNULE', origine_annulation = 'MEMBRE' WHERE id = ?", rdv.getId());

        mvc.perform(post("/mes-vehicules/{ref}/supprimer", golf.getReference())
                        .with(user(MEMBRE).roles("MEMBRE")).with(csrf()).locale(Locale.FRENCH))
                .andExpect(flash().attributeExists("message"));
        assertThat(listeDuMembre()).doesNotContain("1-RET-123");
    }

    @Test
    @DisplayName("véhicule retiré : son rendez-vous et son dossier restent lisibles au garage, sans 404")
    void historiqueLisibleAuGarage() throws Exception {
        jdbc.update("INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva) VALUES (?, ?, 'EN_COURS', 0)",
                "INT-RET-" + golf.getId(), golf.getId());
        // Retrait forcé en base, comme avant le refus : le garage ne doit rien perdre.
        jdbc.update("UPDATE vehicule SET deleted_at = now(), deleted_by = ? WHERE id = ?", MEMBRE, golf.getId());

        mvc.perform(get("/admin/rendez-vous/{ref}", rdv.getReference())
                        .with(user(ADMIN).roles("ADMINISTRATEUR")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("1-RET-123")));
        String dossiers = mvc.perform(get("/admin/interventions").with(user(ADMIN).roles("ADMINISTRATEUR"))
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(dossiers).contains("INT-RET-" + golf.getId());
        // Le membre, lui, ne le voit plus dans son parc.
        assertThat(listeDuMembre()).doesNotContain("1-RET-123");
    }
}
