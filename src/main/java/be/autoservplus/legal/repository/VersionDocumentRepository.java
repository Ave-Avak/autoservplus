package be.autoservplus.legal.repository;

import be.autoservplus.identite.domain.Langue;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.domain.VersionDocument;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface VersionDocumentRepository extends JpaRepository<VersionDocument, Long> {

    /**
     * Identifiants des versions en vigueur d'un document, la plus récente d'abord.
     *
     * <p>Ne rend que la colonne {@code version} : c'est la seule donnée nécessaire a
     * l'écriture d'une preuve de consentement, et charger l'entière entité y tirerait
     * trois textes complets à chaque commande.</p>
     *
     * <p>Le filtre porte sur {@code date_effet <= maintenant} et pas seulement sur
     * {@code actif} : une version peut être publiée à l'avance, c'est même la pratique
     * attendue quand un changement de conditions doit être annoncé avant de
     * s'appliquer. Sans ce filtre, elle prendrait effet à l'instant de son insertion.</p>
     */
    @Query("""
            SELECT v.version FROM VersionDocument v
            WHERE v.typeDocument = :type
              AND v.actif = true
              AND v.dateEffet <= :maintenant
            GROUP BY v.version, v.dateEffet
            ORDER BY v.dateEffet DESC, v.version DESC
            """)
    List<String> versionsEnVigueur(@Param("type") TypeDocumentVersionne type,
                                   @Param("maintenant") Instant maintenant,
                                   Pageable limite);

    Optional<VersionDocument> findByTypeDocumentAndVersionAndLangue(TypeDocumentVersionne type,
                                                                    String version,
                                                                    Langue langue);

    /**
     * Toutes les langues d'une version donnée : l'archive doit pouvoir servir le texte
     * néerlandais à qui l'a accepté, quelle que soit la langue de sa session du jour.
     */
    List<VersionDocument> findByTypeDocumentAndVersionOrderByLangue(TypeDocumentVersionne type,
                                                                     String version);
}
