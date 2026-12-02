package be.autoservplus.api.repository;

import be.autoservplus.api.domain.ClefApi;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClefApiRepository extends JpaRepository<ClefApi, Long> {

    Optional<ClefApi> findByReference(UUID reference);

    Optional<ClefApi> findByEmpreinte(String empreinte);

    boolean existsByJetonCreation(UUID jetonCreation);

    /** Clés encore actives d'abord, puis les révoquées, chacune des plus récentes aux plus anciennes. */
    List<ClefApi> findAllByOrderByActifDescCreatedAtDesc();

    /**
     * Date la dernière utilisation si la précédente est antérieure au seuil. Mise à jour
     * directe, dans sa propre transaction : elle ne touche ni {@code updated_at} ni
     * {@code updated_by}, qui restent ceux du dernier geste d'un administrateur.
     *
     * @return 1 si la date a été écrite, 0 si une autre requête l'avait déjà fait
     */
    @Modifying
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Query("""
           update ClefApi c set c.derniereUtilisation = :maintenant
           where c.id = :id and (c.derniereUtilisation is null or c.derniereUtilisation < :seuil)
           """)
    int noterUtilisation(@Param("id") Long id, @Param("maintenant") Instant maintenant, @Param("seuil") Instant seuil);
}
