package be.autoservplus.retractation.service;

/**
 * Le contrôle automatique refuse la demande de rétractation (F30, RM-23).
 *
 * <p>Porte le {@link MotifRefusRetractation} plutôt qu'un texte : le message
 * utilisateur est fabriqué par la couche web, dans la langue de la session. Même
 * patron que {@code StockInsuffisantException} et {@code PieceInactiveException} du
 * module vente, dont les écrans sont déjà entièrement traduits.</p>
 */
public class RetractationImpossibleException extends RuntimeException {

    private final MotifRefusRetractation motif;

    public RetractationImpossibleException(MotifRefusRetractation motif) {
        super("Retractation impossible : " + motif);
        this.motif = motif;
    }

    public MotifRefusRetractation getMotif() {
        return motif;
    }
}
