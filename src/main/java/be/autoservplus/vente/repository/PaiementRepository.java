package be.autoservplus.vente.repository;

import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.StatutPaiement;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaiementRepository extends JpaRepository<Paiement, Long> {

    /**
     * Lecture sans verrou d'un paiement par sa référence chez le prestataire, avec sa
     * commande et son membre (page du paiement simulé). Une notification passe par
     * {@link #verrouillerParReferenceMollie}.
     */
    @Query("""
            SELECT p FROM Paiement p
            JOIN FETCH p.commande c JOIN FETCH c.membre
            WHERE p.referenceMollie = :referencePrestataire
            """)
    Optional<Paiement> findByReferenceMollie(@Param("referencePrestataire") String referencePrestataire);

    boolean existsByReferenceMollie(String referenceMollie);

    /**
     * Verrouille le paiement qu'une notification ou un retour du membre va faire évoluer.
     * Le webhook et le retour se suivent alors au lieu de se croiser : le second relit le
     * paiement une fois le premier validé, et le trouve dans son état final. Sans jointure
     * chargée : le verrou ne porte que sur la ligne du paiement, la commande se lit ensuite
     * dans la même transaction, donc après le premier.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Paiement p WHERE p.referenceMollie = :referencePrestataire")
    Optional<Paiement> verrouillerParReferenceMollie(@Param("referencePrestataire") String referencePrestataire);

    /**
     * Références chez le prestataire des tentatives d'une commande du membre, la plus
     * récente d'abord, sans charger d'entité. Une entité chargée avant le verrou de la
     * relecture garderait dans la session l'état d'avant une notification concurrente.
     */
    @Query("""
            SELECT p.referenceMollie FROM Paiement p
            WHERE p.commande.reference = :commande AND p.commande.membre.email = :email
            ORDER BY p.dateInitiation DESC, p.id DESC
            """)
    List<String> referencesDesTentatives(@Param("commande") UUID commande, @Param("email") String email,
                                         Pageable limite);

    /**
     * Dernière tentative de paiement d'une commande, pour la réconciliation au retour
     * du membre. L'identifiant départage deux tentatives nées dans la même
     * milliseconde : cas rare en production, systématique avec une horloge figée de
     * test, et un départ au hasard ferait relire le statut de la mauvaise.
     */
    Optional<Paiement> findFirstByCommandeOrderByDateInitiationDescIdDesc(Commande commande);

    /** Paiement arrivé après l'annulation de la commande (V64), s'il y en a un. */
    Optional<Paiement> findFirstByCommandeAndRecuApresAnnulationLeIsNotNull(Commande commande);

    /** Par référence interne, commande et membre chargés pour les avis et l'écran. */
    @Query("""
            SELECT p FROM Paiement p
            JOIN FETCH p.commande c JOIN FETCH c.membre
            WHERE p.reference = :reference
            """)
    Optional<Paiement> findByReference(@Param("reference") UUID reference);

    /**
     * Verrouille le paiement pour son remboursement. Deux demandes simultanées, double
     * clic ou deux administrateurs, se suivent au lieu de se croiser : la seconde relit
     * le paiement une fois la première validée, et le trouve déjà remboursé.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Paiement p WHERE p.reference = :reference")
    Optional<Paiement> verrouillerParReference(@Param("reference") UUID reference);

    /**
     * Paiements encaissés sur une commande déjà annulée (V64) : ceux qui attendent leur
     * remboursement d'abord, puis du plus récent au plus ancien.
     */
    @Query("""
            SELECT p FROM Paiement p
            JOIN FETCH p.commande c JOIN FETCH c.membre
            WHERE p.recuApresAnnulationLe IS NOT NULL
               OR (p.referenceRemboursement IS NOT NULL AND p.echecRemboursementLe IS NOT NULL)
            ORDER BY CASE WHEN p.statut = be.autoservplus.vente.domain.StatutPaiement.REMBOURSE THEN 1 ELSE 0 END,
                     COALESCE(p.echecRemboursementLe, p.recuApresAnnulationLe) DESC, p.id DESC
            """)
    List<Paiement> aRembourserParLeGarage();

    /**
     * Vrai si un remboursement de ce paiement est passé par le prestataire, réussi ou échoué
     * depuis (V1003). Une requête de comptage, et non une lecture du paiement : chargé ici, hors
     * verrou, il resterait l'instance gérée que le verrou rendrait ensuite sans la relire, et
     * l'écriture qui suit échouerait sur sa version, piège que {@link CommandeVerrou} évite.
     */
    @Query("""
            SELECT COUNT(p) > 0 FROM Paiement p
            WHERE p.referenceMollie = :referencePrestataire AND p.referenceRemboursement IS NOT NULL
              AND p.statut IN (be.autoservplus.vente.domain.StatutPaiement.REMBOURSE,
                               be.autoservplus.vente.domain.StatutPaiement.REMBOURSEMENT_ECHOUE)
            """)
    boolean aUnRemboursementChezLePrestataire(@Param("referencePrestataire") String referencePrestataire);

    /** Le premier paiement de la commande dans ce statut, pour la liste du membre (V1003). */
    Optional<Paiement> findFirstByCommandeAndStatut(Commande commande, StatutPaiement statut);

    /** Paiements non aboutis d'une commande, à expirer avec elle (job RM-21). */
    List<Paiement> findByCommandeAndStatutIn(Commande commande, Collection<StatutPaiement> statuts);
}
