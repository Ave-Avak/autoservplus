package be.autoservplus.vente.service;

import be.autoservplus.support.SocleIntegration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V1003 appliquée à une base qui porte des paiements remboursés d'avant le virement : ils passent
 * tous par le prestataire. Puis les contraintes : un mode si et seulement si remboursé, un virement
 * complet, accordé avant d'être fait, et noté seulement après un refus ou un échec. Chaque cas part
 * d'une base neuve amenée à V1002, sans {@code db/demo}.
 */
@SpringBootTest
@DisplayName("V1003 : remboursement par virement, reprise et contraintes (migration)")
class MigrationRemboursementParVirementIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);

    @Autowired private JdbcTemplate jdbc;

    @Value("${spring.datasource.url}") private String urlBase;
    @Value("${spring.datasource.username}") private String identifiant;
    @Value("${spring.datasource.password}") private String secret;

    private JdbcTemplate baseAuStadeV1002() {
        String nom = "migration_v1003_" + COMPTEUR.getAndIncrement();
        jdbc.execute("CREATE DATABASE " + nom);
        String url = urlBase.replaceFirst("/[^/?]+(\\?|$)", "/" + nom + "$1");
        DriverManagerDataSource source = new DriverManagerDataSource(url, identifiant, secret);
        Flyway.configure().dataSource(source).locations("classpath:db/migration").target("1002").load().migrate();
        JdbcTemplate base = new JdbcTemplate(source);
        base.update("INSERT INTO utilisateur (type_utilisateur, email, mot_de_passe_hache, nom, prenom, statut, "
                + "email_verifie) VALUES ('MEMBRE', 'marie@exemple.be', 'x', 'Dupont', 'Marie', 'ACTIF', true)");
        return base;
    }

    private static void appliquerV1003(JdbcTemplate base) {
        Flyway.configure().dataSource(base.getDataSource()).locations("classpath:db/migration").load().migrate();
    }

    private static long commande(JdbcTemplate base, String numero) {
        return base.queryForObject("INSERT INTO commande (numero, membre_id, statut, montant_htva, "
                + "montant_tva, montant_tvac) SELECT ?, id, 'PAYEE', 10.00, 2.10, 12.10 FROM utilisateur "
                + "WHERE email = 'marie@exemple.be' RETURNING id", Long.class, numero);
    }

    private static void paiement(JdbcTemplate base, long commande, String mollie, String statut, String remboursement) {
        base.update("INSERT INTO paiement (commande_id, reference_mollie, cle_idempotence, montant, statut, "
                + "reference_remboursement) VALUES (?, ?, gen_random_uuid()::text, 12.10, ?, ?)",
                commande, mollie, statut, remboursement);
    }

    @Test
    @DisplayName("reprise : remboursé par le prestataire, les autres sans mode, et les contraintes du virement")
    void repriseEtContraintes() {
        JdbcTemplate base = baseAuStadeV1002();
        paiement(base, commande(base, "CMD-MIG-1"), "tr_mig_1", "REMBOURSE", "re_mig_1");
        paiement(base, commande(base, "CMD-MIG-2"), "tr_mig_2", "REUSSI", null);

        appliquerV1003(base);

        assertThat(base.queryForObject("SELECT mode_remboursement FROM paiement WHERE reference_mollie = 'tr_mig_1'",
                String.class)).isEqualTo("PRESTATAIRE");
        assertThat(base.queryForObject("SELECT mode_remboursement FROM paiement WHERE reference_mollie = 'tr_mig_2'",
                String.class)).isNull();

        // Un mode sans remboursement, un remboursé sans mode : refusés.
        assertThatThrownBy(() -> base.update(
                "UPDATE paiement SET mode_remboursement = 'VIREMENT' WHERE reference_mollie = 'tr_mig_2'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> base.update(
                "UPDATE paiement SET mode_remboursement = NULL WHERE reference_mollie = 'tr_mig_1'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Un virement sans refus ni échec constaté : refusé.
        assertThatThrownBy(() -> base.update("""
                UPDATE paiement SET statut = 'REMBOURSE', mode_remboursement = 'VIREMENT', virement_le = DATE '2026-12-09',
                       reference_virement = 'VIR-1', accord_virement_le = DATE '2026-12-08', virement_note_le = now(),
                       virement_note_par = 'admin@garage.be'
                 WHERE reference_mollie = 'tr_mig_2'"""))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Un accord donné après le virement : refusé.
        assertThatThrownBy(() -> base.update("""
                UPDATE paiement SET statut = 'REMBOURSE', mode_remboursement = 'VIREMENT', virement_le = DATE '2026-12-09',
                       reference_virement = 'VIR-1', accord_virement_le = DATE '2026-12-10', virement_note_le = now(),
                       virement_note_par = 'admin@garage.be', echec_remboursement_le = now()
                 WHERE reference_mollie = 'tr_mig_2'"""))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Un virement incomplet : refusé.
        assertThatThrownBy(() -> base.update("""
                UPDATE paiement SET statut = 'REMBOURSE', mode_remboursement = 'VIREMENT', virement_le = DATE '2026-12-09',
                       echec_remboursement_le = now()
                 WHERE reference_mollie = 'tr_mig_2'"""))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Le virement complet après un refus : accepté.
        base.update("""
                UPDATE paiement SET statut = 'REMBOURSE', mode_remboursement = 'VIREMENT', virement_le = DATE '2026-12-09',
                       reference_virement = 'VIR-1', accord_virement_le = DATE '2026-12-08', virement_note_le = now(),
                       virement_note_par = 'admin@garage.be', echec_remboursement_le = now()
                 WHERE reference_mollie = 'tr_mig_2'""");
        // Un échec sans sa date : refusé.
        assertThatThrownBy(() -> base.update("UPDATE paiement SET statut = 'REMBOURSEMENT_ECHOUE', "
                + "mode_remboursement = NULL WHERE reference_mollie = 'tr_mig_1'"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("note de crédit : le mode de remboursement s'ajoute aux colonnes que le déclencheur fige")
    void noteDeCreditFigee() {
        JdbcTemplate base = baseAuStadeV1002();
        appliquerV1003(base);

        String fonction = base.queryForObject("SELECT prosrc FROM pg_proc WHERE proname = 'fn_avoir_immuable'", String.class);
        assertThat(fonction).contains("mode_remboursement").contains("virement_le");
        assertThat(base.queryForList("SELECT conname FROM pg_constraint WHERE conname IN "
                + "('ck_avoir_mode_remboursement', 'ck_avoir_virement')", String.class)).hasSize(2);
    }
}
