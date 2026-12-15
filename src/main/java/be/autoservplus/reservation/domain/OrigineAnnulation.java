package be.autoservplus.reservation.domain;

/**
 * Qui a annulé un rendez-vous (V1002). Le tableau de bord partage les annulations entre le client
 * et le garage, et l'agenda dit l'auteur : jusqu'ici la présence d'un motif en tenait lieu, ce qui
 * rangeait au garage toute annulation motivée, même venue du client.
 */
public enum OrigineAnnulation {
    /** Le client a annulé, dans le délai que l'atelier permet (RM-11). */
    MEMBRE,
    /** Le garage a annulé, avec un motif, ou avec la rétractation ou l'annulation d'une commande. */
    GARAGE,
    /** Le client a supprimé son compte : ses rendez-vous à venir tombent avec lui (F23). */
    SUPPRESSION_COMPTE
}
