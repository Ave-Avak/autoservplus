package be.autoservplus.rgpd.repository;

import be.autoservplus.identite.domain.Utilisateur;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Ce que la suppression du compte efface ou neutralise hors des entités du membre (F23, AUD-45,
 * AUD-46, AUD-390, AUD-391) : son panier, l'adresse IP de ses consentements, les textes libres
 * écrits par lui ou à son sujet, et son adresse sur les véhicules qu'il a retirés.
 *
 * <p>Règle de conservation : rien ici ne touche une facture ni une note de crédit. Elles gardent
 * leurs propres colonnes, figées à l'émission et protégées par {@code fn_facture_immuable} et
 * {@code fn_avoir_immuable}, conservées sept ans (CDE, art. III.86, Code de la TVA, art. 60).
 * La preuve du contrat d'une commande, elle aussi, reste entière.</p>
 *
 * <p>Requêtes natives filtrées par le membre, comme {@code VehiculeAnonymisationRepository} :
 * les tables touchées appartiennent à d'autres modules, qui ne les exposent pas en entités ici.</p>
 */
public interface DonneesDuMembreSuppressionRepository extends Repository<Utilisateur, Long> {

    /** Lignes du panier en cours, jamais commandées. Celles d'une commande restent avec elle. */
    @Modifying
    @Query(value = """
            DELETE FROM ligne_panier WHERE commande_id IS NULL
              AND panier_id IN (SELECT id FROM panier WHERE membre_id = :membre)
            """, nativeQuery = true)
    int viderLePanier(@Param("membre") Long membre);

    /**
     * Adresse IP des choix de cookies et de communications, et des acceptations sans commande.
     * L'acceptation des conditions générales et la demande d'exécution liées à une commande
     * gardent la leur : elles servent de preuve du contrat en cas de litige (RGPD, art. 17.3.e),
     * avec la commande, sept ans.
     */
    @Modifying
    @Query(value = """
            UPDATE consentement SET adresse_ip = NULL
            WHERE utilisateur_id = :membre AND commande_id IS NULL AND adresse_ip IS NOT NULL
            """, nativeQuery = true)
    int effacerAdressesIpHorsCommande(@Param("membre") Long membre);

    /** Commentaire que le membre a écrit en demandant un rendez-vous. */
    @Modifying
    @Query(value = """
            UPDATE rdv SET commentaire = NULL WHERE membre_id = :membre AND commentaire IS NOT NULL
            """, nativeQuery = true)
    int effacerCommentairesDesRendezVous(@Param("membre") Long membre);

    /**
     * Motif du refus ou de l'annulation d'un rendez-vous par le garage, qui a pu nommer le client
     * ou son véhicule : remplacé par le marqueur et non vidé, le tableau de bord lisant sa présence
     * comme une annulation du garage.
     */
    @Modifying
    @Query(value = """
            UPDATE rdv SET motif_refus = :marqueur WHERE membre_id = :membre AND motif_refus IS NOT NULL
            """, nativeQuery = true)
    int marquerMotifsDesRendezVous(@Param("membre") Long membre, @Param("marqueur") String marqueur);

    /** Motif que le membre a donné à sa demande de rétractation. */
    @Modifying
    @Query(value = """
            UPDATE demande_annulation SET motif_membre = NULL
            WHERE commande_id IN (SELECT id FROM commande WHERE membre_id = :membre) AND motif_membre IS NOT NULL
            """, nativeQuery = true)
    int effacerMotifsDesRetractations(@Param("membre") Long membre);

    /**
     * Texte de la décision du garage sur une rétractation. La note de crédit qui l'a suivie garde
     * ses propres colonnes, immuables : seul le texte de la demande est neutralisé.
     */
    @Modifying
    @Query(value = """
            UPDATE demande_annulation SET motif_decision = :marqueur
            WHERE commande_id IN (SELECT id FROM commande WHERE membre_id = :membre) AND motif_decision IS NOT NULL
            """, nativeQuery = true)
    int marquerDecisionsDesRetractations(@Param("membre") Long membre, @Param("marqueur") String marqueur);

    /** Message du garage au client sur le suivi de ses dossiers, par le véhicule, le rendez-vous ou la commande. */
    @Modifying
    @Query(value = """
            UPDATE intervention SET commentaire_admin = :marqueur
            WHERE commentaire_admin IS NOT NULL AND id IN (
                SELECT i.id FROM intervention i
                LEFT JOIN vehicule v ON v.id = i.vehicule_id
                LEFT JOIN rdv r ON r.id = i.rdv_id
                LEFT JOIN commande c ON c.id = i.commande_id
                WHERE v.membre_id = :membre OR r.membre_id = :membre OR c.membre_id = :membre)
            """, nativeQuery = true)
    int marquerMessagesDesDossiers(@Param("membre") Long membre, @Param("marqueur") String marqueur);

    /** Motif d'une suspension ou d'une réactivation du compte, écrit par le garage. */
    @Modifying
    @Query(value = """
            UPDATE historique_statut_utilisateur SET motif = :marqueur
            WHERE utilisateur_id = :membre AND motif IS NOT NULL
            """, nativeQuery = true)
    int marquerMotifsDesStatuts(@Param("membre") Long membre, @Param("marqueur") String marqueur);

    /**
     * Adresse du membre sur les véhicules qu'il a lui-même retirés de son parc
     * ({@code VehiculeService.supprimer} écrit l'auteur du retrait dans {@code deleted_by}). Le
     * balayage des traces d'audit ne lit que {@code created_by} et {@code updated_by} (AUD-46).
     */
    @Modifying
    @Query(value = """
            UPDATE vehicule SET deleted_by = :jeton WHERE membre_id = :membre AND deleted_by = :adresse
            """, nativeQuery = true)
    int anonymiserLesRetraitsDeVehicules(@Param("membre") Long membre, @Param("adresse") String adresse,
                                         @Param("jeton") String jeton);
}
