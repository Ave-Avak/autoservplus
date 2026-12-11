package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * F24 : aucune commande sans acceptation des conditions générales de vente.
 * Vérifiée côté serveur : la case cochée du navigateur n'est qu'un confort,
 * un POST forgé sans le paramètre est refusé ici.
 */
public class CgvNonAccepteesException extends RegleMetierException {

    public CgvNonAccepteesException() {
        super("Les conditions generales de vente doivent etre acceptees pour commander.");
    }
}
