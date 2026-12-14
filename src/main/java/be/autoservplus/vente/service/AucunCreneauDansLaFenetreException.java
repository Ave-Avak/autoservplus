package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RegleMetierException;

import java.time.LocalDate;

/**
 * Aucun créneau assez long pour les prestations d'un véhicule n'est libre dans la fenêtre
 * d'exécution annoncée (F14, CDE, art. VI.45, § 1er, 7°). La commande n'est pas conclue :
 * le garage ne prend pas un paiement pour un engagement qu'il ne peut pas tenir. Le
 * récapitulatif propose deux sorties, scinder le panier ou écrire au garage.
 *
 * <p>Le message se compose à l'écran, qui formate la date dans la langue du membre.</p>
 */
public class AucunCreneauDansLaFenetreException extends RegleMetierException {

    private final String vehicule;
    private final LocalDate auPlusTard;

    public AucunCreneauDansLaFenetreException(String vehicule, LocalDate auPlusTard) {
        super("Aucun créneau libre pour les prestations de " + vehicule + " d'ici le " + auPlusTard + ".");
        this.vehicule = vehicule;
        this.auPlusTard = auPlusTard;
    }

    public String getVehicule() { return vehicule; }
    public LocalDate getAuPlusTard() { return auPlusTard; }
}
