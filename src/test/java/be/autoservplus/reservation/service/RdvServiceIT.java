package be.autoservplus.reservation.service;

import be.autoservplus.support.MembresDeTest;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.*;
import be.autoservplus.reservation.repository.*;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Réservation de rendez-vous sur un PostgreSQL réel.
 *
 * <p>Le but est de prouver ce que les tests unitaires ne peuvent pas : que la contrainte
 * d'exclusion rejette effectivement deux rendez-vous chevauchants sur un même poste, et
 * que le service traduit ce rejet en règle métier. Chaque test s'exécute dans une
 * transaction annulée à la fin, la base revient vierge entre deux méthodes.</p>
 *
 * <p>Horloge figée sur un dimanche connu + plage_ouverture vidée en début de test :
 * le seed V10 couvre lun-sam, et depuis la contrainte d'exclusion V14 une plage de
 * test chevauchant le seed serait rejetée. Figer l'instant rend aussi la fenêtre de
 * réservation déterministe, indépendamment du jour d'exécution.</p>
 */
@SpringBootTest
@Transactional
@Import(RdvServiceIT.HorlogeFixe.class)
@DisplayName("RdvService (integration)")
class RdvServiceIT extends SocleIntegration {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");

    // Samedi 12 septembre 2026 à 09:00 Bruxelles. Le premier jour réservable devient
    // donc dimanche 13 septembre à 09:00 (now + 24h de délai minimal). Le RDV de test
    // vise dimanche 10:00, soit now + 25h : dans la fenêtre, avec une marge honnête.
    private static final Instant INSTANT_FIGE =
            LocalDate.of(2026, 9, 12).atTime(9, 0).atZone(BRUXELLES).toInstant();
    private static final LocalDate DIMANCHE_RESERVATION = LocalDate.of(2026, 9, 13);

    /**
     * Ajoute un second bean {@code Clock} marqué {@code @Primary} : l'injection par
     * type dans {@code RdvService} le préfère au bean {@code horloge} de
     * {@code HorlogeConfig}, sans avoir à activer l'override de définition de bean.
     * Le nom diffère pour éviter le conflit d'enregistrement.
     */
    @TestConfiguration
    static class HorlogeFixe {
        @Bean
        @Primary
        Clock horlogeFigee() {
            return Clock.fixed(INSTANT_FIGE, BRUXELLES);
        }
    }

    @Autowired private RdvService service;
    @Autowired private RdvRepository rdvs;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private PosteAtelierRepository postes;
    @Autowired private PlageOuvertureRepository plages;
    @Autowired private ParametreAtelierRepository parametres;
    @Autowired private Clock horloge;
    @Autowired private JdbcTemplate jdbc;

    private Utilisateur marie;
    private Utilisateur paul;
    private Vehicule golf;
    private Vehicule clio;
    private Prestation vidange;
    private PosteAtelier pont1;
    private Instant dimanche10h;

    @BeforeEach
    void setUp() {
        // Vide les seeds V10 (plages) et V17 (postes) dans la transaction du test.
        // Rollback les restaure pour le test suivant. Nécessaire pour maîtriser
        // l'unique poste de l'atelier : les scénarios « un seul poste pris »
        // supposent qu'il n'y en a effectivement qu'un.
        plages.deleteAllInBatch();
        postes.deleteAllInBatch();

        marie = utilisateurs.save(MembresDeTest.membre("marie@exemple.be", "$2a$12$h", "Dupont", "Marie"));
        paul = utilisateurs.save(MembresDeTest.membre("paul@exemple.be", "$2a$12$h", "Martin", "Paul"));
        golf = vehicules.save(new Vehicule(marie, "1-ABC-123", "VW", "Golf", Motorisation.DIESEL));
        clio = vehicules.save(new Vehicule(paul, "1-XYZ-789", "Renault", "Clio", Motorisation.ESSENCE));

        Categorie entretien = categories.save(new Categorie("IT-ENT", "Entretien", TypeCategorie.SERVICE));
        vidange = prestations.save(new Prestation(entretien, "IT-VID", "Vidange", new BigDecimal("49.00"), 60));

        pont1 = postes.save(new PosteAtelier("Pont de test"));

        dimanche10h = DIMANCHE_RESERVATION.atTime(10, 0).atZone(BRUXELLES).toInstant();
        plages.save(new PlageOuverture(DIMANCHE_RESERVATION.getDayOfWeek(),
                LocalTime.of(8, 0), LocalTime.of(18, 0)));
        // Mode manuel, que ces tests supposent : la demande reste EN_ATTENTE et compte
        // dans le plafond. Le samedi ouvert donne au garage le temps de répondre avant
        // dimanche (échéance samedi 12:00).
        plages.save(new PlageOuverture(DIMANCHE_RESERVATION.minusDays(1).getDayOfWeek(),
                LocalTime.of(8, 0), LocalTime.of(18, 0)));
        ParametreAtelier p = parametres.courants();
        p.modifier(p.getFuseauHoraire(), p.getPasMinutes(), p.getTamponMinutes(), p.getDelaiMinimalHeures(),
                p.getHorizonJours(), p.getDelaiAnnulationHeures(), false, p.getMaxRdvEnAttenteParMembre());
        parametres.saveAndFlush(p);
    }

