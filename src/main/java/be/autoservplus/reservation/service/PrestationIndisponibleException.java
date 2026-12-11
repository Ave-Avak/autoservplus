package be.autoservplus.reservation.service;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Contrainte de la réservation (F16) : une prestation désactivée ne se reserve
 * plus, pendant de la contrainte F13 côté panier. Anciennement étiquetée RM-28 à
 * tort : cette règle ne couvre que le masquage catalogue et la conservation dans
 * l'historique, pas le refus de réservation. Pas de code RM, donc pas de préfixe
 * dans le message montré au membre.
 */
public class PrestationIndisponibleException extends RefusTraduit {

    public PrestationIndisponibleException(String libelle) {
        super(null, "rdv.erreur.prestation-indisponible", new Object[]{libelle},
                "La prestation %s n'est plus proposée.".formatted(libelle));
    }
}
