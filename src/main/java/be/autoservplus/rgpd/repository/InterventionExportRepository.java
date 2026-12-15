package be.autoservplus.rgpd.repository;

import be.autoservplus.intervention.domain.HistoriquePieceIncluse;
import be.autoservplus.intervention.domain.HistoriqueStatutIntervention;
import be.autoservplus.intervention.domain.Intervention;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/**
 * Lecture des interventions d'un membre pour l'export (F22).
 *
 * <p>Le rattachement passe par les <b>identifiants de véhicule</b> du membre, et
 * non par une jointure vers {@code Vehicule} ni par le rendez-vous. Deux raisons,
 * chacune suffisante :
 * <ul>
 *   <li>{@code rdv_id} est nullable en base (une intervention peut naître d'une
 *       entrée directe au garage) donc filtrer sur le RDV laisserait échapper des
 *       dossiers du membre le jour ou ce chemin de création existera.</li>
 *   <li>une jointure vers {@code Vehicule} porterait son {@code @SQLRestriction} :
 *       retirer un véhicule du parc effacerait ses interventions de l'export, alors
 *       que la suppression logique existe précisément pour <i>préserver</i> cet
 *       historique. La liste d'identifiants fournie par le service inclut les
 *       véhicules supprimés.</li>
 * </ul>
 *
 * <p>{@code i.vehicule.id} ne déclenche aucune jointure : Hibernate lit la colonne
 * de clé étrangère directement, ce qui laisse la restriction hors du chemin.
 *
 * <p>Le RDV est chargé en {@code LEFT JOIN} : nullable, et une jointure interne
 * ferait disparaître les interventions sans rendez-vous.
 */
public interface InterventionExportRepository extends Repository<Intervention, Long> {

    /** L'appelant garantit une collection d'identifiants non vide. */
    @Query("""
            SELECT DISTINCT i FROM Intervention i
            LEFT JOIN FETCH i.rdv
            LEFT JOIN FETCH i.lignes
            WHERE i.vehicule.id IN :idsVehicules
            ORDER BY i.id
            """)
    List<Intervention> pourVehicules(@Param("idsVehicules") Collection<Long> idsVehicules);

    /** Chronologie des dossiers, celle que le membre suit à l'écran (V23). Liste non vide. */
    @Query("""
            SELECT h FROM HistoriqueStatutIntervention h
            WHERE h.intervention IN :dossiers
            ORDER BY h.horodatage, h.id
            """)
    List<HistoriqueStatutIntervention> chronologieDe(@Param("dossiers") Collection<Intervention> dossiers);

    /** Journal des pièces incluses des lignes d'intervention (V77). Liste non vide. */
    @Query("""
            SELECT h FROM HistoriquePieceIncluse h
            JOIN FETCH h.piece
            LEFT JOIN FETCH h.ligne
            WHERE h.intervention IN :dossiers
            ORDER BY h.horodatage, h.id
            """)
    List<HistoriquePieceIncluse> journalDesPiecesIncluses(@Param("dossiers") Collection<Intervention> dossiers);
}
