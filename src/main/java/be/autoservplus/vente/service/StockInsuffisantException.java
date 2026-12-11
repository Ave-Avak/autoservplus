package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * L'ajout ou la modification demandée dépasse le stock physique de la pièce (F13).
 *
 * <p>Porte la quantité encore disponible pour que la couche web puisse la restituer
 * au membre : « stock insuffisant » seul n'est pas actionnable, « il en reste 2 »
 * l'est. Pas de code RM : le refus sur stock est une exigence de F13, pas une règle
 * numérotée du CdC (le constructeur sans code existe pour ce cas).</p>
 *
 * <p>Le contrôle porte sur le stock <b>physique</b> de la pièce : la réservation
 * virtuelle de 30 minutes (RM-21) est documentée comme évolution V2 et rien n'est
 * décrémenté à l'ajout au panier.</p>
 */
public class StockInsuffisantException extends RegleMetierException {

    private final String libelle;
    private final int quantiteDisponible;

    public StockInsuffisantException(String libelle, int quantiteDemandee, int quantiteDisponible) {
        super("Stock insuffisant pour « %s » : %d demandee(s), %d disponible(s)."
                .formatted(libelle, quantiteDemandee, quantiteDisponible));
        this.libelle = libelle;
        this.quantiteDisponible = quantiteDisponible;
    }

    public String getLibelle() {
        return libelle;
    }

    public int getQuantiteDisponible() {
        return quantiteDisponible;
    }
}
