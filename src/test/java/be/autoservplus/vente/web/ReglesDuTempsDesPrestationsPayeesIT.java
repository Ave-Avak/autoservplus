package be.autoservplus.vente.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.reservation.service.ReglesDeCreneau;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.support.CommandesDeTest;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.service.CommandeService;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Règles du temps d'une prestation payée (K25, V993) : le délai minimal se juge quand le
 * créneau est retenu, à la commande, et non au paiement. Le temps de réponse du mode manuel
 * ne s'applique pas, le rendez-vous d'une prestation payée étant confirmé d'office.
 *
 * <p>L'horloge se règle et avance : un paiement qui arrive quelques minutes après la commande
 * ne doit pas faire sortir du délai minimal un créneau choisi près de sa limite.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ReglesDuTempsDesPrestationsPayeesIT.Horloge.class)
@DisplayName("Règles du temps d'une prestation payée (intégration)")
class ReglesDuTempsDesPrestationsPayeesIT extends SocleIntegration {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");
    private static final String LUC = "luc.regles-du-temps@exemple.be";

    /** Horloge du contexte, réglée et avancée par chaque test. */
    static final class HorlogeReglable extends Clock {
        private volatile Instant instant = Instant.now();

        void regler(LocalDate jour, LocalTime heure) {
            instant = jour.atTime(heure).atZone(BRUXELLES).toInstant();
        }

        void avancer(Duration duree) {
            instant = instant.plus(duree);
        }

        void remettre() {
            instant = Instant.now();
        }

