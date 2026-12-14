package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Suppression du compte refusée : une commande du membre attend encore son paiement. Le
 * paiement peut aboutir chez le prestataire après la suppression, et la facture n'aurait plus
 * ni nom ni adresse. Refus temporaire, levé quand la commande est payée ou annulée à
 * l'échéance (RM-21).
 */
public class CommandeAPayerException extends RefusTraduit {

    public CommandeAPayerException() {
        super("suppression.erreur.commande-a-payer",
                "Suppression refusée : une commande du membre attend son paiement.");
    }
}
