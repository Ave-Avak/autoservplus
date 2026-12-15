package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * Le prix ou le taux d'une ligne du panier a changé au catalogue entre l'affichage du
 * récapitulatif et la validation. La commande n'est pas conclue : le membre revient au
 * récapitulatif, qui lui dit le nouveau prix, et valide de nouveau. Il ne paie jamais un prix
 * qu'il n'a pas vu (CDE, art. VI.45).
 */
public class PrixModifieException extends RegleMetierException {

    public PrixModifieException() {
        super("Un prix du panier a changé au catalogue depuis l'affichage du récapitulatif.");
    }
}
