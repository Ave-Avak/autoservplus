package be.autoservplus.retractation.domain;

/** Qui a voulu l'annulation d'une commande payée (V88). */
public enum OrigineAnnulation {

    /** Le membre exerce son droit de rétractation : le garage valide ou refuse. */
    MEMBRE,

    /** Le garage annule lui-même et rembourse : validée d'emblée, toujours motivée. */
    GARAGE
}