    @Test
    @DisplayName("l horloge figee est bien celle injectee dans le service")
    void horlogeFigeeEstInjectee() {
        // Garde-fou : si un futur @Qualifier ou une résolution par nom court-circuitait
        // @Primary, ces assertions tomberaient immédiatement au lieu de laisser passer
        // les autres tests par coïncidence de calendrier.
        assertThat(horloge.instant()).isEqualTo(INSTANT_FIGE);
        assertThat(service.premierJourReservable()).isEqualTo(DIMANCHE_RESERVATION);
        assertThat(service.dernierJourReservable()).isEqualTo(LocalDate.of(2026, 11, 11));
    }

    @Test
    @DisplayName("adresse incomplète : la réservation en ligne est refusée, aucun rendez-vous n'est créé")
    void adresseRequise() {
        String email = "lea.sans-adresse@exemple.be";
        Utilisateur lea = utilisateurs.save(MembresDeTest.sansAdresse(email, "$2a$12$h", "Leroy", "Léa"));
        Vehicule polo = vehicules.save(new Vehicule(lea, "1-SAD-123", "VW", "Polo", Motorisation.ESSENCE));
        long avant = rdvs.count();
        // Le formulaire le sait avant l'envoi, pour prévenir le membre dès l'affichage.
        assertThat(service.adresseACompleter(email)).isTrue();
        assertThat(service.adresseACompleter("marie@exemple.be")).isFalse();

        assertThatThrownBy(() -> service.reserver(email, polo.getReference(),
                List.of(vidange.getReference()), dimanche10h, null))
                .isInstanceOf(AdresseRequisePourReserverException.class);

        assertThat(rdvs.count()).isEqualTo(avant);
    }

    @Test
    @DisplayName("reserve un creneau libre et attribue le premier poste")
    void reserveUnCreneauLibre() {
        Rdv rdv = service.reserver("marie@exemple.be", golf.getReference(),
                List.of(vidange.getReference()), dimanche10h, "Bruit au freinage");

        assertThat(rdv.getId()).isNotNull();
        assertThat(rdv.getNumero()).matches("RDV-\\d{4}-\\d{4}");
        assertThat(rdv.getStatut()).isEqualTo(StatutRdv.EN_ATTENTE);
        assertThat(rdv.getPoste()).isEqualTo(pont1);
        assertThat(rdv.getFin()).isEqualTo(dimanche10h.plus(Duration.ofHours(1)));
        assertThat(rdv.getLignes()).hasSize(1);
        assertThat(rdv.getLignes().get(0).getPrixUnitaireHtva()).isEqualByComparingTo("49.00");
    }

    @Test
    @DisplayName("refuse la seconde demande sur le meme creneau quand le seul poste est pris")
    void refuseLaSecondeDemande() {
        service.reserver("marie@exemple.be", golf.getReference(), List.of(vidange.getReference()), dimanche10h, null);

        assertThatThrownBy(() -> service.reserver("paul@exemple.be", clio.getReference(),
                List.of(vidange.getReference()), dimanche10h, null))
                .isInstanceOf(CreneauIndisponibleException.class)
                .hasMessageContaining("vient d'être pris")
                // Le membre reçoit le message nu : le code RM-08 vit en Javadoc, pas ici.
                .hasMessageNotContaining("[RM-");
    }

    @Test
    @DisplayName("refuse aussi un chevauchement partiel, tampon compris")
    void refuseLeChevauchementPartiel() {
        service.reserver("marie@exemple.be", golf.getReference(), List.of(vidange.getReference()), dimanche10h, null);

        // 11:00 : le précédent finit à 11:00, mais le tampon de 10 min l'interdit encore.
        assertThatThrownBy(() -> service.reserver("paul@exemple.be", clio.getReference(),
                List.of(vidange.getReference()), dimanche10h.plus(Duration.ofHours(1)), null))
                .isInstanceOf(CreneauIndisponibleException.class);

        // 11:30 : libre.
        Rdv suivant = service.reserver("paul@exemple.be", clio.getReference(),
                List.of(vidange.getReference()), dimanche10h.plus(Duration.ofMinutes(90)), null);
        assertThat(suivant.getPoste()).isEqualTo(pont1);
    }

    @Test
    @DisplayName("avec deux postes, deux demandes simultanees obtiennent chacune un poste")
    void deuxPostesDeuxDemandes() {
        PosteAtelier pont2 = postes.save(new PosteAtelier("Pont de test 2"));

        Rdv premier = service.reserver("marie@exemple.be", golf.getReference(), List.of(vidange.getReference()), dimanche10h, null);
        Rdv second = service.reserver("paul@exemple.be", clio.getReference(), List.of(vidange.getReference()), dimanche10h, null);

        assertThat(premier.getPoste()).isEqualTo(pont1);
        assertThat(second.getPoste()).isEqualTo(pont2);
    }

