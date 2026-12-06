package be.autoservplus.reservation.repository;

import be.autoservplus.reservation.domain.RetenueCreneau;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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

    /**
     * Retenues qui comptent et chevauchent [debut, fin). Une retenue compte tant qu'elle n'est
     * pas libérée : elle n'a pas de minuterie, elle prend fin avec sa commande.
     */
    @Query("""
            SELECT r FROM RetenueCreneau r
            WHERE r.libereeLe IS NULL AND r.debut < :fin AND r.fin > :debut
            """)
    List<RetenueCreneau> activesChevauchant(@Param("debut") Instant debut, @Param("fin") Instant fin);

    /** Retenue encore active d'un véhicule de la commande. */
    @Query("""
            SELECT r FROM RetenueCreneau r
            WHERE r.commandeId = :commande AND r.vehiculeId = :vehicule AND r.libereeLe IS NULL
            """)
    Optional<RetenueCreneau> nonLibereeDe(@Param("commande") Long commande, @Param("vehicule") Long vehicule);

    /** Retenues encore actives dont le créneau n'est pas passé, pour l'impact d'un geste du garage. */
    @Query("SELECT r FROM RetenueCreneau r WHERE r.libereeLe IS NULL AND r.fin > :maintenant ORDER BY r.debut")
    List<RetenueCreneau> activesAVenir(@Param("maintenant") Instant maintenant);

    /** Numéro, référence et client de la commande d'une retenue. */
    interface CommandeDeLaRetenue {
        UUID getReference();

        String getNumero();

        String getClient();
    }

    /**
     * La commande d'une retenue, pour la nommer au garage. Requête native : la commande
     * appartient au module vente, que le module de réservation ne connaît pas.
     */
    @Query(value = """
            SELECT c.reference AS reference, c.numero AS numero, u.prenom || ' ' || u.nom AS client
              FROM commande c JOIN utilisateur u ON u.id = c.membre_id
             WHERE c.id = :commande
            """, nativeQuery = true)
    Optional<CommandeDeLaRetenue> commandeDe(@Param("commande") Long commande);

    /** Retenues encore actives de la commande. */
    @Query("SELECT r FROM RetenueCreneau r WHERE r.commandeId = :commande AND r.libereeLe IS NULL")
    List<RetenueCreneau> nonLibereesDeLaCommande(@Param("commande") Long commande);

    /**
     * Filet de la tâche d'échéance, fondé sur l'état et non sur l'heure : libère toute retenue
     * dont la commande n'attend plus son paiement. Payée, sa retenue aurait dû devenir le
     * rendez-vous ou être rendue par l'écouteur du paiement (ECHOUEE). Annulée, elle aurait dû
     * être libérée avec elle (EXPIREE). Requête native : la commande appartient au module vente,
     * que le module de réservation ne connaît pas.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE retenue_creneau r
               SET liberee_le = :maintenant, updated_at = :maintenant,
                   motif_liberation = CASE WHEN c.statut = 'PAYEE' THEN 'ECHOUEE' ELSE 'EXPIREE' END
              FROM commande c
             WHERE c.id = r.commande_id AND r.liberee_le IS NULL AND r.deleted_at IS NULL
               AND c.statut <> 'EN_ATTENTE_PAIEMENT'
            """, nativeQuery = true)
    int libererCellesDesCommandesTerminees(@Param("maintenant") Instant maintenant);
}
