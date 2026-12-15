package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Suppression du compte refusée : un remboursement est encore dû au membre, paiement reçu après
 * l'annulation de sa commande ou remboursement non abouti chez le prestataire (V1003). Sans
 * compte, le garage ne pourrait plus convenir du virement avec lui ni le prévenir. Refus
 * temporaire, levé quand le garage a remboursé.
 */
public class RemboursementDuException extends RefusTraduit {

    public RemboursementDuException() {
        super("suppression.erreur.remboursement-du",
                "Suppression refusée : un remboursement est encore dû au membre.");
    }
}
