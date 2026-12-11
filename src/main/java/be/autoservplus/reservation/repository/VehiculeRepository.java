package be.autoservplus.reservation.repository;

import be.autoservplus.reservation.domain.Vehicule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accès au parc de véhicules des membres.
 *
 * <p>Le membre est chargé par JOIN FETCH dans les requêtes de consultation : la
 * conversion en objet de transfert a lieu hors de la session Hibernate, open-in-view
 * étant désactivé.</p>
 */
public interface VehiculeRepository extends JpaRepository<Vehicule, Long> {

    /**
     * Véhicule du parc actif par sa référence : celui qu'un membre modifie, met au panier ou
     * réserve. Un véhicule retiré n'en fait plus partie. L'entité ne porte pas de restriction
     * de suppression logique (voir {@link Vehicule}) : le filtre est écrit ici.
     */
    @Query("SELECT v FROM Vehicule v JOIN FETCH v.membre WHERE v.reference = :reference AND v.deletedAt IS NULL")
    Optional<Vehicule> findByReference(@Param("reference") UUID reference);

    @Query("""
            SELECT v FROM Vehicule v JOIN FETCH v.membre m
            WHERE m.email = :email AND v.actif = true AND v.deletedAt IS NULL
            ORDER BY v.marque, v.modele
            """)
    List<Vehicule> findByMembre(@Param("email") String email);

    /** Vrai si la plaque est déjà enregistrée parmi les véhicules non supprimés. */
    boolean existsByPlaqueAndDeletedAtIsNull(String plaque);

    long countByMembreEmailAndActifTrueAndDeletedAtIsNull(String email);

    /**
     * Véhicule par sa référence, retiré du parc compris, pour le back-office : le garage
     * consulte l'historique d'un véhicule que le membre a retiré de sa liste.
     */
    @Query("SELECT v FROM Vehicule v JOIN FETCH v.membre WHERE v.reference = :reference")
    Optional<Vehicule> parReferenceRetiresCompris(@Param("reference") UUID reference);

    /**
     * Un rendez-vous en attente ou confirmé, à venir, désigne-t-il ce véhicule ? Le retrait
     * se refuse alors : le créneau resterait pris pour un véhicule que le membre ne voit plus.
     * En SQL : la réservation ne lit pas l'atelier par ses entités.
     */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM rdv r WHERE r.vehicule_id = :vehicule AND r.deleted_at IS NULL
                           AND r.statut IN ('EN_ATTENTE', 'CONFIRME') AND r.fin > :maintenant)
            """, nativeQuery = true)
    boolean aUnRendezVousAVenir(@Param("vehicule") Long vehicule, @Param("maintenant") Instant maintenant);

    /** Un dossier d'atelier ni terminé ni annulé désigne-t-il ce véhicule ? */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM intervention i WHERE i.vehicule_id = :vehicule AND i.deleted_at IS NULL
                           AND i.statut NOT IN ('TERMINEE', 'ANNULEE'))
            """, nativeQuery = true)
    boolean aUnDossierOuvert(@Param("vehicule") Long vehicule);
}
