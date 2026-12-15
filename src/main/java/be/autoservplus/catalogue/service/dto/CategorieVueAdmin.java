package be.autoservplus.catalogue.service.dto;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;

/**
 * Catégorie vue du back-office, avec le nombre d'articles qui s'y rattachent.
 *
 * @param articles        articles rattachés, inactifs et archivés compris
 * @param articlesActifs  articles actifs, ceux que le site public montre
 */
public record CategorieVueAdmin(
        String code,
        String libelle,
        String libelleNl,
        String libelleEn,
        String description,
        TypeCategorie type,
        Rayon rayon,
        short ordre,
        boolean actif,
        long articles,
        long articlesActifs) {

    public static CategorieVueAdmin de(Categorie categorie, long articles, long articlesActifs) {
        return new CategorieVueAdmin(categorie.getCode(), categorie.getLibelle(), categorie.getLibelleNl(),
                categorie.getLibelleEn(), categorie.getDescription(), categorie.getType(),
                categorie.getRayon().orElse(null), categorie.getOrdre(), categorie.isActif(),
                articles, articlesActifs);
    }

    /** Aucun article ne la référence : elle peut disparaître sans toucher à l'historique. */
    public boolean suppressionPossible() {
        return articles == 0;
    }

    /** Aucun article actif : la désactiver ne retire rien du site public. */
    public boolean desactivationPossible() {
        return actif && articlesActifs == 0;
    }

    /** Libellé connu en néerlandais et en anglais, sinon le site affiche le français. */
    public boolean traduite() {
        return libelleNl != null && libelleEn != null;
    }
}
