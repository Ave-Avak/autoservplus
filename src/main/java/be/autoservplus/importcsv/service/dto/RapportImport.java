package be.autoservplus.importcsv.service.dto;

import java.util.List;

/**
 * Bilan d'un import de catalogue (BL-2).
 *
 * <p><b>Les trois compteurs sont rendus séparément</b>, et non fondus en un « n lignes
 * traitées » : le garage doit distinguer ce qui a été crée de ce qui a été mis à jour :
 * un import qui ne crée rien alors qu'on l'attendait signale une colonne de code mal
 * remplie, ce qu'un total unique masquerait.</p>
 *
 * @param erreurs une ligne par problème, numéro de ligne du fichier compris
 */
public record RapportImport(int crees, int misAJour, List<LigneEnErreur> erreurs) {

    public int total() {
        return crees + misAJour + erreurs.size();
    }

    public boolean sansErreur() {
        return erreurs.isEmpty();
    }

    /**
     * @param ligne numéro de la ligne dans le FICHIER, en-tête comprise, pour que le
     *              garage la retrouve dans son tableur sans avoir à recompter
     */
    public record LigneEnErreur(int ligne, String motif) {
    }
}