    @Test
    @DisplayName("la contrainte d exclusion PostgreSQL rejette un chevauchement meme sans passer par le service")
    void laBaseRejetteLeChevauchement() {
        Duration pas = Duration.ofMinutes(30);
        rdvs.saveAndFlush(new Rdv("RDV-IT-0001", marie, golf, pont1, dimanche10h, pas, List.of(vidange), null));

        Rdv chevauchant = new Rdv("RDV-IT-0002", paul, clio, pont1,
                dimanche10h.plus(Duration.ofMinutes(30)), pas, List.of(vidange), null);

        assertThatThrownBy(() -> rdvs.saveAndFlush(chevauchant))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ex_rdv_poste_intervalle");
    }

    @Test
    @DisplayName("un numéro en double remonte comme erreur, sans être présenté comme un créneau pris")
    void numeroEnDoubleNEstPasUneCollision() {
        Rdv premier = service.reserver("marie@exemple.be", golf.getReference(),
                List.of(vidange.getReference()), dimanche10h, null);
        int exercice = Integer.parseInt(premier.getNumero().substring(4, 8));
        int suffixe = Integer.parseInt(premier.getNumero().substring(9));
        // Le prochain numéro tiré sera celui du premier rendez-vous : uq_rdv_numero, et non
        // la contrainte d'exclusion, rejette le second, posé sur un créneau libre.
        // Le compteur ne descend pas sous 1 (ck_compteur_rdv_numero) : sans ligne, il repart à 1.
        if (suffixe > 1) {
            jdbc.update("UPDATE compteur_rdv SET dernier_numero = ? WHERE exercice = ?", suffixe - 1, exercice);
        } else {
            jdbc.update("DELETE FROM compteur_rdv WHERE exercice = ?", exercice);
        }

        assertThatThrownBy(() -> service.reserver("paul@exemple.be", clio.getReference(),
                List.of(vidange.getReference()), dimanche10h.plus(Duration.ofMinutes(90)), null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .isNotInstanceOf(CreneauIndisponibleException.class)
                .hasMessageContaining("uq_rdv_numero");
    }

    @Test
    @DisplayName("un rendez-vous annule libere le poste pour la contrainte")
    void unRendezVousAnnuleLibereLePoste() {
        Duration pas = Duration.ofMinutes(30);
        Rdv premier = new Rdv("RDV-IT-0001", marie, golf, pont1, dimanche10h, pas, List.of(vidange), null);
        premier.annulerParLeMembre(dimanche10h.minus(Duration.ofDays(3)), Duration.ofHours(24));
        rdvs.saveAndFlush(premier);

        Rdv second = rdvs.saveAndFlush(
                new Rdv("RDV-IT-0002", paul, clio, pont1, dimanche10h, pas, List.of(vidange), null));

        assertThat(second.getId()).isNotNull();
    }

    @Test
    @DisplayName("refuse un creneau hors des plages d ouverture")
    void refuseHorsPlage() {
        // 20:00 le dimanche : dans la fenêtre temporelle [+24h, +60j] mais après la
        // fermeture 18:00. Le rejet est bien dû à "hors plage", pas au délai minimal.
        Instant apresFermeture = DIMANCHE_RESERVATION.atTime(20, 0).atZone(BRUXELLES).toInstant();

        assertThatThrownBy(() -> service.reserver("marie@exemple.be", golf.getReference(),
                List.of(vidange.getReference()), apresFermeture, null))
                .isInstanceOf(CreneauIndisponibleException.class)
                .hasMessageContaining("pas ouvert à la réservation");
    }

    @Test
    @DisplayName("refuse le vehicule d un autre membre")
    void refuseLeVehiculeDAutrui() {
        assertThatThrownBy(() -> service.reserver("paul@exemple.be", golf.getReference(),
                List.of(vidange.getReference()), dimanche10h, null))
                .isInstanceOf(RessourceIntrouvableException.class);
    }

    @Test
    @DisplayName("présélection : seule une prestation active et connue est retenue")
    void prestationPreselectionnee() {
        Prestation retiree = prestations.save(new Prestation(vidange.getCategorie(), "IT-RET", "Retirée",
                new BigDecimal("10.00"), 30));
        retiree.desactiver();
        prestations.saveAndFlush(retiree);

        assertThat(service.prestationPreselectionnee(vidange.getReference().toString()))
                .contains(vidange.getReference());
        assertThat(service.prestationPreselectionnee(retiree.getReference().toString())).isEmpty();
        assertThat(service.prestationPreselectionnee(UUID.randomUUID().toString())).isEmpty();
        assertThat(service.prestationPreselectionnee("pas-une-reference")).isEmpty();
        assertThat(service.prestationPreselectionnee(null)).isEmpty();
    }
}
