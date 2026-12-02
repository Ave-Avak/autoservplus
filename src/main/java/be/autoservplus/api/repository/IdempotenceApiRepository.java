package be.autoservplus.api.repository;

import be.autoservplus.api.domain.IdempotenceApi;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface IdempotenceApiRepository extends JpaRepository<IdempotenceApi, Long> {

    Optional<IdempotenceApi> findByClefReferenceAndCle(UUID clefReference, UUID cle);
}
