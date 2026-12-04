package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RegleMetierException;

import java.time.LocalDate;

/**
 * Le créneau choisi au récapitulatif pour un véhicule ne peut pas être gardé : il est sorti
 * de la fenêtre d'exécution, ou il n'est plus libre (V89_7). La commande n'est pas conclue,
 * le membre revient au récapitulatif et choisit une autre date.
 *
 * <p>Hors fenêtre, c'est presque toujours la case de l'article VI.53 décochée après le
 * choix : sans elle, le premier rendez-vous possible recule après le délai de rétractation.
 * Le message dit alors à partir de quel jour choisir. Le message se compose à l'écran, qui
 * formate la date dans la langue du membre.</p>
 */
public class CreneauChoisiRefuseException extends RegleMetierException {

    private final String vehicule;
    /** Premier jour de la fenêtre pour un créneau hors fenêtre, nul pour un créneau pris. */
    private final LocalDate aPartirDu;

    public CreneauChoisiRefuseException(String vehicule, LocalDate aPartirDu) {
        super("Le créneau choisi pour " + vehicule + " ne peut pas être gardé.");
        this.vehicule = vehicule;
        this.aPartirDu = aPartirDu;
    }

    public String getVehicule() { return vehicule; }
    public LocalDate getAPartirDu() { return aPartirDu; }
    public boolean horsFenetre() { return aPartirDu != null; }
}
