package be.autoservplus.catalogue.repository;

import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Rayon;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accès aux pièces détachées du catalogue.
 *
 * <p>Les requêtes de consultation chargent la catégorie par JOIN FETCH dans la même
 * requête. Sans cela, l'affichage d'une liste de n pièces déclencherait n requêtes
 * supplémentaires, une par catégorie : c'est le problème dit N+1.</p>
 */
public interface PieceRepository extends JpaRepository<Piece, Long> {

    Optional<Piece> findByReferenceFabricant(String referenceFabricant);

    boolean existsByReferenceFabricant(String referenceFabricant);

    /**
     * Retire du stock au plus la quantité demandée, sans descendre sous zéro, et rend le
     * stock d'avant : un résultat inférieur à la demande dit que le plancher a joué.
     *
     * <p>Seul mécanisme de décompte, pour la vente comme pour l'atelier. Une seule
     * instruction verrouille la ligne, lit le stock à jour et l'écrit. Un verrou posé par
     * une requête JPQL ne suffit pas quand la pièce est déjà chargée dans la transaction,
     * ce qui est le cas des deux appelants (lignes d'une commande, lignes d'une
     * intervention) : JPA rend l'instance déjà gérée sans relire son stock, et deux
     * décomptes simultanés en perdaient un ({@code StockPaiementsConcurrenceIT},
     * {@code StockClotureConcurrenceIT}).</p>
     *
     * <p>En retour, l'instance déjà chargée garde l'ancien stock jusqu'à la fin de la
     * transaction. Aucun appelant ne modifie la pièce après le décompte : s'il le faisait,
     * Hibernate réécrirait l'ancien stock avec le reste de la ligne.</p>
     */
    @Query(value = """
            WITH avant AS (SELECT id, quantite_stock FROM piece WHERE id = :id FOR UPDATE)
            UPDATE piece p
            SET quantite_stock = GREATEST(avant.quantite_stock - :quantite, 0),
                updated_at = now(), updated_by = :auteur
            FROM avant
            WHERE p.id = avant.id
            RETURNING avant.quantite_stock
            """, nativeQuery = true)
    int retirerAuPlus(@Param("id") Long id, @Param("quantite") int quantite,
                      @Param("auteur") String auteur);

    /** Catalogue complet pour le back-office, actifs et inactifs confondus. */
    @Query("SELECT p FROM Piece p JOIN FETCH p.categorie ORDER BY p.libelle")
    List<Piece> catalogueComplet();

    /**
     * Liste du back-office, actives et inactives, par page et par libellé. Même écriture
     * que {@link PrestationRepository#pourAdmin} : une catégorie vide les prend toutes. Le
     * motif cherche dans le libellé, sans accents, la référence du fabricant et la marque.
     */
    @Query(value = """
            SELECT p FROM Piece p JOIN FETCH p.categorie c
            WHERE c.rayon IN :rayons
              AND (:categorie = '' OR c.code = :categorie)
              AND p.actif IN :actifs
              AND (cast(function('unaccent', LOWER(p.libelle)) as String) LIKE cast(function('unaccent', :motif) as String) ESCAPE '!'
                   OR LOWER(p.referenceFabricant) LIKE :motif ESCAPE '!'
                   OR cast(function('unaccent', LOWER(p.marque)) as String) LIKE cast(function('unaccent', :motif) as String) ESCAPE '!')
            ORDER BY p.libelle, p.id
            """,
            countQuery = """
            SELECT count(p) FROM Piece p JOIN p.categorie c
            WHERE c.rayon IN :rayons
              AND (:categorie = '' OR c.code = :categorie)
              AND p.actif IN :actifs
              AND (cast(function('unaccent', LOWER(p.libelle)) as String) LIKE cast(function('unaccent', :motif) as String) ESCAPE '!'
                   OR LOWER(p.referenceFabricant) LIKE :motif ESCAPE '!'
                   OR cast(function('unaccent', LOWER(p.marque)) as String) LIKE cast(function('unaccent', :motif) as String) ESCAPE '!')
            """)
    Page<Piece> pourAdmin(@Param("rayons") Collection<Rayon> rayons,
                          @Param("categorie") String categorie,
                          @Param("actifs") Collection<Boolean> actifs,
                          @Param("motif") String motif, Pageable pagination);

    /**
     * Nombre de lignes d'historique référençant la pièce (RM-29) : lignes de panier
     * ou de commande ({@code ligne_panier}) et lignes d'intervention. Requête native :
     * elle est le miroir applicatif exact des FK {@code ON DELETE RESTRICT}
     * ({@code fk_ligne_panier_piece}, {@code fk_ligne_interv_piece}) sans imposer au
     * module catalogue de dépendre des entités des modules vente et intervention.
     * La table {@code photo}, en CASCADE, est une illustration propre à la pièce et
     * ne bloque pas. Toute nouvelle table référençant {@code piece} doit s'ajouter
     * ici : en cas d'oubli, le RESTRICT en base refuse quand même la suppression.
     * Une pièce présente dans la composition d'une prestation compte aussi (V76) : la
     * retirer changerait ce que la prestation consomme, elle se désactive. De même une pièce
     * incluse dans une ligne d'intervention, ou citée par leur journal (V77).
     */
    @Query(value = """
            SELECT (SELECT count(*) FROM ligne_panier WHERE piece_id = :id)
                 + (SELECT count(*) FROM ligne_intervention WHERE piece_id = :id)
                 + (SELECT count(*) FROM composition_prestation WHERE piece_id = :id)
                 + (SELECT count(*) FROM piece_incluse WHERE piece_id = :id)
                 + (SELECT count(*) FROM historique_piece_incluse WHERE piece_id = :id)
            """, nativeQuery = true)
    long nombreReferencesHistoriques(@Param("id") Long id);

