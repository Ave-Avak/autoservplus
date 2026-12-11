package be.autoservplus.reservation.service;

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
import be.autoservplus.reservation.service.dto.CreneauDisponible;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import jakarta.persistence.EntityManager;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prouve que la chaine complete de disponibilité fonctionne après application
 * des migrations : plages d'ouverture (V10), postes seedes (V17), catalogue (V16)
 * et parametres atelier (V13) s'enchainent pour proposer des créneaux réels sur
 * un jour ouvre.
 *
 * <p>C'est le garde-fou qui aurait detecte l'absence de seed poste : le check
 * de présence dans SchemaIT localise le trou (poste manquant), ce test-ci prouve
 * que la réservation est effectivement possible bout en bout.</p>
 *
 * <p>Horloge figée sur un vendredi connu. Le lundi suivant est visé pour la
 * requête (jour ouvre, +3 jours = au-delà du délai minimal de 24 h, largement
 * dans l'horizon de 60 j). Le choix est indépendant du jour d'exécution du
 * test : cf. le même pattern que RdvServiceIT.</p>
 */
@SpringBootTest
@Import(DisponibiliteIT.HorlogeFixe.class)
@DisplayName("Disponibilite (integration)")
class DisponibiliteIT extends SocleIntegration {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");
    // Vendredi 11 septembre 2026 a 09:00 Bruxelles. Le lundi suivant (14 sept)
    // est un jour ouvre, +3 j, dans la fenêtre [+24h, +60j] par tous les
    // parametres par défaut de l'atelier.
    private static final Instant INSTANT_FIGE =
            LocalDate.of(2026, 9, 11).atTime(9, 0).atZone(BRUXELLES).toInstant();
    private static final LocalDate LUNDI_OUVRE = LocalDate.of(2026, 9, 14);

    @TestConfiguration
    static class HorlogeFixe {
        @Bean
        @Primary
        Clock horlogeFigee() {
            return Clock.fixed(INSTANT_FIGE, BRUXELLES);
        }
    }

    @Autowired private DisponibiliteService disponibilites;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private PosteAtelierRepository postes;
    @Autowired private RdvRepository rdvs;
    @Autowired private EntityManager entites;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("des creneaux sont proposes un jour ouvre apres application du seed")
    void desCreneauxSontProposesUnJourOuvre() {
        List<CreneauDisponible> creneaux = disponibilites.creneauxDuJour(LUNDI_OUVRE, 30);

        assertThat(creneaux)
                .as("Sans creneaux, la reservation est impossible : soit le seed poste manque, "
                        + "soit une plage d ouverture est absente, soit la fenetre temporelle est mal calculee")
                .isNotEmpty();
    }

    @Test
    @Transactional
    @DisplayName("un poste et son mandataire sont égaux dans les deux sens, avec le même hashCode")
    void posteEgalASonMandataire() {
        PosteAtelier pont = postes.saveAndFlush(new PosteAtelier("Pont du test de l'égalité"));
        PosteAtelier voisin = postes.saveAndFlush(new PosteAtelier("Pont voisin du test de l'égalité"));
        entites.clear();

        PosteAtelier mandataire = entites.getReference(PosteAtelier.class, pont.getId());
        assertThat(Hibernate.isInitialized(mandataire)).as("poste encore en mandataire").isFalse();

        assertThat(pont.equals(mandataire)).as("le poste égal à son mandataire").isTrue();
        assertThat(mandataire.equals(pont)).as("le mandataire égal à son poste").isTrue();
        assertThat(mandataire.equals(mandataire)).as("le mandataire égal à lui-même").isTrue();
        assertThat(mandataire.hashCode()).isEqualTo(pont.hashCode());
        assertThat(voisin.equals(mandataire)).as("un autre poste").isFalse();
    }

    @Test
    @Transactional
    @DisplayName("rendez-vous déjà chargé sans son poste : il occupe toujours le créneau, qui n'est pas proposé")
    void rendezVousDejaChargeOccupeSonPoste() {
        Utilisateur marie = utilisateurs.save(MembresDeTest.membre(
                "marie.creneau@exemple.be", "$2a$12$h", "Dupont", "Marie"));
        Vehicule golf = vehicules.save(new Vehicule(marie, "1-DIS-001", "VW", "Golf", Motorisation.DIESEL));
        Categorie entretien = categories.save(new Categorie("IT-DIS", "Entretien", TypeCategorie.SERVICE));
        Prestation vidange = prestations.save(new Prestation(entretien, "IT-DIS-VID", "Vidange",
                new BigDecimal("49.00"), 30));
        PosteAtelier pont = postes.save(new PosteAtelier("Pont du test des créneaux"));
        Instant debut = LUNDI_OUVRE.atTime(10, 0).atZone(BRUXELLES).toInstant();
        Instant fin = debut.plus(Duration.ofMinutes(30));
        Long rdv = rdvs.saveAndFlush(new Rdv("RDV-IT-DIS-0001", marie, golf, pont, debut,
                Duration.ofMinutes(30), List.of(vidange), null)).getId();
        // Ce poste est le seul ouvert : avec son rendez-vous, le créneau est complet.
        jdbc.update("UPDATE poste_atelier SET actif = false WHERE id <> ?", pont.getId());
        entites.clear();

        // Lu sans son poste, comme par un traitement qui ne s'en sert pas : le rendez-vous reste
        // dans le contexte de persistance avec un mandataire à la place du poste, et la requête
        // des occupants rend ce même objet.
        Rdv dejaCharge = entites.find(Rdv.class, rdv);
        assertThat(Hibernate.isInitialized(dejaCharge.getPoste())).as("poste encore en mandataire").isFalse();

        assertThat(disponibilites.premierPosteLibre(debut, fin))
                .as("créneau dont le seul poste est pris").isEmpty();
    }
}
