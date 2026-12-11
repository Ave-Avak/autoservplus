package be.autoservplus.common.exception;

/**
 * Conflit de verrouillage optimiste lors d'une transition concurrente : deux
 * administrateurs ont agi sur la même ressource entre le chargement et le flush,
 * la seconde écriture voit une version obsolete.
 *
 * <p>Distincte de {@link RegleMetierException} : ce n'est pas une règle du cahier
 * des charges qui est violée, mais un conflit technique. Pas de code {@code RM-XX}.
 * L'appelant doit inviter l'utilisateur à recharger la page.</p>
 */
public class ConflitConcurrenceException extends RuntimeException {

    public ConflitConcurrenceException(String message) {
        super(message);
    }
}
