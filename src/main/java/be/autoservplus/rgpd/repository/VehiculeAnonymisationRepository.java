package be.autoservplus.rgpd.repository;

import be.autoservplus.reservation.domain.Vehicule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * Accès au parc d'un membre pour la suppression de compte (F23).
 *
 * <p>Repository propre au module rgpd plutôt qu'une méthode ajoutée à
 * {@code VehiculeRepository}, même raison que pour {@link VehiculeExportRepository} :
 * le périmètre n'est pas celui du parc utilisable. {@code findByMembre} ne rend que
 * les véhicules actifs et non supprimés. L'anonymisation doit atteindre <b>tous</b>
 * ceux qui portent encore une plaque, y compris ceux que le membre avait retirés.
 * Un véhicule supprimé logiquement garde sa plaque en base : le laisser intact
 * viderait le compte sans vider la donnée.</p>
 *
 * <p><b>Requêtes natives</b> : le {@code @SQLRestriction} de l'entité ajoute
 * {@code deleted_at IS NULL} à toute requête HQL et ne se désactive pas à la demande.
 * Le SQL natif écrit son propre filtre, et le changement reste confiné à ce
 * fichier.</p>
 */
public interface VehiculeAnonymisationRepository extends JpaRepository<Vehicule, Long> {

    /**
     * Tous les véhicules du membre, suppressions logiques comprises, triés pour un
     * traitement déterministe.
     */
    @Query(value = """
            SELECT v.* FROM vehicule v
            WHERE v.membre_id = :membreId
            ORDER BY v.id
            """, nativeQuery = true)
    List<Vehicule> tousLesVehicules(@Param("membreId") Long membreId);

    /**
     * Nombre de lignes référençant le véhicule, une sous-requête par clé étrangère qui
     * pointe {@code vehicule}, sur le patron de
     * {@code PieceRepository.nombreReferencesHistoriques} (RM-29). Un véhicule compté ici
     * est anonymisé, jamais supprimé physiquement.
     *
     * <p>Quatre clés sont en {@code ON DELETE RESTRICT} : rendez-vous, dossier d'atelier,
     * réservation de parking et retenue de créneau (V993). Une retenue n'est jamais
     * supprimée, seulement libérée : oubliée ici, elle faisait échouer la suppression du
     * compte d'un membre qui avait abandonné un paiement. La ligne de commande
     * ({@code ligne_panier}, V84) est en {@code ON DELETE SET NULL} et compte aussi : la
     * supprimer physiquement laisserait une commande, même en attente de paiement, sans le
     * véhicule sur lequel elle porte. Le panier est vidé avant ce décompte.</p>
     *
     * <p>Requête native pour ne pas faire dépendre le module rgpd des entités des
     * modules atelier, vente et annexes. {@code SuppressionCompteIT} lit
     * {@code pg_constraint} et échoue si une clé étrangère vers {@code vehicule} manque
     * à cette requête.</p>
     */
    @Query(value = """
            SELECT (SELECT count(*) FROM rdv                 WHERE vehicule_id = :id)
                 + (SELECT count(*) FROM intervention        WHERE vehicule_id = :id)
                 + (SELECT count(*) FROM reservation_parking WHERE vehicule_id = :id)
                 + (SELECT count(*) FROM retenue_creneau     WHERE vehicule_id = :id)
                 + (SELECT count(*) FROM ligne_panier        WHERE vehicule_id = :id)
            """, nativeQuery = true)
    long nombreReferencesHistoriques(@Param("id") Long id);

    /**
     * Suppression physique d'un véhicule qu'aucun historique ne référence.
     *
     * <p>Native et non {@code delete(entite)} : l'entité peut avoir été chargée alors
     * qu'elle est supprimée logiquement, et le {@code @SQLRestriction} rend le
     * comportement du chemin JPA moins prévisible que ce {@code DELETE} explicite.
     * Pour un véhicule que rien ne référence, la suppression définitive prend la
     * lettre du CdC au pied de la lettre : il n'y a aucun historique à protéger.</p>
     */
    @Modifying
    @Query(value = "DELETE FROM vehicule WHERE id = :id", nativeQuery = true)
    void supprimerPhysiquement(@Param("id") Long id);

    /**
     * Vide la note interne de l'atelier (A16) sur toutes les interventions des
     * véhicules du membre, véhicules et interventions supprimés logiquement compris.
     *
     * <p>L'intervention reste, avec ses lignes et ses montants, que la comptabilité
     * conserve. La note, texte libre, a pu nommer la personne ou décrire ses habitudes :
     * elle part avec le compte. Le rattachement par le véhicule est celui de l'export,
     * qui la restitue.</p>
     *
     * @return le nombre d'interventions dont la note a été effacée
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE intervention SET note_interne = NULL
            WHERE note_interne IS NOT NULL
              AND vehicule_id IN (SELECT id FROM vehicule WHERE membre_id = :membreId)
            """, nativeQuery = true)
    int effacerNotesInternes(@Param("membreId") Long membreId);

    /**
     * Vide, sur les dossiers des véhicules du membre, ce que la clôture y a relevé : la
     * plaque et le numéro de châssis figés, le kilométrage, et la trace d'un relevé confirmé.
     *
     * <p>Ces valeurs identifient le véhicule, donc la personne, ou renseignent sur ses
     * déplacements : elles partent avec le véhicule, qui perd les mêmes à son anonymisation.
     * Le document de fin de travaux qu'elles servaient à imprimer ne se délivre plus. Les
     * factures et les notes de crédit ne sont pas touchées : elles gardent la plaque, le
     * châssis et le kilométrage figés à leur émission, comme le nom et l'adresse du client
     * (Code TVA, art. 60).</p>
     *
     * @return le nombre de dossiers vidés
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE intervention
            SET plaque_cloture = NULL, chassis_cloture = NULL, kilometrage_releve = NULL,
                releve_inferieur_confirme_par = NULL
            WHERE (plaque_cloture IS NOT NULL OR kilometrage_releve IS NOT NULL)
              AND vehicule_id IN (SELECT id FROM vehicule WHERE membre_id = :membreId)
            """, nativeQuery = true)
    int effacerRelevesDeCloture(@Param("membreId") Long membreId);
}