    @Query("SELECT p FROM Piece p JOIN FETCH p.categorie WHERE p.reference = :reference")
    Optional<Piece> findByReference(@Param("reference") UUID reference);

    @Query("SELECT p FROM Piece p JOIN FETCH p.categorie WHERE p.actif = true ORDER BY p.libelle")
    List<Piece> findByActifTrueOrderByLibelleAsc();

    @Query("""
            SELECT p FROM Piece p JOIN FETCH p.categorie c
            WHERE c.rayon = :rayon AND p.actif = true
            ORDER BY p.libelle
            """)
    List<Piece> actifsDuRayon(@Param("rayon") Rayon rayon);

    @Query("""
            SELECT p FROM Piece p JOIN FETCH p.categorie c
            WHERE c.rayon = :rayon AND c.code = :codeCategorie AND p.actif = true
            ORDER BY p.libelle
            """)
    List<Piece> actifsDuRayonEtDeCategorie(@Param("rayon") Rayon rayon,
                                           @Param("codeCategorie") String codeCategorie);

    @Query("""
            SELECT p FROM Piece p JOIN FETCH p.categorie c
            WHERE c.code = :codeCategorie AND p.actif = true
            ORDER BY p.libelle
            """)
    List<Piece> findByCategorieCodeAndActifTrueOrderByLibelleAsc(
            @Param("codeCategorie") String codeCategorie);

    /** Pièces dont le stock a atteint ou franchi le seuil d'alerte. */
    @Query("""
            SELECT p FROM Piece p JOIN FETCH p.categorie
            WHERE p.actif = true AND p.quantiteStock <= p.seuilAlerte
            ORDER BY p.libelle
            """)
    List<Piece> enAlerteDeStock();

    /**
     * Recherche sur le libellé, la description, la marque, la référence du fabricant et
     * le libellé de la catégorie, sans tenir compte de la casse ni des accents.
     *
     * <p>Chaque mot du terme arrive en minuscules, encadré de jokers, ceux du terme
     * neutralisés par « ! » ({@code MotifRecherche.mots}), et doit se trouver dans l'un
     * au moins des champs ({@link #MOTS}). {@code unaccent} est l'extension installée par V62.
     * La requête de comptage est écrite à la main : un {@code JOIN FETCH} n'a pas sa
     * place dans un comptage.</p>
     *
     * <p>Les textes traduits sont cherchés dans les trois langues à la fois, quelle que
     * soit celle de l'écran : un visiteur néerlandophone qui tape « huile » trouve le
     * filtre comme s'il avait tapé « olie ». Une traduction absente est sautée. Le tri suit le libellé affiché, donc la langue de l'écran,
     * avec le français pour un libellé non traduit.</p>
     *
     * @param langue code de la langue de l'écran, pour le tri seulement
     */
    @Query(value = """
            SELECT p FROM Piece p JOIN FETCH p.categorie c
            WHERE p.actif = true AND c.rayon = :rayon
            """ + MOTS + """
            ORDER BY CASE WHEN :langue = 'nl' THEN COALESCE(p.traductions.libelleNl, p.libelle)
                          WHEN :langue = 'en' THEN COALESCE(p.traductions.libelleEn, p.libelle)
                          ELSE p.libelle END, p.id
            """,
            countQuery = """
            SELECT COUNT(p) FROM Piece p JOIN p.categorie c
            WHERE p.actif = true AND c.rayon = :rayon
            """ + MOTS)
    Page<Piece> rechercherParMots(@Param("mot1") String mot1, @Param("mot2") String mot2,
                                   @Param("mot3") String mot3, @Param("mot4") String mot4,
                                   @Param("mot5") String mot5, @Param("rayon") Rayon rayon,
                                   @Param("langue") String langue,
                                   Pageable pagination);

    /** {@link #rechercherParMots} avec les cinq motifs de {@code MotifRecherche.mots}. */
    default Page<Piece> rechercher(List<String> motifs, Rayon rayon, String langue, Pageable pagination) {
        return rechercherParMots(motifs.get(0), motifs.get(1), motifs.get(2), motifs.get(3),
                motifs.get(4), rayon, langue, pagination);
    }

    /** Tout le texte cherché d'un article, en minuscules, champs séparés par une espace. */
    String TEXTE_CHERCHE = "cast(function('unaccent', LOWER(cast(function('concat_ws', ' ', "
            + "p.libelle, p.traductions.libelleNl, p.traductions.libelleEn, "
            + "p.description, p.traductions.descriptionNl, p.traductions.descriptionEn, "
            + "p.marque, p.referenceFabricant, c.libelle, c.libelleNl, c.libelleEn) as String))) as String)";

    /**
     * Chaque mot du terme doit apparaître dans le texte cherché, un {@code LIKE} par mot.
     * Un mot absent vaut « % », qui accepte tout : {@code concat_ws} ne rend jamais
     * {@code NULL}, il saute les champs vides. L'espace qui sépare les champs empêche un
     * mot de se former à cheval sur deux d'entre eux.
     */
    String MOTS = ""
            + "  AND " + TEXTE_CHERCHE + " LIKE cast(function('unaccent', :mot1) as String) ESCAPE '!'\n"
            + "  AND " + TEXTE_CHERCHE + " LIKE cast(function('unaccent', :mot2) as String) ESCAPE '!'\n"
            + "  AND " + TEXTE_CHERCHE + " LIKE cast(function('unaccent', :mot3) as String) ESCAPE '!'\n"
            + "  AND " + TEXTE_CHERCHE + " LIKE cast(function('unaccent', :mot4) as String) ESCAPE '!'\n"
            + "  AND " + TEXTE_CHERCHE + " LIKE cast(function('unaccent', :mot5) as String) ESCAPE '!'\n";

}