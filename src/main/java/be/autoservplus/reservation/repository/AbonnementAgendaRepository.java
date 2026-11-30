package be.autoservplus.reservation.repository;

import be.autoservplus.reservation.domain.AbonnementAgenda;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;

public interface AbonnementAgendaRepository extends JpaRepository<AbonnementAgenda, Long> {

    /** Abonnement actif désigné par l'empreinte d'un jeton, avec son membre. */
    @Query("""
            SELECT a FROM AbonnementAgenda a JOIN FETCH a.membre
            WHERE a.empreinteJeton = :empreinte AND a.revoqueLe IS NULL
            """)
    Optional<AbonnementAgenda> actifParEmpreinte(@Param("empreinte") String empreinte);

    @Query("""
            SELECT a FROM AbonnementAgenda a
            WHERE a.membre.id = :membre AND a.revoqueLe IS NULL
            """)
    Optional<AbonnementAgenda> actifDuMembre(@Param("membre") Long membreId);

    /**
     * Note le jour de lecture, au plus une écriture par jour : la ligne n'est touchée
     * que si le jour change. Écriture directe et non par l'entité, pour qu'une lecture
     * anonyme ne passe ni par l'audit JPA ni par la date de modification.
     */
    @Modifying
    @Query(value = """
            UPDATE abonnement_agenda SET dernier_acces_le = :jour
            WHERE id = :id AND dernier_acces_le IS DISTINCT FROM :jour
            """, nativeQuery = true)
    int noterAcces(@Param("id") Long id, @Param("jour") LocalDate jour);

    /** Suppression du compte (F23) : tous les abonnements du membre, actifs ou non. */
    @Modifying
    @Query(value = "DELETE FROM abonnement_agenda WHERE membre_id = :membre", nativeQuery = true)
    int supprimerDuMembre(@Param("membre") Long membreId);
}
