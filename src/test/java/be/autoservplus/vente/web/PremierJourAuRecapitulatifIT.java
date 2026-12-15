package be.autoservplus.vente.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.JoursFeries;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.service.CommandeService;
import be.autoservplus.vente.service.FenetreExecution;
import be.autoservplus.vente.service.PanierService;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Premier jour annoncé au récapitulatif : celui de la liste des jours, un jour qui a encore
 * une heure libre, jamais le lendemain brut du délai quand il tombe un dimanche ou un jour
 * férié. Le récapitulatif annonçait « dimanche 6 décembre » à une commande du samedi.
 *
 * <p>L'horloge se règle : le test cherche le jour de commande dont la borne brute tombe un
 * dimanche ou un jour férié, quels que soient le délai minimal et le mode de confirmation de
 * l'atelier.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PremierJourAuRecapitulatifIT.Horloge.class)
@DisplayName("Premier jour annoncé au récapitulatif (intégration)")
class PremierJourAuRecapitulatifIT extends SocleIntegration {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");
    private static final String PAUL = "paul.premier-jour@exemple.be";
    private static final DateTimeFormatter JOUR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);

    /** Horloge du contexte, réglée par chaque test sur le jour de commande cherché. */
    static final class HorlogeReglable extends Clock {
        private volatile Instant instant = Instant.now();

        void regler(LocalDate jour) {
            instant = jour.atTime(LocalTime.of(10, 0)).atZone(BRUXELLES).toInstant();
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
    @Autowired private FenetreExecution fenetres;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    private UUID vehicule;

    @BeforeEach
    void setUp() {
        transactions.executeWithoutResult(statut -> {
            Utilisateur paul = utilisateurs.findByEmail(PAUL).orElseGet(() -> utilisateurs.save(
                    MembresDeTest.membre(PAUL, "$2a$12$h", "Lambert", "Paul")));
            if (vehicules.findByMembre(PAUL).isEmpty()) {
                vehicules.save(new Vehicule(paul, "2-PJR-001", "Peugeot", "308", Motorisation.ESSENCE));
            }
        });
        vehicule = vehicules.findByMembre(PAUL).get(0).getReference();
        viderLePanier();
        Prestation vidange = transactions.execute(statut -> {
            Categorie atelier = categories.findByCode("IT-PJR-ATE").orElseGet(() -> categories.save(
                    new Categorie("IT-PJR-ATE", "Entretien", TypeCategorie.SERVICE)));
            return prestations.save(new Prestation(atelier, "IT-PJR-" + UUID.randomUUID().toString().substring(0, 8),
                    "Vidange du premier jour", new BigDecimal("49.00"), 30));
        });
        commeMembre(() -> panierService.ajouterService(PAUL, vidange.getReference(), 1));
        Long ligne = jdbc.queryForObject("""
                SELECT max(l.id) FROM ligne_panier l JOIN panier p ON p.id = l.panier_id
                JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ? AND l.commande_id IS NULL""",
                Long.class, PAUL);
        commeMembre(() -> panierService.choisirVehicule(PAUL, ligne, vehicule));
    }

    @AfterEach
    void remettreLHorloge() {
        horloge.remettre();
        viderLePanier();
    }

    private void viderLePanier() {
        jdbc.update("""
                DELETE FROM ligne_panier WHERE commande_id IS NULL AND panier_id IN (
                    SELECT p.id FROM panier p JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ?)""", PAUL);
    }

    private <T> T commeMembre(Supplier<T> appel) {
        List<SimpleGrantedAuthority> roles = List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new User(PAUL, "n/a", roles), "n/a", roles));
        try {
            return appel.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * Règle l'horloge sur le premier jour de commande à venir dont la borne brute de la
     * fenêtre vérifie {@code tombe}, et rend cette borne. Jamais dans le passé : les CGV en
     * vigueur sont celles d'aujourd'hui, et une commande d'hier n'en aurait pas. Cent vingt
     * jours couvrent l'écart le plus long entre deux jours fériés.
     */
    private LocalDate commanderQuandLaBorneTombe(boolean renonciationVi53, Predicate<LocalDate> tombe) {
        LocalDate demain = LocalDate.now(BRUXELLES).plusDays(1);
        for (LocalDate jour = demain; jour.isBefore(demain.plusDays(120)); jour = jour.plusDays(1)) {
            horloge.regler(jour);
            LocalDate borne = fenetres.siConclueAujourdhui(renonciationVi53).aPartirDu();
            if (tombe.test(borne)) {
                return borne;
            }
        }
        throw new AssertionError("Aucun jour de commande ne place la borne brute sur le jour cherché.");
    }

    private String recapitulatif() throws Exception {
        return mvc.perform(get("/commande").with(user(PAUL).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    @DisplayName("case VI.53 : la borne brute tombe un dimanche, la phrase annonce le premier jour de la liste")
    void dimancheAvecLaDemande() throws Exception {
        LocalDate dimanche = commanderQuandLaBorneTombe(true,
                jour -> jour.getDayOfWeek() == DayOfWeek.SUNDAY);
        List<LocalDate> jours = commeMembre(() -> commandeService.joursAuRecapitulatif(PAUL, vehicule, true));

        assertThat(jours).isNotEmpty().doesNotContain(dimanche);
        assertThat(jours.get(0)).isAfter(dimanche);
        assertThat(recapitulatif())
                .contains("le premier rendez-vous possible est le " + jours.get(0).format(JOUR))
                .doesNotContain(dimanche.format(JOUR));

        // K32 : quand le client coche la case, la phrase « à partir du » suit la liste des jours.
        assertThat(mvc.perform(get("/commande/jours").param("vehicule", vehicule.toString())
                                .param("renonciationVi53", "true").with(user(PAUL).roles("MEMBRE")).locale(Locale.FRENCH))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .contains("id=\"recap-a-partir-du\" hx-swap-oob=\"true\">" + jours.get(0).format(JOUR) + "</span>");
    }

    @Test
    @DisplayName("sans la case : la borne brute tombe un jour férié, « à partir du » annonce le premier jour de la liste")
    void jourFerieSansLaDemande() throws Exception {
        LocalDate ferie = commanderQuandLaBorneTombe(false, JoursFeries::estFerie);
        List<LocalDate> jours = commeMembre(() -> commandeService.joursAuRecapitulatif(PAUL, vehicule, false));

        assertThat(jours).isNotEmpty().doesNotContain(ferie);
        assertThat(jours.get(0)).isAfter(ferie);
        assertThat(recapitulatif())
                .contains("à partir du <span id=\"recap-a-partir-du\">" + jours.get(0).format(JOUR))
                .doesNotContain(ferie.format(JOUR));
    }
}
