package be.autoservplus.facturation.service;

import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reprise des factures manquantes (AUD-93) : une commande payée depuis plus de cinq minutes et
 * restée sans facture reçoit la sienne au passage de la tâche. Une commande payée à l'instant est
 * laissée à l'émission ordinaire, et un second passage n'émet rien de plus.
 *
 * <p>Sans {@code @Transactional} de classe : chaque émission a sa transaction, comme en
 * production.</p>
 */
@SpringBootTest
@DisplayName("Reprise des factures que l'émission au paiement n'a pas produites (intégration)")
class RepriseFacturesIT extends SocleIntegration {

    @Autowired private RepriseFacturesJob reprise;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    private UUID commandePayee(String numero, String ilYA) {
        String email = "reprise-" + UUID.randomUUID().toString().substring(0, 8) + "@exemple.be";
        Long membre = new TransactionTemplate(transactions).execute(statut ->
                utilisateurs.saveAndFlush(MembresDeTest.membre(email, "$2a$12$h", "Dupont", "Marie")).getId());
        return jdbc.queryForObject("""
                INSERT INTO commande (numero, membre_id, statut, montant_htva, montant_tva, montant_tvac,
                                      date_commande, date_paiement)
                VALUES (?, ?, 'PAYEE', 10.00, 2.10, 12.10, now() - CAST(? AS interval), now() - CAST(? AS interval))
                RETURNING reference""", UUID.class, numero, membre, ilYA, ilYA);
    }

    private long facturesDe(UUID commande) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM facture f JOIN commande c ON c.id = f.commande_id WHERE c.reference = ?""",
                Long.class, commande);
    }

    @Test
    @DisplayName("commande payée sans facture depuis plus de cinq minutes : la reprise l'émet, une fois")
    void factureReprise() {
        UUID ancienne = commandePayee("CMD-REP-" + UUID.randomUUID().toString().substring(0, 6), "10 minutes");
        UUID recente = commandePayee("CMD-REP-" + UUID.randomUUID().toString().substring(0, 6), "1 minute");

        reprise.reprendre();
        reprise.reprendre();

        assertThat(facturesDe(ancienne)).as("facture reprise, une seule après deux passages").isEqualTo(1);
        assertThat(facturesDe(recente)).as("paiement récent laissé à l'émission ordinaire").isZero();
    }
}
