package be.autoservplus.common.exception;

/**
 * Levée lorsqu'une règle métier du cahier des charges est violée.
 *
 * <p><b>Le code de règle ne fait pas partie du message.</b> Il l'a longtemps fait :
 * le constructeur composait {@code "[RM-01] L adresse est obligatoire."}, et ce
 * préfixe ressortait tel quel à l'écran, partout où un contrôleur remonte
 * {@code getMessage()} en message flash. Le membre lisait « [RM-02] » sans que cela
 * lui apprenne rien : un code de traçabilité interne s'adresse à l'équipe, pas au
 * client du garage.</p>
 *
 * <p>Les deux besoins sont donc séparés plutôt qu'opposés :</p>
 * <ul>
 *   <li>{@link #getMessage()} rend la <b>phrase destinée à l'utilisateur</b>, seule,
 *       affichable sans retouche.</li>
 *   <li>{@link #getCodeRegle()} rend le <b>code de traçabilité</b>, pour le routage
 *       applicatif et les tests. C'est déjà ainsi que {@code RdvController} choisit
 *       le champ de formulaire à annoter.</li>
 *   <li>{@link #toString()} accole le code, de sorte que journaux et traces de pile
 *       le portent encore. La traçabilité n'est pas perdue, elle est déplacée là où
 *       elle sert.</li>
 * </ul>
 */
public class RegleMetierException extends RuntimeException {

    private final String codeRegle;

    /**
     * @param codeRegle code CdC (RM-01, RM-30...), conserve pour la traçabilité
     * @param message   phrase destinée à l'utilisateur, <b>sans</b> code ni préfixe
     */
    public RegleMetierException(String codeRegle, String message) {
        super(message);
        this.codeRegle = codeRegle;
    }

    /**
     * Pour une règle métier sans code RM dans le CdC (ex. gardes temporelles
     * de marquage). Le message doit se suffire à lui-même. Ne pas fabriquer un
     * pseudo-code : la traçabilité RM = exigence CdC ne doit pas être polluee.
     */
    public RegleMetierException(String message) {
        super(message);
        this.codeRegle = null;
    }

    public String getCodeRegle() {
        return codeRegle;
    }

    /**
     * Porte le code dans les journaux et les traces de pile, jamais à l'écran :
     * aucun gabarit n'affiche {@code toString()}, tous passent par
     * {@code getMessage()}.
     */
    @Override
    public String toString() {
        return codeRegle == null
                ? super.toString()
                : "%s [%s]: %s".formatted(getClass().getName(), codeRegle, getMessage());
    }
}
