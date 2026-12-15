package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Suppression du compte refusée : une prestation payée en ligne n'est ni exécutée ni
 * remboursée. Effacer le compte ôterait au membre le moyen de la planifier ou d'en obtenir
 * le remboursement, alors que le contrat est en cours d'exécution (RGPD, art. 17, § 1er,
 * a). Le refus dit pourquoi et comment en sortir (art. 12, § 4).
 */
public class PrestationPayeeNonExecuteeException extends RefusTraduit {

    public PrestationPayeeNonExecuteeException() {
        super("suppression.erreur.prestation-payee",
                "Suppression refusée : une prestation payée en ligne n'est ni exécutée ni remboursée.");
    }
}
