package be.autoservplus.catalogue.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * Unicité du catalogue violee : nom de service déjà pris (A1), code de prestation
 * ou référence fabricant déjà enregistres.
 *
 * <p>Même patron que les exceptions dédiées du module vente : une cause de refus
 * identifiable porte sa propre classe pour que la couche web la traduise en message
 * i18n cible. {@code champ} nomme le champ de formulaire fautif. Le contrôleur
 * peut ainsi accrocher l'erreur au champ plutôt que d'afficher un message global.</p>
 *
 * <p>Pas de code RM : l'unicité est un invariant technique du dictionnaire de
 * données, aucune règle numérotée du CdC ne la couvre.</p>
 */
public class DoublonCatalogueException extends RegleMetierException {

    private final String champ;
    private final String valeur;

    public DoublonCatalogueException(String champ, String valeur, String message) {
        super(message);
        this.champ = champ;
        this.valeur = valeur;
    }

    public String getChamp() {
        return champ;
    }

    public String getValeur() {
        return valeur;
    }
}
