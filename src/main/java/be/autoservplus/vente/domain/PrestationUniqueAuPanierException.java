package be.autoservplus.vente.domain;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Une prestation se fait sur un véhicule, au rendez-vous que le membre choisit après le
 * paiement : sa ligne vaut toujours une unité, et elle ne figure qu'une fois au panier. Deux
 * vidanges pour deux véhicules feraient deux rendez-vous, qu'une quantité ne sait pas porter,
 * et une même prestation deux fois au même rendez-vous est refusée par {@code uq_rdv_service}.
 */
public class PrestationUniqueAuPanierException extends RefusTraduit {

    private PrestationUniqueAuPanierException(String cle, String message) {
        super(cle, message);
    }

    public static PrestationUniqueAuPanierException dejaAuPanier(String libelle) {
        return new PrestationUniqueAuPanierException("panier.erreur.prestation-deja-au-panier",
                "La prestation " + libelle + " est déjà dans le panier.");
    }

    public static PrestationUniqueAuPanierException quantite() {
        return new PrestationUniqueAuPanierException("panier.erreur.prestation-quantite",
                "Une prestation se commande à l'unité.");
    }
}
