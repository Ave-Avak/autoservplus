package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * Contrainte de <b>F13</b> : seule une pièce active peut être ajoutée au panier.
 * Une pièce devenue inactive APRES son ajout reste dans le panier et le
 * récapitulatif la signale, mais on ne peut plus en acquérir davantage.
 *
 * <p>Pas de code RM : la contrainte est portée par la fonctionnalité F13 du CdC,
 * pas par une règle métier numérotée, d'où le constructeur sans code.</p>
 */
public class PieceInactiveException extends RegleMetierException {

    private final String libelle;

    public PieceInactiveException(String libelle) {
        super("La piece « %s » n est plus proposee a la vente.".formatted(libelle));
        this.libelle = libelle;
    }

    public String getLibelle() {
        return libelle;
    }
}
