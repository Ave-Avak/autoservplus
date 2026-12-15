package be.autoservplus.catalogue.service.dto;

import java.util.UUID;

/**
 * Diagnostic RM-29 présente avant de retirer un élément du catalogue (A3, A6).
 *
 * <p>Le système detecte lui-même le cas et propose l'action adequate : suppression
 * définitive après confirmation quand aucun historique ne référence l'élément,
 * désactivation (RM-28) sinon. L'écran de confirmation n'affiche que l'action
 * permise : le service reste l'arbitre final au POST.</p>
 */
public record PropositionSuppression(
        UUID reference,
        String identifiant,
        String libelle,
        long nombreReferences,
        boolean actif) {

    public boolean suppressionPossible() {
        return nombreReferences == 0;
    }
}
