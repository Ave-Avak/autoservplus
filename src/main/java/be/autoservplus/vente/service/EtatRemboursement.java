package be.autoservplus.vente.service;

/**
 * Un remboursement tel que le prestataire le rapporte, relu à la notification du paiement.
 *
 * @param referencePrestataire identifiant du remboursement chez le prestataire
 */
public record EtatRemboursement(String referencePrestataire, Statut statut) {

    /**
     * Projection des statuts d'un Refund Mollie (docs.mollie.com/docs/refunds) : queued, pending
     * et processing sont EN_COURS, refunded est EFFECTUE, failed est ECHOUE et canceled ANNULE.
     */
    public enum Statut {
        EN_COURS,
        EFFECTUE,
        ECHOUE,
        ANNULE;

        /** Le client ne recevra pas cet argent : le garage doit le rembourser autrement. */
        public boolean nAboutiraPas() {
            return this == ECHOUE || this == ANNULE;
        }
    }
}
