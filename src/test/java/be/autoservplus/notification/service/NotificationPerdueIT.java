package be.autoservplus.notification.service;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.common.web.IdentifiantRequeteFiltre;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.PosteAtelierRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Une notification que la base refuse d'enregistrer : l'action qui l'a déclenchée reste faite,
 * et le journal en garde une ligne ERROR avec l'identifiant de la requête.
 *
 * <p>Le refus est celui de la base, par une contrainte posée le temps du test : c'est le cas
 * rencontré, un nom de type plus long que sa colonne. Sans {@code @Transactional} de classe,
 * l'écouteur n'agissant qu'après une validation réelle.</p>
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Notification refusée par la base (intégration)")
class NotificationPerdueIT extends SocleIntegration {

    private static final String REQUETE = "essai-notification-perdue";

    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private PosteAtelierRepository postes;
    @Autowired private RdvRepository rdvs;
    @Autowired private TransactionTemplate transactions;
    @Autowired private ApplicationEventPublisher evenements;
    @Autowired private JdbcTemplate jdbc;

    private UUID rendezVousConfirme() {
        UUID reference = transactions.execute(statut -> {
            Utilisateur marie = utilisateurs.save(MembresDeTest.membre(
                    "marie.perdue@exemple.be", "$2a$12$h", "Dupont", "Marie"));
            Vehicule golf = vehicules.save(new Vehicule(marie, "1-NOT-001", "VW", "Golf", Motorisation.DIESEL));
            Categorie entretien = categories.save(new Categorie("IT-NOT", "Entretien", TypeCategorie.SERVICE));
            Prestation vidange = prestations.save(new Prestation(entretien, "IT-NOT-VID", "Vidange",
                    new BigDecimal("49.00"), 30));
            PosteAtelier pont = postes.save(new PosteAtelier("Pont du test des notifications"));
            return rdvs.save(new Rdv("RDV-IT-NOT-0001", marie, golf, pont,
                    LocalDate.of(2027, 3, 1).atTime(10, 0).atZone(ZoneId.of("Europe/Brussels")).toInstant(),
                    Duration.ofMinutes(30), List.of(vidange), null)).getReference();
        });
        assertThat(jdbc.update("UPDATE rdv SET statut = 'CONFIRME' WHERE reference = ?", reference)).isEqualTo(1);
        return reference;
    }

    private Integer notificationsDeMarie() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN utilisateur u ON u.id = n.membre_id
                WHERE u.email = 'marie.perdue@exemple.be'
                """, Integer.class);
    }

    /** Publie le changement de statut dans une transaction validée, comme l'action du garage. */
    private void publier(UUID rdv) {
        transactions.executeWithoutResult(statut -> evenements.publishEvent(new RdvStatutModifieEvent(rdv)));
    }

    @Test
    @DisplayName("refus de la base : l'action reste faite, une ligne ERROR nomme la notification et la requête")
    void refusDeLaBase(CapturedOutput journal) {
        UUID rdv = rendezVousConfirme();
        MDC.put(IdentifiantRequeteFiltre.CLE, REQUETE);
        jdbc.execute("ALTER TABLE notification ADD CONSTRAINT essai_refus CHECK (type <> 'RDV_CONFIRME') NOT VALID");
        try {
            assertThatCode(() -> publier(rdv)).as("l'action qui publie l'événement").doesNotThrowAnyException();
        } finally {
            jdbc.execute("ALTER TABLE notification DROP CONSTRAINT essai_refus");
            MDC.remove(IdentifiantRequeteFiltre.CLE);
        }

        assertThat(notificationsDeMarie()).isZero();
        List<String> lignes = journal.getAll().lines().toList();
        assertThat(lignes).as("ligne ERROR de l'écouteur, avec l'identifiant de la requête")
                .anySatisfy(ligne -> assertThat(ligne)
                        .contains("ERROR [" + REQUETE + "]")
                        .contains("Notification non enregistrée pour rendez-vous " + rdv));
        assertThat(journal.getAll()).as("trace de la cause").contains("essai_refus")
                .as("rien ne sort de l'écouteur").doesNotContain("afterCompletion threw exception");

        // L'écouteur reste en service : la base de nouveau d'accord, la notification est déposée.
        publier(rdv);
        assertThat(notificationsDeMarie()).isEqualTo(1);
    }
}
