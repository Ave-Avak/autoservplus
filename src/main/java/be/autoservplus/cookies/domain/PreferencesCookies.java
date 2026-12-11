package be.autoservplus.cookies.domain;

import java.util.Optional;

/**
 * État courant du choix d'un visiteur sur les finalités optionnelles de cookies
 * (F25), et format sous lequel ce choix voyage dans le cookie de préférence.
 *
 * <p>Les cookies strictement nécessaires n'apparaissent pas ici : ils ne se
 * refusent pas, donc il n'y a rien à mémoriser à leur sujet. Ce type ne porte que
 * ce sur quoi l'utilisateur a réellement la main.</p>
 *
 * <p><b>Aucune donnée personnelle</b> n'y figure : deux booléens, rien qui designe
 * une personne. C'est ce qui permet au cookie qui la transporte d'être lui-même
 * qualifie de strictement nécessaire : il n'existe que pour ne pas redemander a
 * chaque page un choix déjà exprime, ce qui est le service demande par
 * l'utilisateur lui-même.</p>
 */
public record PreferencesCookies(boolean analytique, boolean marketing) {

    /**
     * Nom du cookie de préférence. Sans préfixe {@code __Host-} : celui-ci imposerait
     * {@code Secure}, que le poste de développement en HTTP simple ne fournit pas.
     */
    public static final String NOM_COOKIE = "preferences_cookies";

    /**
     * Version du <i>format</i> de la valeur, distincte de la version de la politique
     * cookies figée sur la preuve. Une valeur écrite dans un format inconnu est
     * traitée comme une absence de choix : le bandeau reapparait et la question est
     * reposée, plutôt que d'interpréter au jugé une valeur qu'on ne sait pas lire.
     */
    private static final String PREFIXE_FORMAT = "v1-";

    private static final int LONGUEUR_ATTENDUE = PREFIXE_FORMAT.length() + 2;
    private static final char OUI = '1';
    private static final char NON = '0';

    /** Refus de toutes les finalités optionnelles : l'état par défaut, avant tout choix. */
    public static PreferencesCookies refusTotal() {
        return new PreferencesCookies(false, false);
    }

    /** Acceptation de toutes les finalités optionnelles. */
    public static PreferencesCookies acceptationTotale() {
        return new PreferencesCookies(true, true);
    }

    /**
     * Valeur à déposer dans le cookie, par exemple {@code v1-10} pour « mesure
     * d'audience acceptée, marketing refuse ».
     */
    public String versValeurCookie() {
        return PREFIXE_FORMAT + drapeau(analytique) + drapeau(marketing);
    }

    /**
     * Relit la valeur d'un cookie de préférence.
     *
     * <p>Renvoie un résultat vide dès que la valeur ne correspond pas exactement au
     * format attendu : absente, tronquée, écrite dans un format antérieur ou
     * bricolée à la main. Le vide signifie « choix inconnu », ce que l'appelant
     * traduit par l'affichage du bandeau : en cas de doute on redemande, on ne
     * suppose jamais un consentement.</p>
     */
    public static Optional<PreferencesCookies> depuisValeurCookie(String valeur) {
        if (valeur == null || valeur.length() != LONGUEUR_ATTENDUE
                || !valeur.startsWith(PREFIXE_FORMAT)) {
            return Optional.empty();
        }
        Optional<Boolean> analytiqueLu = drapeauLu(valeur.charAt(PREFIXE_FORMAT.length()));
        Optional<Boolean> marketingLu = drapeauLu(valeur.charAt(PREFIXE_FORMAT.length() + 1));
        if (analytiqueLu.isEmpty() || marketingLu.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new PreferencesCookies(analytiqueLu.get(), marketingLu.get()));
    }

    private static char drapeau(boolean accorde) {
        return accorde ? OUI : NON;
    }

    private static Optional<Boolean> drapeauLu(char caractere) {
        return switch (caractere) {
            case OUI -> Optional.of(true);
            case NON -> Optional.of(false);
            default -> Optional.empty();
        };
    }
}
