package be.autoservplus.vente.service;

import java.math.BigDecimal;

/**
 * Éléments nécessaires au remboursement d'un paiement encaissé (F30). Des chaînes
 * et montants plats, pas d'entité : la passerelle ne connaît pas le modèle de
 * domaine, même principe que {@link DemandePaiement}.
 *
 * @param referencePrestataire identifiant du paiement d'origine chez le prestataire
 *                             (c'est lui qu'on rembourse, pas la commande)
 * @param montantTvac          montant à rendre, TVAC. Périmètre V1 : toujours la
 *                             totalité de l'encaissement, l'annulation partielle
 *                             étant reportée en V2. Le champ est neanmoins explicite
 *                             plutôt qu'implicite, pour que le remboursement partiel
 *                             n'oblige pas à changer la signature.
 * @param devise               code ISO 4217 (EUR en V1)
 * @param cleIdempotence       clé stable dérivée du paiement : une requête rejouée
 *                             vers le prestataire ne rembourse pas deux fois
 */
public record DemandeRemboursement(String referencePrestataire,
                                   BigDecimal montantTvac,
                                   String devise,
                                   String cleIdempotence) {
}
