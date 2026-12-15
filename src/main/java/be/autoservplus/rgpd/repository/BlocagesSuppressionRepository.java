package be.autoservplus.rgpd.repository;

import be.autoservplus.identite.domain.Utilisateur;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/**
 * Ce qui suspend la suppression du compte d'un membre (F23) : un dossier d'atelier ouvert,
 * une demande de rétractation que le garage n'a pas traitée, un remboursement dû, une commande
 * qui attend son paiement. Requêtes natives : le compte se lit depuis l'atelier, la vente et la
 * rétractation sans charger leurs entités.
 */
public interface BlocagesSuppressionRepository extends Repository<Utilisateur, Long> {

    /** Référence et numéro de l'objet qui bloque, pour le lien de l'écran. */
    interface ObjetBloquant {
        UUID getReference();

        String getNumero();
    }

    /**
     * Dossiers ni terminés ni annulés dont le membre est le titulaire, par le véhicule, le
     * rendez-vous ou la commande, comme {@code Intervention.titulaire()}.
     */
    @Query(value = """
            SELECT DISTINCT i.reference AS reference, i.numero AS numero FROM intervention i
            LEFT JOIN vehicule v ON v.id = i.vehicule_id
            LEFT JOIN rdv r ON r.id = i.rdv_id
            LEFT JOIN commande c ON c.id = i.commande_id
            WHERE i.deleted_at IS NULL AND i.statut NOT IN ('TERMINEE', 'ANNULEE')
              AND (v.membre_id = :membre OR r.membre_id = :membre OR c.membre_id = :membre)
            ORDER BY i.numero
            """, nativeQuery = true)
    List<ObjetBloquant> dossiersOuverts(@Param("membre") Long membre);

    /** Commandes dont une demande de rétractation attend la décision du garage. */
    @Query(value = """
            SELECT DISTINCT c.reference AS reference, c.numero AS numero FROM demande_annulation d
            JOIN commande c ON c.id = d.commande_id
            WHERE c.membre_id = :membre AND d.statut = 'EN_ATTENTE'
            ORDER BY c.numero
            """, nativeQuery = true)
    List<ObjetBloquant> retractationsEnAttente(@Param("membre") Long membre);

    /**
     * Commandes dont un paiement reste à rendre au membre (V1003) : reçu après l'annulation de
     * la commande et pas encore remboursé, ou remboursé par le prestataire puis non abouti.
     */
    @Query(value = """
            SELECT DISTINCT c.reference AS reference, c.numero AS numero FROM paiement p
            JOIN commande c ON c.id = p.commande_id
            WHERE c.membre_id = :membre
              AND (p.statut = 'REMBOURSEMENT_ECHOUE'
                   OR (p.statut = 'REUSSI' AND p.recu_apres_annulation_le IS NOT NULL))
            ORDER BY c.numero
            """, nativeQuery = true)
    List<ObjetBloquant> remboursementsDus(@Param("membre") Long membre);

    /**
     * Commandes qui attendent encore leur paiement. La page de paiement du prestataire reste
     * ouverte après la fermeture de la session : un règlement reçu après l'anonymisation
     * donnerait une facture sans nom ni adresse, et une prestation payée que le membre ne
     * pourrait plus faire exécuter.
     */
    @Query(value = """
            SELECT c.reference AS reference, c.numero AS numero FROM commande c
            WHERE c.membre_id = :membre AND c.statut = 'EN_ATTENTE_PAIEMENT' AND c.deleted_at IS NULL
            ORDER BY c.numero
            """, nativeQuery = true)
    List<ObjetBloquant> commandesAPayer(@Param("membre") Long membre);
}
