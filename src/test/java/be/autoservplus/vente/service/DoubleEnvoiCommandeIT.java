package be.autoservplus.vente.service;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Deux envois simultanés de « Commander » pour le même panier, double clic ou deux onglets
 * (AUD-24). Avant le verrou du panier, les deux lisaient les mêmes lignes et créaient deux
 * commandes, la première vidée par la seconde. Le second attend désormais le premier, lit un
 * panier vide et est refusé : une seule commande, qui porte toutes les lignes.
 *
 * <p>Sans {@code @Transactional} de classe : deux transactions réelles se croisent.</p>
 */
@SpringBootTest
@DisplayName("Double envoi d'une commande : une seule commande, avec ses lignes (intégration)")
class DoubleEnvoiCommandeIT extends SocleIntegration {

    @Autowired private CommandeService commandes;
    @Autowired private PanierService paniers;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    private static void enMembre(String email) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                email, null, List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"))));
    }

    @Test
    @DisplayName("deux envois simultanés : une commande, toutes les lignes, le second refusé faute de panier")
    void deuxEnvoisSimultanes() throws Exception {
        String suffixe = UUID.randomUUID().toString().substring(0, 8);
        String email = "double-envoi-" + suffixe + "@exemple.be";
        UUID piece = new TransactionTemplate(transactions).execute(statut -> {
            utilisateurs.saveAndFlush(MembresDeTest.membre(email, "$2a$12$h", "Dupont", "Marie"));
            Categorie filtres = categories.save(new Categorie("IT-DBL-" + suffixe, "Filtres", TypeCategorie.PIECE));
            Piece filtre = new Piece(filtres, "IT-DBL-" + suffixe, "Filtre du test", new BigDecimal("19.99"));
            filtre.setQuantiteStock(10);
            return pieces.save(filtre).getReference();
        });
        enMembre(email);
        try {
            paniers.ajouterPiece(email, piece, 2);
        } finally {
            SecurityContextHolder.clearContext();
        }

        CountDownLatch depart = new CountDownLatch(1);
        Callable<String> envoi = () -> {
            enMembre(email);
            try {
                depart.await();
                commandes.passerCommande(email, true, false, null);
                return "commande";
            } catch (PanierVideException vide) {
                return "panier vide";
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<String>> issues = new ArrayList<>();
        try {
            issues.add(pool.submit(envoi));
            issues.add(pool.submit(envoi));
            depart.countDown();
            List<String> resultats = new ArrayList<>();
            for (Future<String> issue : issues) {
                resultats.add(issue.get(60, TimeUnit.SECONDS));
            }
            assertThat(resultats).containsExactlyInAnyOrder("commande", "panier vide");
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM commande c JOIN utilisateur u ON u.id = c.membre_id WHERE u.email = ?""",
                Long.class, email)).as("une seule commande").isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM commande c JOIN utilisateur u ON u.id = c.membre_id
                WHERE u.email = ? AND NOT EXISTS (SELECT 1 FROM ligne_panier l WHERE l.commande_id = c.id)""",
                Long.class, email)).as("aucune commande sans ligne").isZero();
    }
}
