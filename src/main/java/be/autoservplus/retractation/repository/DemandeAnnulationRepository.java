package be.autoservplus.retractation.repository;

import be.autoservplus.retractation.domain.DemandeAnnulation;
import be.autoservplus.retractation.domain.StatutDemandeAnnulation;
import be.autoservplus.vente.domain.Commande;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DemandeAnnulationRepository extends JpaRepository<DemandeAnnulation, Long> {

    /**
     * Une demande pendante existe-t-elle déjà sur cette commande ? Contrôle applicatif
     * de l'idempotence. L'index partiel {@code uq_demande_annulation_en_attente}
     * tranche la course entre deux soumissions simultanées.
     */
    boolean existsByCommandeAndStatut(Commande commande, StatutDemandeAnnulation statut);

    /**
     * Toutes les demandes d'une commande, de la plus récente à la plus ancienne. Le
     * membre peut en avoir plusieurs : un refus n'éteint pas son droit, il peut
     * redemander. L'écran ne montre que la dernière, l'historique reste consultable.
     */
    @Query("""
            SELECT d FROM DemandeAnnulation d
            WHERE d.commande = :commande
            ORDER BY d.dateDemande DESC, d.id DESC
            """)
    List<DemandeAnnulation> historiqueDe(@Param("commande") Commande commande);

    /**
     * File de traitement du garage : les demandes non tranchées, de la plus ancienne
     * à la plus récente. Le délai légal de remboursement court à partir de la demande
     * (14 jours, CDE art. VI.50) : c'est donc la plus vieille qui presse, pas la
     * dernière arrivée.
     */
    @Query("""
            SELECT d FROM DemandeAnnulation d
            JOIN FETCH d.commande c
            JOIN FETCH c.membre
            WHERE d.statut = be.autoservplus.retractation.domain.StatutDemandeAnnulation.EN_ATTENTE
            ORDER BY d.dateDemande ASC, d.id ASC
            """)
    List<DemandeAnnulation> enAttente();

    /**
     * Demande adressée par sa référence publique, avec de quoi trancher sans requête
     * supplémentaire : la commande, son membre, et l'avoir éventuel.
     */
    @Query("""
            SELECT d FROM DemandeAnnulation d
            JOIN FETCH d.commande c
            JOIN FETCH c.membre
            LEFT JOIN FETCH d.avoir
            WHERE d.reference = :reference
            """)
    Optional<DemandeAnnulation> findByReference(@Param("reference") UUID reference);

    /**
     * Demandes du membre connecté, pour pastiller sa liste de commandes. Le membre
     * est identifié par son courriel, comme partout ailleurs à partir du contexte de
     * sécurité : jamais par un identifiant de requête.
     */
    @Query("""
            SELECT d FROM DemandeAnnulation d
            JOIN FETCH d.commande c
            LEFT JOIN FETCH d.avoir
            WHERE c.membre.email = :email
            ORDER BY d.dateDemande ASC, d.id ASC
            """)
    List<DemandeAnnulation> demandesDuMembre(@Param("email") String email);

    /** Toutes les demandes d'une commande, pour son détail au back-office. */
    @Query("""
            SELECT d FROM DemandeAnnulation d
            JOIN FETCH d.commande c
            JOIN FETCH c.membre
            WHERE c.reference = :reference
            ORDER BY d.dateDemande DESC, d.id DESC
            """)
    List<DemandeAnnulation> historiqueDeLaCommande(@Param("reference") UUID reference);
}
