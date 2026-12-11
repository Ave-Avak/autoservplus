package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RegleMetierException;

import java.time.Duration;

/**
 * Un export a déjà été produit pour ce membre dans les vingt-quatre heures (F22).
 *
 * <p>L'article 12.5 du RGPD autorise le responsable à refuser une demande
 * <i>manifestement infondee ou excessive, notamment en raison de son caractère
 * répétitif</i>. La limite protège aussi la plateforme : chaque export lit
 * l'integralite du dossier d'un membre, un rafraîchissement en boucle serait un
 * levier d'épuisement de ressources bon marché.
 *
 * <p>Porte le temps restant à attendre pour que la couche web puisse le restituer :
 * un refus sans échéance n'est pas actionnable, même raisonnement que la quantité
 * disponible de {@code StockInsuffisantException}.
 *
 * <p>Pas de code RM : la limite vient de F22, pas d'une règle numérotée du CdC.
 */
public class ExportTropRecentException extends RegleMetierException {

    private final Duration attenteRestante;

    public ExportTropRecentException(Duration attenteRestante) {
        super("Un export a deja ete produit dans les 24 dernieres heures : encore %d minute(s) a attendre."
                .formatted(attenteRestante.toMinutes()));
        this.attenteRestante = attenteRestante;
    }

    public Duration getAttenteRestante() {
        return attenteRestante;
    }
}
