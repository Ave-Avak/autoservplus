package be.autoservplus.catalogue.repository;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CategorieRepository extends JpaRepository<Categorie, Long> {

    Optional<Categorie> findByCode(String code);

    boolean existsByCode(String code);

    List<Categorie> findByTypeAndActifTrueOrderByOrdreAsc(TypeCategorie type);

    List<Categorie> findByRayonAndActifTrueOrderByOrdreAsc(Rayon rayon);

    /** Écran des catégories : actives et inactives, prestations puis produits, dans l'ordre d'affichage. */
    List<Categorie> findAllByOrderByTypeDescOrdreAscLibelleAsc();

    /**
     * Articles rattachés à chaque catégorie. Requête native pour compter aussi les articles
     * archivés ({@code deleted_at} posé), que la restriction des entités cache : ils
     * bloquent tout autant la suppression, la clé étrangère étant en {@code RESTRICT}.
     */
    @Query(value = """
            SELECT c.id AS categorie,
                   (SELECT count(*) FROM service s WHERE s.categorie_id = c.id)
                 + (SELECT count(*) FROM piece p WHERE p.categorie_id = c.id) AS articles,
                   (SELECT count(*) FROM service s WHERE s.categorie_id = c.id AND s.actif AND s.deleted_at IS NULL)
                 + (SELECT count(*) FROM piece p WHERE p.categorie_id = c.id AND p.actif AND p.deleted_at IS NULL) AS actifs
            FROM categorie c
            WHERE c.deleted_at IS NULL
            """, nativeQuery = true)
    List<OccupationCategorie> occupations();

    /** Même décompte pour une seule catégorie, avant une désactivation ou une suppression. */
    @Query(value = """
            SELECT c.id AS categorie,
                   (SELECT count(*) FROM service s WHERE s.categorie_id = c.id)
                 + (SELECT count(*) FROM piece p WHERE p.categorie_id = c.id) AS articles,
                   (SELECT count(*) FROM service s WHERE s.categorie_id = c.id AND s.actif AND s.deleted_at IS NULL)
                 + (SELECT count(*) FROM piece p WHERE p.categorie_id = c.id AND p.actif AND p.deleted_at IS NULL) AS actifs
            FROM categorie c
            WHERE c.id = :id
            """, nativeQuery = true)
    OccupationCategorie occupation(@Param("id") Long id);

    /**
     * Fichiers des photos de la catégorie, vignettes comprises, archivées comprises : la
     * suppression de la catégorie efface leurs lignes par {@code ON DELETE CASCADE} (V79),
     * et les fichiers resteraient sans elles sur le disque.
     */
    @Query(value = """
            SELECT chemin FROM photo WHERE categorie_id = :id
            UNION ALL
            SELECT chemin_vignette FROM photo WHERE categorie_id = :id AND chemin_vignette IS NOT NULL
            """, nativeQuery = true)
    List<String> fichiersDesPhotos(@Param("id") Long id);

    /** Articles d'une catégorie, tous et actifs seulement. */
    interface OccupationCategorie {
        Long getCategorie();

        long getArticles();

        long getActifs();
    }
}
