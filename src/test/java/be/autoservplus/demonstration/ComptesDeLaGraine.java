package be.autoservplus.demonstration;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/**
 * Règles de {@code db/demo/V921}, refaites en Java pour compter ce que la graine doit avoir
 * écrit. Le compte ne lit pas la migration : une règle changée d'un seul côté fait échouer
 * {@code GraineDemonstrationIT}.
 */
final class ComptesDeLaGraine {

    static final int MEMBRES = 95;
    static final String MARQUE = "demo-v921";

    private static final Set<Integer> ANONYMISES = Set.of(12, 27, 44, 61, 78);
    private static final Set<Integer> SUSPENDUS = Set.of(20, 53, 86);
    private static final Set<Integer> EN_ATTENTE = Set.of(93, 94, 95);

    private ComptesDeLaGraine() {
    }

    static String statut(int rang) {
        if (ANONYMISES.contains(rang)) {
            return "SUPPRIME";
        }
        if (SUSPENDUS.contains(rang)) {
            return "SUSPENDU";
        }
        return EN_ATTENTE.contains(rang) ? "EN_ATTENTE_VALIDATION" : "ACTIF";
    }

    static Map<String, Long> statuts() {
        Map<String, Long> statuts = new TreeMap<>();
        rangs().forEach(rang -> statuts.merge(statut(rang), 1L, Long::sum));
        return statuts;
    }

    /** CGV à l'inscription pour tous, deux choix de cookies pour un membre confirmé sur deux. */
    static long consentements() {
        return MEMBRES + 2 * confirmes(rang -> rang % 2 == 1);
    }

    /** Une suspension levée pour un rang pair, une seconde par multiple de 10, la suspension en cours. */
    static long historiqueDesStatuts() {
        return 2 * confirmes(rang -> rang % 2 == 0) + 2 * confirmes(rang -> rang % 10 == 0) + SUSPENDUS.size();
    }

    /**
     * Adresse complétée au profil (quatre champs, plus le téléphone pour un rang pair), puis
     * changements de téléphone, de langue, d'adresse de courriel, et correction du nom.
     */
    static long modificationsDuCompte() {
        IntPredicate adresse = rang -> rang % 3 != 0;
        IntPredicate telephone = adresse.and(rang -> rang % 2 == 0);
        return 4 * confirmes(adresse) + confirmes(telephone)
                + confirmes(telephone.and(rang -> rang % 5 == 0))
                + confirmes(rang -> rang % 11 == 0)
                + confirmes(rang -> rang % 13 == 0)
                + confirmes(rang -> rang % 23 == 0);
    }

    static long evenementsDeSecurite() {
        return confirmes(rang -> rang % 3 == 0) + confirmes(rang -> rang % 6 == 0)
                + confirmes(rang -> rang % 2 == 1) + confirmes(rang -> rang % 7 == 0)
                + confirmes(rang -> rang % 17 == 0) + confirmes(rang -> rang % 4 == 0)
                + confirmes(rang -> rang % 5 == 0);
    }

    /** Comptes dont l'adresse a été confirmée un jour, seuls à avoir vécu après l'inscription. */
    private static long confirmes(IntPredicate regle) {
        return rangs().filter(rang -> !EN_ATTENTE.contains(rang)).filter(regle).count();
    }

    private static IntStream rangs() {
        return IntStream.rangeClosed(1, MEMBRES);
    }
}