        @Override
        public ZoneId getZone() {
            return BRUXELLES;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @TestConfiguration
    static class Horloge {
        @Bean
        @Primary
        HorlogeReglable horlogeReglable() {
            return new HorlogeReglable();
        }
    }

    @Autowired private HorlogeReglable horloge;
    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private PanierService panierService;
    @Autowired private CommandeService commandeService;
    @Autowired private RdvService rdvs;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    private UUID vehicule;
    private boolean confirmationAutomatique;

    @BeforeEach
    void setUp() {
        confirmationAutomatique = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT confirmation_automatique FROM parametre_atelier", Boolean.class));
        transactions.executeWithoutResult(statut -> {
            Utilisateur luc = utilisateurs.findByEmail(LUC).orElseGet(() -> utilisateurs.save(
                    MembresDeTest.membre(LUC, "$2a$12$h", "Leroy", "Luc")));
            if (vehicules.findByMembre(LUC).isEmpty()) {
                vehicules.save(new Vehicule(luc, "2-RDT-001", "Opel", "Corsa", Motorisation.ESSENCE));
            }
        });
        vehicule = vehicules.findByMembre(LUC).get(0).getReference();
        viderLePanier();
        Prestation vidange = transactions.execute(statut -> {
            Categorie atelier = categories.findByCode("IT-RDT-ATE").orElseGet(() -> categories.save(
                    new Categorie("IT-RDT-ATE", "Entretien", TypeCategorie.SERVICE)));
            return prestations.save(new Prestation(atelier, "IT-RDT-" + UUID.randomUUID().toString().substring(0, 8),
                    "Vidange des règles du temps", new BigDecimal("49.00"), 30));
        });
        commeMembre(() -> panierService.ajouterService(LUC, vidange.getReference(), 1));
        Long ligne = jdbc.queryForObject("""
                SELECT max(l.id) FROM ligne_panier l JOIN panier p ON p.id = l.panier_id
                JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ? AND l.commande_id IS NULL""",
                Long.class, LUC);
        commeMembre(() -> panierService.choisirVehicule(LUC, ligne, vehicule));
    }

    @AfterEach
    void remettre() {
        horloge.remettre();
        jdbc.update("UPDATE parametre_atelier SET confirmation_automatique = ?", confirmationAutomatique);
        jdbc.update("UPDATE retenue_creneau SET liberee_le = now(), motif_liberation = 'EXPIREE' WHERE liberee_le IS NULL");
        viderLePanier();
    }

    private void viderLePanier() {
        jdbc.update("""
                DELETE FROM ligne_panier WHERE commande_id IS NULL AND panier_id IN (
                    SELECT p.id FROM panier p JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ?)""", LUC);
    }

    private <T> T commeMembre(Supplier<T> appel) {
        List<SimpleGrantedAuthority> roles = List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new User(LUC, "n/a", roles), "n/a", roles));
        try {
            return appel.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** Prochain mardi à venir : un jour ouvert, dont le lendemain l'est aussi. */
    private static LocalDate prochainMardi() {
        LocalDate jour = LocalDate.now(BRUXELLES).plusDays(1);
        while (jour.getDayOfWeek() != DayOfWeek.TUESDAY) {
            jour = jour.plusDays(1);
        }
        return jour;
    }

    @Test
    @DisplayName("créneau choisi près du délai minimal, payé 40 minutes plus tard : le rendez-vous prend le créneau")
    void delaiMinimalJugeALaCommande() throws Exception {
        LocalDate mardi = prochainMardi();
        horloge.regler(mardi, LocalTime.of(10, 1));
        // Le premier créneau proposé le lendemain, avec la demande d'exécution immédiate : le plus
        // proche de la limite du délai minimal.
        CreneauVue choisi = commeMembre(() -> commandeService.creneauxAuRecapitulatif(LUC, vehicule,
                mardi.plusDays(1), true)).get(0);
        Instant debut = Instant.parse(choisi.valeur());

        MvcResult conclusion = mvc.perform(post("/commande").with(user(LUC).roles("MEMBRE")).with(csrf())
                        .locale(Locale.FRENCH).param("cgv", "true").param("renonciationVi53", "true")
                        .param("creneau-" + vehicule, choisi.valeur()))
                .andExpect(status().is3xxRedirection()).andReturn();
        UUID commande = UUID.fromString(CommandesDeTest.reference(conclusion.getResponse().getRedirectedUrl(), jdbc));
        String tentative = jdbc.queryForObject("SELECT p.reference_mollie FROM paiement p JOIN commande c "
                + "ON c.id = p.commande_id WHERE c.reference = ?", String.class, commande);
        // Paiement commencé, non annulable : l'échéance ne coupe pas la commande pendant l'attente.
        prestataireFictif.programmerAnnulable(tentative, false);

        horloge.avancer(Duration.ofMinutes(40));
        long delaiMinimalHeures = jdbc.queryForObject("SELECT delai_minimal_heures FROM parametre_atelier", Long.class);
        assertThat(debut).as("le créneau est désormais en deçà du délai minimal")
                .isBefore(horloge.instant().plus(Duration.ofHours(delaiMinimalHeures)));

        prestataireFictif.programmerStatut(tentative, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement").with(csrf()).param("id", tentative)).andExpect(status().isOk());

        assertThat(jdbc.queryForList("""
                SELECT r.debut FROM rdv r JOIN rdv_service rs ON rs.rdv_id = r.id
                JOIN ligne_panier l ON l.id = rs.ligne_panier_id JOIN commande c ON c.id = l.commande_id
                WHERE c.reference = ? AND r.statut = 'CONFIRME'""", Timestamp.class, commande))
                .singleElement().satisfies(rdv -> assertThat(rdv.toInstant()).isEqualTo(debut));
    }

    @Test
    @DisplayName("mode manuel : le temps de réponse du garage ne retire aucun jour à une prestation payée")
    void sansTempsDeReponsePourUnePrestationPayee() {
        jdbc.update("UPDATE parametre_atelier SET confirmation_automatique = FALSE");
        LocalDate mardi = prochainMardi();
        // Mardi 11:00 : une demande pour mercredi devrait recevoir sa réponse avant mardi midi,
        // une heure plus tard, moins que la marge de deux heures.
        horloge.regler(mardi, LocalTime.of(11, 0));
        LocalDate mercredi = mardi.plusDays(1);

        assertThat(rdvs.creneauxPourDuree(mercredi, 30, null, ReglesDeCreneau.MEMBRE))
                .as("une demande sans paiement attend la réponse du garage").isEmpty();
        assertThat(rdvs.premierJourReservable(ReglesDeCreneau.PRESTATION_PAYEE)).isEqualTo(mercredi);
        assertThat(commeMembre(() -> commandeService.joursAuRecapitulatif(LUC, vehicule, true)))
                .as("jours du récapitulatif").contains(mercredi);
        assertThat(commeMembre(() -> commandeService.creneauxAuRecapitulatif(LUC, vehicule, mercredi, true)))
                .as("heures du récapitulatif").isNotEmpty();
    }
}
