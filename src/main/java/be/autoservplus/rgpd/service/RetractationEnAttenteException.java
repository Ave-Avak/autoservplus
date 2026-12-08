package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Suppression du compte refusée : une demande de rétractation du membre n'est pas traitée. Le
 * garage doit l'informer de sa réponse et, s'il y a lieu, le rembourser dans les quatorze jours
 * (CDE, art. VI.50) : sans compte, ni la décision ni le remboursement n'auraient de destinataire
 * (AUD-35). Refus temporaire, levé par le garage.
 */
public class RetractationEnAttenteException extends RefusTraduit {

    public RetractationEnAttenteException() {
        super("suppression.erreur.retractation-en-attente",
                "Suppression refusée : une demande de rétractation du membre n'est pas traitée.");
    }
}
