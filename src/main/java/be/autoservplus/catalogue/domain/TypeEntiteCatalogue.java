package be.autoservplus.catalogue.domain;

/**
 * Nature de l'élément du catalogue vise par une ligne d'historique de modification.
 *
 * <p>Discriminant de la colonne polymorphe {@code entite_id} de
 * {@link HistoriqueModificationCatalogue} : le catalogue n'a que deux sortes
 * d'éléments modifiables, une prestation (table {@code service}) ou une pièce.
 * La contrainte {@code ck_histo_catalogue_type} en base porte la même liste fermée.</p>
 */
public enum TypeEntiteCatalogue {
    PRESTATION,
    PIECE
}
