package be.autoservplus.common.exception;

/**
 * Refus métier qui porte lui-même la clé i18n de son message d'écran.
 *
 * <p><b>Le besoin auquel il répond.</b> {@link RegleMetierException} exige que
 * {@link #getMessage()} soit une <b>phrase affichable</b> : c'est elle qui part aux
 * journaux et que lit tout appelant non web. Mais l'écran, lui, doit suivre la langue
 * de session (F6), donc afficher une clé traduite. Deux besoins, deux porteurs : la
 * phrase dans le message, la clé ici.</p>
 *
 * <p><b>Ce qu'il remplace.</b> Le projet a un temps détourné le <i>code de règle</i> en
 * clé de traduction, ce qui a produit des pseudo-codes {@code RM-} qu'aucune exigence
 * du cahier des charges ne définissait. Le Javadoc de {@link RegleMetierException}
 * l'interdit explicitement. Un code de traçabilité et une clé de traduction se
 * ressemblent, ce sont deux chaînes courtes qui servent à router, et c'est exactement
 * pourquoi ils se confondaient. Les séparer par le <b>type</b> plutôt que par la
 * discipline est ce qui empêche la confusion de revenir.</p>
 *
 * <p>Corollaire pratique : le contrôleur traduit la clé que le refus porte, au lieu de
 * tenir une table de correspondance qu'un refus ajouté plus tard obligerait à
 * compléter, oubli qu'aucun test ne signalerait, le repli étant silencieux.</p>
 */
public class RefusTraduit extends RegleMetierException {

    private final transient String cleMessage;

    private final transient Object[] arguments;

    /**
     * @param cleMessage clé i18n du texte à afficher
     * @param message    phrase française affichable sans retouche, pour les journaux
     *                   et les appelants non web
     */
    public RefusTraduit(String cleMessage, String message) {
        super(message);
        this.cleMessage = cleMessage;
        this.arguments = null;
    }

    /**
     * Refus qui porte AUSSI le code d'une règle du cahier des charges : la clé sert
     * l'écran, le code la traçabilité, deux rôles, deux champs, comme ci-dessus.
     */
    public RefusTraduit(String codeRegle, String cleMessage, String message) {
        this(codeRegle, cleMessage, null, message);
    }

    /**
     * Refus dont le message d'écran attend des valeurs, un délai ou une limite. Le
     * tableau est explicite, et non variable : avec trois chaînes, un constructeur à
     * arguments variables se confondrait avec celui qui porte un code de règle.
     *
     * @param codeRegle code d'une règle du cahier des charges, ou {@code null}
     * @param arguments valeurs du message, dans l'ordre de ses {@code {0}}, {@code {1}}
     */
    public RefusTraduit(String codeRegle, String cleMessage, Object[] arguments, String message) {
        super(codeRegle, message);
        this.cleMessage = cleMessage;
        this.arguments = arguments == null ? null : arguments.clone();
    }

    public String getCleMessage() {
        return cleMessage;
    }

    /** Valeurs du message, ou {@code null} quand il n'en attend aucune. */
    public Object[] getArguments() {
        return arguments == null ? null : arguments.clone();
    }
}
