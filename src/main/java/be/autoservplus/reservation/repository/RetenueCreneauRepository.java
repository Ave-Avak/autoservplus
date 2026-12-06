package be.autoservplus.reservation.repository;

import be.autoservplus.reservation.domain.RetenueCreneau;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RetenueCreneauRepository extends JpaRepository<RetenueCreneau, Long> {

    /**
     * Verrou consultatif de l'agenda, tenu jusqu'à la fin de la transaction.
     *
     * <p>Retenues et rendez-vous vivent dans deux tables : aucune contrainte d'exclusion ne
     * les compare. Toute attribution de poste, pour une retenue comme pour un rendez-vous,
     * prend ce verrou avant de lire les occupants : la seconde de deux demandes simultanées
     * attend la première et voit ce qu'elle a posé. Un seul verrou pour tout l'agenda, et
     * non un par poste : l'attribution parcourt les postes, et les réservations d'un garage
     * se comptent par dizaines par jour.</p>
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(7262761)", nativeQuery = true)
    Integer verrouillerLAgenda();

    /** Retenues qui comptent à cet instant et chevauchent [debut, fin). */
    @Query("""
            SELECT r FROM RetenueCreneau r
            WHERE r.libereeLe IS NULL AND r.expireLe > :maintenant
              AND r.debut < :fin AND r.fin > :debut
            """)
    List<RetenueCreneau> activesChevauchant(@Param("debut") Instant debut, @Param("fin") Instant fin,
                                            @Param("maintenant") Instant maintenant);

    /** Retenue encore libérable d'un véhicule de la commande, expirée ou non. */
    @Query("""
            SELECT r FROM RetenueCreneau r
            WHERE r.commandeId = :commande AND r.vehiculeId = :vehicule AND r.libereeLe IS NULL
            """)
    Optional<RetenueCreneau> nonLibereeDe(@Param("commande") Long commande, @Param("vehicule") Long vehicule);

    /** Retenues non libérées de la commande, expirées ou non. */
    @Query("SELECT r FROM RetenueCreneau r WHERE r.commandeId = :commande AND r.libereeLe IS NULL")
    List<RetenueCreneau> nonLibereesDeLaCommande(@Param("commande") Long commande);

    /** Retenues de la commande qui comptent encore. */
    @Query("""
            SELECT r FROM RetenueCreneau r
            WHERE r.commandeId = :commande AND r.libereeLe IS NULL AND r.expireLe > :maintenant
            ORDER BY r.debut
            """)
    List<RetenueCreneau> activesDeLaCommande(@Param("commande") Long commande, @Param("maintenant") Instant maintenant);

    /** Retenues non libérées du client, expirées ou non. */
    @Query("SELECT r FROM RetenueCreneau r WHERE r.membreId = :membre AND r.libereeLe IS NULL")
    List<RetenueCreneau> nonLibereesDuMembre(@Param("membre") Long membre);

    /**
     * Libère les retenues expirées : la contrainte d'exclusion, qui ne lit pas l'heure, les
     * compte tant que leur ligne reste active.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE RetenueCreneau r SET r.libereeLe = :maintenant, r.updatedAt = :maintenant,
                   r.motifLiberation = be.autoservplus.reservation.domain.RetenueCreneau.MotifLiberation.EXPIREE
            WHERE r.libereeLe IS NULL AND r.expireLe <= :maintenant
            """)
    int libererLesExpirees(@Param("maintenant") Instant maintenant);
}
