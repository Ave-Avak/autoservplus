package be.autoservplus.api.repository;

import be.autoservplus.api.domain.ClefApi;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClefApiRepository extends JpaRepository<ClefApi, Long> {

    Optional<ClefApi> findByReference(UUID reference);

    boolean existsByJetonCreation(UUID jetonCreation);

    /** Clés encore actives d'abord, puis les révoquées, chacune des plus récentes aux plus anciennes. */
    List<ClefApi> findAllByOrderByActifDescCreatedAtDesc();
}
