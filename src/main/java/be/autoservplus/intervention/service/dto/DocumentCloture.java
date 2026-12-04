package be.autoservplus.intervention.service.dto;

import be.autoservplus.facturation.service.dto.DocumentFacture;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Tout ce qu'imprime le document de fin de travaux d'un dossier clos, et rien d'autre.
 *
 * <p>Comme pour la facture, le générateur ne voit aucune entité : il reçoit ce document
 * déjà constitué et se teste sans base ni Spring.</p>
 *
 * @param numeroIntervention numéro du dossier
 * @param finDesTravaux      moment de la clôture
 * @param client             titulaire du dossier, tel qu'il est aujourd'hui : ce document n'est
 *                           pas une pièce comptable, il ne fige pas le client
 * @param designationVehicule marque et modèle du véhicule
 * @param vehicule           plaque, numéro de châssis et kilométrage relevé, figés à la clôture
 * @param travaux            lignes exécutées : le devis initial et les ajouts acceptés
 * @param factureCommande    facture de la commande qui a payé ces travaux d'avance, ou {@code null}
 * @param factureAtelier     facture d'atelier émise à la clôture, ou {@code null}
 * @param locale             langue du dossier, celle de ses factures
 */
public record DocumentCloture(
        String numeroIntervention,
        Instant finDesTravaux,
        DocumentFacture.ClientFacture client,
        String designationVehicule,
        DocumentFacture.VehiculeDuDocument vehicule,
        List<Travail> travaux,
        FactureCitee factureCommande,
        FactureCitee factureAtelier,
        Locale locale) {

    public DocumentCloture {
        travaux = List.copyOf(travaux);
    }

    /**
     * Un travail exécuté. Aucun prix : le document atteste ce qui a été fait, la facture
     * dit ce que cela coûte.
     *
     * @param quantite      rédigée dans la langue du document, « 1,5 h » pour des heures
     * @param mentionPieces clé de la mention du choix des pièces, ou {@code null}
     */
    public record Travail(String libelle, String quantite, String mentionPieces) {
    }

    /** Facture à laquelle le document renvoie pour les montants. */
    public record FactureCitee(String numero, Instant emiseLe) {
    }
}
