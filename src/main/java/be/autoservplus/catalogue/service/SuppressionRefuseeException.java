package be.autoservplus.catalogue.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * <b>RM-29</b> : la suppression définitive d'un élément du catalogue est refusée
 * car un historique (réservation, panier, commande, intervention) le référence
 * encore. Seule la désactivation (RM-28) est alors permise : l'élément disparaît
 * du catalogue public mais reste lisible depuis les documents qui le citent.
 */
public class SuppressionRefuseeException extends RegleMetierException {

    private final long nombreReferences;

    public SuppressionRefuseeException(String libelle, long nombreReferences) {
        super("RM-29", "« %s » est reference par %d ligne(s) d historique : seule la desactivation est permise."
                .formatted(libelle, nombreReferences));
        this.nombreReferences = nombreReferences;
    }

    public long getNombreReferences() {
        return nombreReferences;
    }
}
