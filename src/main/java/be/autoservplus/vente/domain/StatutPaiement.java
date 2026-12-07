package be.autoservplus.vente.domain;

/**
 * Cycle de vie d'un paiement, aligné sur le CHECK {@code ck_paiement_statut} (V4)
 * et sur le dictionnaire : projection des statuts Mollie, open (INITIE),
 * pending (EN_COURS), paid (REUSSI), failed/canceled (ECHOUE), expired (EXPIRE),
 * refunded (REMBOURSE, exercé par la rétractation F30). REMBOURSEMENT_ECHOUE (V1003) n'est pas
 * une projection d'un statut de paiement Mollie : c'est un remboursement accepté qui a échoué
 * ensuite, lu dans la liste des remboursements du paiement.
 */
public enum StatutPaiement {
    INITIE,
    EN_COURS,
    REUSSI,
    ECHOUE,
    EXPIRE,
    REMBOURSE,
    REMBOURSEMENT_ECHOUE;

    /**
     * INITIE peut passer partout (un webhook « paid » peut arriver sans que
     * pending ait été vu). EN_COURS se résout en REUSSI, ECHOUE ou EXPIRE.
     * ECHOUE et EXPIRE sont terminaux : un re-essai est un NOUVEAU paiement, la
     * commande restant EN_ATTENTE_PAIEMENT pendant son délai.
     *
     * <p>REUSSI n'admet qu'une suite, REMBOURSE (F30). Ce n'est pas un retour en
     * arrière : l'encaissement a bien eu lieu et reste au dossier, la facture qui
     * l'atteste est immuable, et c'est un second mouvement (un Refund chez le
     * prestataire, une note de crédit dans les livres) qui le contre-passe. Le
     * statut suit ce second mouvement plutôt que d'effacer le premier, et REMBOURSE
     * est à son tour terminal : on ne rembourse pas deux fois.</p>
     *
     * <p>Une exception, et une seule : un remboursement accepté par le prestataire peut échouer
     * ensuite (compte du client clôturé). L'argent revient au garage, le paiement passe
     * REMBOURSEMENT_ECHOUE, et n'en sort que remboursé par virement (V1003).</p>
     */
    public boolean peutPasserA(StatutPaiement cible) {
        return switch (this) {
            case INITIE   -> cible == EN_COURS || cible == REUSSI
                             || cible == ECHOUE || cible == EXPIRE;
            case EN_COURS -> cible == REUSSI || cible == ECHOUE || cible == EXPIRE;
            case REUSSI   -> cible == REMBOURSE;
            case REMBOURSE -> cible == REMBOURSEMENT_ECHOUE;
            case REMBOURSEMENT_ECHOUE -> cible == REMBOURSE;
            case ECHOUE, EXPIRE -> false;
        };
    }
}
