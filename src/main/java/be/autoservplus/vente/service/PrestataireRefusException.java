package be.autoservplus.vente.service;

/**
 * Le prestataire de paiement a répondu, et refusé la demande (réponse 4xx) : clé, profil,
 * montant ou état du paiement qu'il n'admet pas. Fille de {@link PrestataireIndisponibleException}
 * pour que chaque traitement de panne reste valable, distincte pour ce qu'on en dit : une panne
 * invite à réessayer, un refus ne changera pas si l'on réessaie (AUD-120). Comme sa mère, son
 * message n'est jamais affiché : il porte l'opération et le statut HTTP, jamais le corps.
 */
public class PrestataireRefusException extends PrestataireIndisponibleException {

    public PrestataireRefusException(String message, Throwable cause) {
        super(message, cause);
    }

    public PrestataireRefusException(String message) {
        super(message);
    }
}
