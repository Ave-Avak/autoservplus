package be.autoservplus.vente.service;

import java.util.UUID;

/**
 * Un remboursement accepté par le prestataire a échoué ensuite. Publié une fois, à la transition
 * du paiement vers REMBOURSEMENT_ECHOUE : le garage reçoit une notification qui mène au paiement à
 * rembourser, le client un courriel et une notification.
 */
public record RemboursementNonAboutiEvent(UUID referencePaiement) {
}
