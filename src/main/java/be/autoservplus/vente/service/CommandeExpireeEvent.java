package be.autoservplus.vente.service;

import java.util.UUID;

/**
 * Une commande vient d'être annulée faute de paiement à l'échéance (RM-21). Publié par
 * {@link ExpirationCommandesJob} dans la transaction de l'annulation : le membre en est
 * prévenu après la validation, comme pour {@link CommandePayeeEvent}. Sans cet avis, un
 * membre qui a quitté la page de paiement n'apprenait l'annulation qu'en revenant sur le
 * site.
 */
public record CommandeExpireeEvent(UUID referenceCommande) {
}
