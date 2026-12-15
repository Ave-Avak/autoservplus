package be.autoservplus.vente.service;

/**
 * Résultat de la création d'un remboursement chez le prestataire.
 *
 * <p>Un seul champ, mais un record plutôt qu'une chaîne nue : la réponse d'un Refund
 * réel porte aussi un statut et une date de traitement, que le jour ou le
 * remboursement deviendra asynchrone il faudra restituer. Élargir un record ne
 * touche que la passerelle et le service. Élargir un {@code String} de retour
 * toucherait chaque appelant.</p>
 *
 * @param referenceRemboursement identifiant du Refund chez le prestataire, seul point
 *                               de rapprochement avec son extrait en cas de litige
 */
public record RemboursementCree(String referenceRemboursement) {
}
