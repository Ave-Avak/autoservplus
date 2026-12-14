package be.autoservplus.reservation.repository;

import be.autoservplus.reservation.domain.PosteAtelier;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PosteAtelierRepository extends JpaRepository<PosteAtelier, Long> {

    Optional<PosteAtelier> findByReference(UUID reference);

    /** Postes planifiables, dans l'ordre d'affichage choisi par l'admin. */
    List<PosteAtelier> findByActifTrueOrderByOrdreAscLibelleAsc();

    List<PosteAtelier> findAllByOrderByOrdreAscLibelleAsc();

    boolean existsByLibelleIgnoreCase(String libelle);

    /** Variante pour la modification : le poste édité ne se bloque pas lui-même. */
    boolean existsByLibelleIgnoreCaseAndReferenceNot(String libelle, UUID reference);

    /**
     * Nombre de lignes qui référencent le poste (RM-29) : rendez-vous, supprimés logiquement
     * compris, et créneaux retenus par une commande (V993), libérés compris. Une retenue n'est
     * jamais supprimée : oubliée ici, elle laissait proposer une suppression que la clé
     * {@code RESTRICT} refusait ensuite. Les indisponibilités du poste, en
     * {@code ON DELETE CASCADE}, ne comptent pas : elles n'ont pas de sens sans lui.
     * {@code DecomptesDesSuppressionsDefinitivesIT} lit {@code pg_constraint} et échoue si
     * une clé étrangère vers {@code poste_atelier} manque à cette requête.
     */
    @Query(value = """
            SELECT (SELECT count(*) FROM rdv             WHERE poste_id = :id)
                 + (SELECT count(*) FROM retenue_creneau WHERE poste_id = :id)
            """, nativeQuery = true)
    long nombreReferences(@Param("id") Long id);
}