package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Suppression du compte refusée : un dossier d'atelier du membre n'est ni terminé ni annulé. Ses
 * données servent encore à exécuter le contrat (RGPD, art. 6.1.b), l'effacement n'est pas dû
 * tant qu'elles sont nécessaires (art. 17.1.a). Refus temporaire, levé par le garage.
 */
public class DossierOuvertException extends RefusTraduit {

    public DossierOuvertException() {
        super("suppression.erreur.dossier-ouvert",
                "Suppression refusée : une intervention du membre est en cours.");
    }
}
