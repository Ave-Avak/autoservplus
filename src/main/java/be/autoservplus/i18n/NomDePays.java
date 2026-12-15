package be.autoservplus.i18n;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Nom d'un pays dans la langue d'un document.
 *
 * <p>Le pays d'un client est un texte libre, saisi dans la langue de son écran et figé
 * tel quel sur ses factures : « Belgique » le plus souvent. Imprimé sans traduction, il
 * sortait en français au milieu d'une facture rédigée en néerlandais. Le nom saisi est
 * donc reconnu parmi les noms de pays des trois langues du site, puis rendu dans la langue
 * du document. Ce qui est enregistré ne change pas : seule l'impression traduit.</p>
 *
 * <p>Un texte qui n'est le nom d'aucun pays, une faute de frappe ou le marqueur d'un
 * compte effacé, s'imprime comme il a été saisi. Une liste fermée de pays à la saisie
 * aurait évité la reconnaissance, mais elle aurait changé le profil et les valeurs déjà
 * enregistrées, pour un champ qui vaut « Belgique » dans presque tous les comptes.</p>
 */
public final class NomDePays {

    private static final List<Locale> LANGUES_DU_SITE =
            List.of(Locale.FRENCH, Locale.forLanguageTag("nl"), Locale.ENGLISH);

    /** Code ISO du pays par nom, sans accents ni majuscules, dans les trois langues. */
    private static final Map<String, String> CODES = codesParNom();

    private NomDePays() {
    }

    /**
     * @param saisi  nom du pays tel qu'il est enregistré, ou {@code null}
     * @param langue langue du document
     * @return le nom du pays dans cette langue, ou le texte saisi s'il n'est pas reconnu
     */
    public static String dans(String saisi, Locale langue) {
        if (saisi == null) {
            return null;
        }
        String code = CODES.get(cle(saisi));
        return code == null ? saisi : new Locale.Builder().setRegion(code).build().getDisplayCountry(langue);
    }

    private static Map<String, String> codesParNom() {
        Map<String, String> codes = new HashMap<>();
        for (String code : Locale.getISOCountries()) {
            Locale pays = new Locale.Builder().setRegion(code).build();
            for (Locale langue : LANGUES_DU_SITE) {
                // Le premier nom enregistré garde sa place : deux pays ne partagent pas de nom.
                codes.putIfAbsent(cle(pays.getDisplayCountry(langue)), code);
            }
        }
        return Map.copyOf(codes);
    }

    /** « België », « Belgie » et « BELGIË » désignent le même pays. */
    private static String cle(String nom) {
        return Normalizer.normalize(nom.strip(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }
}
