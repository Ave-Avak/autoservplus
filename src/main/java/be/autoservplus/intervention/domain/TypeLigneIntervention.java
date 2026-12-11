package be.autoservplus.intervention.domain;

/**
 * Nature d'une ligne d'intervention : soit main d'œuvre (une prestation du
 * catalogue), soit une pièce détachée. Le type est déduit du champ non-null
 * côté entité ({@code prestation} ou {@code piece}), la table impose l'un ou
 * l'autre via un CHECK.
 */
public enum TypeLigneIntervention {
    MAIN_OEUVRE,
    PIECE
}
