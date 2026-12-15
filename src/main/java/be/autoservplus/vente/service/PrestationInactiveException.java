package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * Levée à l'ajout au panier d'une prestation retirée du catalogue (F12).
 *
 * <p>Miroir exact de {@link PieceInactiveException} et de la même règle RM-28 : on ne
 * vend pas ce qui n'est plus propose. La désactivation d'une prestation (patron
 * RM-29) doit donc valoir aussi pour le panier, pas seulement pour la fiche publique.</p>
 */
public class PrestationInactiveException extends RegleMetierException {

    public PrestationInactiveException(String libelle) {
        super("RM-28", "La prestation « %s » n'est plus proposée.".formatted(libelle));
    }
}
