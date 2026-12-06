package be.autoservplus.vente.service;

import java.util.UUID;

/**
 * Nouvelle commande refusée : le client en a déjà une qui attend son paiement, et elle ne peut
 * pas être annulée. Une seule commande attend son paiement par client.
 *
 * <p>Deux raisons : un paiement est ouvert chez le prestataire, et un paiement commencé n'est
 * jamais coupé. Ou le prestataire ne répond pas, et l'état de ce paiement est inconnu. Le
 * panier est laissé intact, le client reprend le paiement de l'ancienne commande ou réessaie.</p>
 */
public class CommandeEnAttenteException extends RuntimeException {

    private final String numero;
    private final UUID reference;
    private final boolean prestataireInjoignable;

    public CommandeEnAttenteException(String numero, UUID reference, boolean prestataireInjoignable) {
        super("La commande " + numero + " attend encore son paiement"
                + (prestataireInjoignable ? ", prestataire injoignable." : ", paiement ouvert."));
        this.numero = numero;
        this.reference = reference;
        this.prestataireInjoignable = prestataireInjoignable;
    }

    public String getNumero() { return numero; }
    public UUID getReference() { return reference; }
    public boolean isPrestataireInjoignable() { return prestataireInjoignable; }
}
