package be.autoservplus.vente.service;

import java.util.UUID;

/**
 * Le garage a noté un remboursement par virement depuis l'écran « Paiements à rembourser » : un
 * paiement reçu après annulation, ou un remboursement non abouti chez le prestataire. Le client en
 * est prévenu. Un virement noté en décidant d'une rétractation ou d'une annulation passe, lui, par
 * {@code DecisionRetractationEvent}.
 *
 * @param apresUnEchec vrai si un remboursement du prestataire avait d'abord été accepté puis avait
 *                     échoué : le courriel ne dit pas la même chose
 */
public record RemboursementParVirementEvent(UUID referencePaiement, boolean apresUnEchec) {
}
