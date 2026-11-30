package be.autoservplus.vente.service;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.SituationPaiement;
import be.autoservplus.vente.domain.StatutPaiement;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Notification du prestataire et retour du membre sur le même paiement, en même temps.
 *
 * <p>Le second arrivé attend le verrou du premier, puis trouve le paiement dans son état
 * final : ni échec sur la version du paiement, ni seconde confirmation, une seule facture.
 * Chaque cas tient le verrou du premier jusqu'à voir l'autre connexion bloquée : sans
 * verrou, le second ne bloque jamais et le cas échoue, au lieu de dépendre du hasard
 * d'une course. Sans transaction de classe : deux transactions réellement validées, sur
 * deux connexions, comme {@code ClotureConcurrenceIT}.</p>
 */
@SpringBootTest
@DisplayName("Notification du prestataire contre retour du membre (intégration)")
class CourseNotificationRetourIT extends SocleIntegration {

    @Autowired private PaiementService service;
    @Autowired private PanierService paniers;
    @Autowired private CommandeService commandes;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    private record Achat(String email, UUID commande, String referencePrestataire) {
    }

    private static <T> T enMembre(String email, Supplier<T> action) {
        SecurityContext contexte = SecurityContextHolder.createEmptyContext();
        contexte.setAuthentication(new TestingAuthenticationToken(email, "n/a", "ROLE_MEMBRE"));
        SecurityContextHolder.setContext(contexte);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** Commande d'une pièce, paiement initié puis réussi chez le prestataire fictif. */
    private Achat achatPaye() {
        String suffixe = UUID.randomUUID().toString().substring(0, 8);
        String email = "course-" + suffixe + "@exemple.be";
        utilisateurs.save(MembresDeTest.membre(email, "$2a$12$h", "Dupont", "Marie"));
        Categorie freinage = categories.save(new Categorie("CRS-" + suffixe, "Freinage", TypeCategorie.PIECE));
        Piece piece = new Piece(freinage, "CRS-" + suffixe, "Plaquettes course " + suffixe, new BigDecimal("19.99"));
        piece.setQuantiteStock(10);
        Piece plaquettes = pieces.save(piece);

        UUID commande = enMembre(email, () -> {
            paniers.ajouterPiece(email, plaquettes.getReference(), 1);
            return commandes.passerCommande(email, true, false, "127.0.0.1").reference();
        });
        String redirection = enMembre(email, () -> service.initierPaiement(commande, email).urlRedirection());
        String referencePrestataire = redirection.substring(redirection.lastIndexOf('/') + 1);
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.REUSSI);
        return new Achat(email, commande, referencePrestataire);
    }

    private String statutCommande(UUID commande) {
        return jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande);
    }

    /** Factures de la commande, attendues jusqu'à dix secondes : l'émission suit la validation. */
    private int factures(UUID commande) {
        Instant limite = Instant.now().plus(Duration.ofSeconds(10));
        int nombre = 0;
        while (Instant.now().isBefore(limite)) {
            nombre = jdbc.queryForObject("SELECT count(*) FROM facture f JOIN commande c ON c.id = f.commande_id "
                    + "WHERE c.reference = ?", Integer.class, commande);
            if (nombre > 0) {
                return nombre;
            }
            Thread.onSpinWait();
        }
        return nombre;
    }

    /** Attend qu'une autre connexion soit bloquée sur un verrou, au plus dix secondes. */
    private void attendreUneConnexionBloquee() {
        Instant limite = Instant.now().plus(Duration.ofSeconds(10));
        while (Instant.now().isBefore(limite)) {
            Integer bloquees = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity "
                    + "WHERE wait_event_type = 'Lock' AND datname = current_database()", Integer.class);
            if (bloquees != null && bloquees > 0) {
                return;
            }
            Thread.onSpinWait();
        }
        throw new IllegalStateException("aucune connexion bloquée sur le verrou du paiement");
    }

    private static void attendre(CountDownLatch signal) {
        try {
            if (!signal.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("signal attendu en vain");
            }
        } catch (InterruptedException interruption) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interruption);
        }
    }

    @Test
    @DisplayName("notification d'abord : le retour attend, puis trouve la commande payée, sans erreur")
    void notificationPuisRetour() throws Exception {
        Achat achat = achatPaye();
        CountDownLatch notificationAppliquee = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        Future<IssueRelecture> notification = pool.submit(() -> new TransactionTemplate(transactions).execute(etat -> {
            IssueRelecture issue = service.traiterNotification(achat.referencePrestataire());
            notificationAppliquee.countDown();
            attendreUneConnexionBloquee();
            return issue;
        }));
        Future<SituationPaiement> retour = pool.submit(() -> {
            attendre(notificationAppliquee);
            return enMembre(achat.email(), () -> service.constaterRetour(achat.commande(), achat.email()));
        });

        IssueRelecture premiere = notification.get(30, TimeUnit.SECONDS);
        SituationPaiement situation = retour.get(30, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(premiere.statutRelu()).isEqualTo(StatutPaiement.REUSSI);
        assertThat(situation).isEqualTo(SituationPaiement.PAYEE);
        assertThat(statutCommande(achat.commande())).isEqualTo("PAYEE");
        assertThat(factures(achat.commande())).isEqualTo(1);
    }

    @Test
    @DisplayName("retour d'abord : la notification attend, puis trouve le paiement déjà traité, sans erreur")
    void retourPuisNotification() throws Exception {
        Achat achat = achatPaye();
        CountDownLatch retourApplique = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        Future<SituationPaiement> retour = pool.submit(() -> enMembre(achat.email(), () ->
                new TransactionTemplate(transactions).execute(etat -> {
                    SituationPaiement situation = service.constaterRetour(achat.commande(), achat.email());
                    retourApplique.countDown();
                    attendreUneConnexionBloquee();
                    return situation;
                })));
        Future<IssueRelecture> notification = pool.submit(() -> {
            attendre(retourApplique);
            return service.traiterNotification(achat.referencePrestataire());
        });

        SituationPaiement situation = retour.get(30, TimeUnit.SECONDS);
        IssueRelecture seconde = notification.get(30, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(situation).isEqualTo(SituationPaiement.PAYEE);
        assertThat(seconde.effet()).isEqualTo(IssueRelecture.Effet.DEJA_TRAITE);
        assertThat(statutCommande(achat.commande())).isEqualTo("PAYEE");
        assertThat(factures(achat.commande())).isEqualTo(1);
    }
}
