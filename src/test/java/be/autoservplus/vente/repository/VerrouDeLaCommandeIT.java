package be.autoservplus.vente.repository;

import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.StatutCommande;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le verrou de la commande relit son état (AUD-23). Une commande déjà chargée dans la
 * transaction, par le paiement ou l'historique du membre, était rendue telle quelle par la
 * requête verrouillée, avec le statut d'avant le verrou. Le test change le statut dans une
 * autre transaction entre la lecture et le verrou : la commande verrouillée doit le montrer.
 *
 * <p>Sans {@code @Transactional} de classe : les deux transactions doivent être réelles et
 * distinctes.</p>
 */
@SpringBootTest
@DisplayName("Verrou de la commande, relue sous le verrou (intégration)")
class VerrouDeLaCommandeIT extends SocleIntegration {

    @Autowired private CommandeRepository commandes;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    @Test
    @DisplayName("statut changé par une autre transaction après la lecture : le verrou le relit")
    void verrouRelitLEtat() {
        String email = "verrou-" + UUID.randomUUID().toString().substring(0, 8) + "@exemple.be";
        Long membre = new TransactionTemplate(transactions).execute(statut ->
                utilisateurs.saveAndFlush(MembresDeTest.membre(email, "$2a$12$h", "Dupont", "Marie")).getId());
        UUID reference = jdbc.queryForObject("""
                INSERT INTO commande (numero, membre_id, statut, montant_htva, montant_tva, montant_tvac)
                VALUES (?, ?, 'EN_ATTENTE_PAIEMENT', 10, 2.10, 12.10) RETURNING reference""",
                UUID.class, "CMD-VER-" + membre, membre);

        TransactionTemplate autre = new TransactionTemplate(transactions);
        autre.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        StatutCommande relu = new TransactionTemplate(transactions).execute(statut -> {
            Commande chargee = commandes.findByReference(reference).orElseThrow();
            assertThat(chargee.getStatut()).isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
            // Un webhook payé dans une autre transaction, entre la lecture et le verrou.
            autre.executeWithoutResult(s -> jdbc.update(
                    "UPDATE commande SET statut = 'PAYEE', date_paiement = now(), version = version + 1 "
                            + "WHERE reference = ?", reference));
            return commandes.verrouillerParId(chargee.getId()).orElseThrow().getStatut();
        });

        assertThat(relu).as("la commande verrouillée montre le statut écrit par l'autre transaction")
                .isEqualTo(StatutCommande.PAYEE);
    }
}
