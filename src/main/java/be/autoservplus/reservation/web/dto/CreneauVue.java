package be.autoservplus.reservation.web.dto;

/**
 * Heure de départ présentée au membre. La valeur est l'instant ISO renvoye par le
 * formulaire. Le libellé est en heure locale du garage.
 */
public record CreneauVue(String valeur, String libelle, int postesLibres) {
}