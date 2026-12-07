package be.autoservplus.reservation.service;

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
 * V1002 appliquée à une base qui porte des rendez-vous annulés d'avant l'origine : la présence du
 * motif dit qui a annulé (garage avec motif, client sans), puis la contrainte lie l'origine au
 * statut annulé. Chaque cas part d'une base neuve amenée à V1001, sans {@code db/demo}.
 */
@SpringBootTest
@DisplayName("V1002 : origine de l'annulation d'un rendez-vous, reprise et contrainte (migration)")
class MigrationOrigineAnnulationIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);

    @Autowired private JdbcTemplate jdbc;

    @Value("${spring.datasource.url}") private String urlBase;
    @Value("${spring.datasource.username}") private String identifiant;
    @Value("${spring.datasource.password}") private String secret;

    private JdbcTemplate baseAuStadeV1001() {
        String nom = "migration_v1002_" + COMPTEUR.getAndIncrement();
        jdbc.execute("CREATE DATABASE " + nom);
        String url = urlBase.replaceFirst("/[^/?]+(\\?|$)", "/" + nom + "$1");
        DriverManagerDataSource source = new DriverManagerDataSource(url, identifiant, secret);
        Flyway.configure().dataSource(source).locations("classpath:db/migration").target("1001").load().migrate();
        return new JdbcTemplate(source);
    }

    private static void appliquerV1002(JdbcTemplate base) {
        Flyway.configure().dataSource(base.getDataSource()).locations("classpath:db/migration").load().migrate();
    }

    private static void rendezVous(JdbcTemplate base, String numero, String statut, String motif, int heure) {
        base.update("""
                INSERT INTO rdv (numero, membre_id, vehicule_id, poste_id, statut, motif_refus, debut, fin)
                SELECT ?, v.membre_id, v.id, p.id, ?, ?, now() + make_interval(hours => ?),
                       now() + make_interval(hours => ?) + interval '30 minutes'
                FROM vehicule v, (SELECT id FROM poste_atelier ORDER BY id LIMIT 1) p
                WHERE v.plaque = '1-MIG-002'""", numero, statut, motif, heure, heure);
    }

    @Test
    @DisplayName("reprise : annulé avec motif au garage, sans motif au client, les autres statuts sans origine")
    void repriseDesLignesExistantes() {
        JdbcTemplate base = baseAuStadeV1001();
        base.update("INSERT INTO utilisateur (type_utilisateur, email, mot_de_passe_hache, nom, prenom, statut, "
                + "email_verifie) VALUES ('MEMBRE', 'marie@exemple.be', 'x', 'Dupont', 'Marie', 'ACTIF', true)");
        base.update("INSERT INTO vehicule (reference, membre_id, plaque, marque, modele, motorisation) "
                + "SELECT gen_random_uuid(), id, '1-MIG-002', 'VW', 'Golf', 'DIESEL' FROM utilisateur "
                + "WHERE email = 'marie@exemple.be'");
        rendezVous(base, "RDV-MIG-1", "ANNULE", "Pont en panne", 24);
        rendezVous(base, "RDV-MIG-2", "ANNULE", null, 26);
        rendezVous(base, "RDV-MIG-3", "CONFIRME", null, 28);

        appliquerV1002(base);

        assertThat(base.queryForObject("SELECT origine_annulation FROM rdv WHERE numero = 'RDV-MIG-1'", String.class))
                .isEqualTo("GARAGE");
        assertThat(base.queryForObject("SELECT origine_annulation FROM rdv WHERE numero = 'RDV-MIG-2'", String.class))
                .isEqualTo("MEMBRE");
        assertThat(base.queryForObject("SELECT origine_annulation FROM rdv WHERE numero = 'RDV-MIG-3'", String.class))
                .isNull();

        // Contrainte : pas d'annulé sans origine, pas d'origine sans annulation.
        assertThatThrownBy(() -> base.update("UPDATE rdv SET origine_annulation = NULL WHERE numero = 'RDV-MIG-1'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> base.update("UPDATE rdv SET origine_annulation = 'MEMBRE' WHERE numero = 'RDV-MIG-3'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> base.update("UPDATE rdv SET origine_annulation = 'AUTRE' WHERE numero = 'RDV-MIG-2'"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
