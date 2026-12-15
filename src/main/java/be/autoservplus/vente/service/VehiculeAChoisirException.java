package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Une prestation du panier n'a pas de véhicule (V84) : aucun, ou un véhicule retiré du parc
 * depuis l'ajout. Refusée à la conclusion, car la fenêtre d'exécution annoncée et le
 * rendez-vous se décident véhicule par véhicule.
 */
public class VehiculeAChoisirException extends RefusTraduit {

    public VehiculeAChoisirException(String libelle) {
        super(null, "commande.erreur.vehicule-a-choisir", new Object[]{libelle},
                "Choisissez le véhicule de la prestation " + libelle + " dans le panier.");
    }
}
