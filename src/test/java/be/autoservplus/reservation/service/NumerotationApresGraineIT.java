package be.autoservplus.reservation.service;

import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.messagerie.service.MessagerieService;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Une base de démonstration porte des rendez-vous numérotés par la graine. La première
 * réservation faite par l'application doit recevoir un numéro libre, du premier coup.
 *
 * <p>Les graines de {@code db/demo} sont jouées au démarrage du contexte, avec les réglages
 * de Flyway du profil {@code demo}, sur la base vierge propre à cette classe : dans l'ordre
 * des numéros, comme à une bascule de la démonstration. Les jouer après coup, hors ordre, sur
 * une base déjà migrée ferait passer V994 après V1000, qui supprime une colonne qu'elle écrit.
 * Aucune procédure ne le fait : une démonstration part toujours d'une base vierge
 * ({@code docs/deploiement.md}).</p>
 */
@SpringBootTest(properties = {
        "spring.flyway.locations=classpath:db/migration,classpath:db/demo",
        "spring.flyway.out-of-order=true"})
@DisplayName("Numérotation des rendez-vous après la graine de démonstration (intégration)")
class NumerotationApresGraineIT extends SocleIntegration {

    private static final String MARIE = "marie.dupont@demo.test";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private RdvService reservations;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private PrestationRepository prestations;
    @Autowired private MessagerieService messagerie;

    @Test
    @DisplayName("base migrée avec les graines : une réservation passe du premier coup")
    void reservationApresGraine() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv", Long.class))
                .as("la graine porte des rendez-vous").isPositive();

        Vehicule vehicule = vehicules.findByMembre(MARIE).get(0);
        Prestation prestation = prestations.findByActifTrueOrderByLibelleAsc().get(0);
        List<UUID> choix = List.of(prestation.getReference());
        Instant debut = premierCreneauLibre(choix);

        Rdv rdv = reservations.reserver(MARIE, vehicule.getReference(), choix, debut, null);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv WHERE numero = ?", Long.class, rdv.getNumero()))
                .isEqualTo(1L);
    }

    @Test
    @WithMockUser(username = MARIE)
    @DisplayName("base migrée avec les graines : le fil de la graine est numéroté, le suivant sans collision")
    void filApresGraine() {
        List<String> numerosDeLaGraine = jdbc.queryForList(
                "SELECT numero FROM conversation WHERE created_by = 'demo'", String.class);
        assertThat(numerosDeLaGraine).isNotEmpty().allMatch(numero -> numero.matches("FIL-\\d{4}-\\d{4}"));

        UUID fil = messagerie.ouvrir(MARIE, "Après la graine", "Bonjour, une question.", null);

        String numero = jdbc.queryForObject("SELECT numero FROM conversation WHERE reference = ?",
                String.class, fil);
        assertThat(numero).isNotIn(numerosDeLaGraine);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation WHERE numero = ?", Long.class, numero))
                .isEqualTo(1L);
    }

    @Test
    @DisplayName("base migrée avec les graines : les lignes de pièce de la graine sont en PIECE, les autres au forfait")
    void unitesDesLignesDeLaGraine() {

        // V900 et V915 insèrent leurs lignes sans unité, que V897 pose. Les lignes se
        // comptent par leur intervention et non par un total écrit ici : chaque graine
        // qui ajoute des interventions changerait ce total sans rien changer à la règle.
        String lignesDeLaGraine = "SELECT count(*) FROM ligne_intervention l "
                + "JOIN intervention i ON i.id = l.intervention_id WHERE i.created_by = 'demo'";
        String lignesDePiece = lignesDeLaGraine + " AND l.piece_id IS NOT NULL";
        String lignesDePrestation = lignesDeLaGraine + " AND l.piece_id IS NULL";

        assertThat(jdbc.queryForObject(lignesDePiece, Long.class))
                .as("la graine porte des lignes de pièce").isPositive();
        assertThat(jdbc.queryForObject(lignesDePrestation, Long.class))
                .as("la graine porte des lignes de prestation").isPositive();
        assertThat(jdbc.queryForObject(lignesDePiece + " AND l.unite IS DISTINCT FROM 'PIECE'", Long.class))
                .as("ligne de pièce hors de l'unité PIECE").isZero();
        assertThat(jdbc.queryForObject(lignesDePrestation + " AND l.unite IS DISTINCT FROM 'FORFAIT'", Long.class))
                .as("ligne de prestation hors du forfait").isZero();
    }

    @Test
    @DisplayName("base migrée avec les graines : la main-d'œuvre de démonstration est à l'heure, 65,00 HTVA, une heure")
    void prestationHoraireDeDemonstration() {

        var prestation = jdbc.queryForMap("SELECT unite, prix_htva, duree_minutes, actif FROM service "
                + "WHERE code = 'MAIN_OEUVRE_HEURE'");
        assertThat(prestation.get("unite")).isEqualTo("HEURE");
        assertThat((BigDecimal) prestation.get("prix_htva")).isEqualByComparingTo("65.00");
        assertThat(prestation.get("duree_minutes")).isEqualTo(60);
        assertThat(prestation.get("actif")).isEqualTo(true);
    }

    private Instant premierCreneauLibre(List<UUID> choix) {
        LocalDate jour = reservations.premierJourReservable().plusDays(1);
        LocalDate dernier = reservations.dernierJourReservable();
        for (; !jour.isAfter(dernier); jour = jour.plusDays(1)) {
            Optional<CreneauVue> creneau = reservations.creneauxPour(jour, choix).stream().findFirst();
            if (creneau.isPresent()) {
                return Instant.parse(creneau.get().valeur());
            }
        }
        throw new IllegalStateException("Aucun créneau libre sur l'horizon de réservation.");
    }
}
