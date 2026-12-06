package be.autoservplus.reservation.service;

/**
 * Règles de temps qu'un créneau doit respecter selon qui le choisit.
 *
 * <p>Plages d'ouverture, jours fériés, indisponibilités et postes libres valent pour
 * tous. Le délai minimal, l'horizon et, en mode manuel, le temps laissé au garage pour
 * répondre protègent l'atelier contre une demande du membre. Ils n'ont pas de sens
 * quand c'est le garage qui fixe le créneau : seul compte qu'il soit encore à venir.</p>
 */
public enum ReglesDeCreneau {
    MEMBRE,
    /**
     * Créneau d'une prestation payée en ligne, choisi par le membre au récapitulatif ou après
     * le paiement : délai minimal et horizon, sans le temps de réponse du mode manuel. Le
     * rendez-vous d'une prestation payée est confirmé d'office, aucune réponse du garage n'est
     * attendue (K25) : garder cette marge retirait au client des créneaux pour rien.
     */
    PRESTATION_PAYEE,
    GARAGE
}
