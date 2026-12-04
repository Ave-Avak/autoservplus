package be.autoservplus.vente.service;

import java.util.UUID;

/**
 * Un rendez-vous qui exécute des prestations payées en ligne vient d'être fixé, par le
 * membre, par le garage ou au paiement sur le créneau choisi. L'atelier y ouvre le dossier
 * du rendez-vous, dans la même transaction : un rendez-vous fixé a son dossier, et un
 * échec défait les deux.
 *
 * <p>Un événement plutôt qu'un appel : la vente ne dépend pas du service de l'atelier, qui
 * dépend déjà d'elle pour lire ses commandes.</p>
 */
public record RendezVousPayeFixeEvent(UUID referenceRdv) {
}
