package be.autoservplus.common.journal;

/**
 * Pile d'appels d'une exception, sans son message.
 *
 * <p>Certains journaux ne doivent rien répéter de ce qu'une exception raconte : le message
 * d'un relais de courriel cite l'adresse qu'il refuse, et la confirmation d'une suppression
 * de compte ne doit pas remettre au journal l'adresse que la suppression vient d'effacer.
 * Y écrire la seule classe de l'exception protégeait la donnée mais ne disait pas où le
 * code avait échoué. Cette copie garde la classe et la pile de l'exception d'origine et de
 * ses causes, et laisse leurs messages derrière elle.</p>
 */
public final class TraceSansMessage extends RuntimeException {

    private TraceSansMessage(Throwable origine, int profondeur) {
        // Le « message » de la copie est la classe d'origine : c'est ce que la ligne de
        // journal affichera en tête de la pile. Ni suppression, ni pile propre à la copie.
        super(origine.getClass().getName(), causeDe(origine, profondeur), false, true);
        setStackTrace(origine.getStackTrace());
    }

    /** Copie de l'exception et de ses causes, classes et piles seulement. */
    public static Throwable de(Throwable origine) {
        return new TraceSansMessage(origine, 0);
    }

    /** Classe de la cause la plus profonde : celle qui dit ce qui a réellement manqué. */
    public static String classeRacine(Throwable erreur) {
        Throwable courante = erreur;
        int profondeur = 0;
        while (courante.getCause() != null && courante.getCause() != courante && profondeur++ < PROFONDEUR_MAXIMALE) {
            courante = courante.getCause();
        }
        return courante.getClass().getSimpleName();
    }

    /** Une chaîne de causes qui boucle ne doit pas faire tourner la journalisation sans fin. */
    private static final int PROFONDEUR_MAXIMALE = 20;

    private static Throwable causeDe(Throwable origine, int profondeur) {
        Throwable cause = origine.getCause();
        if (cause == null || cause == origine || profondeur >= PROFONDEUR_MAXIMALE) {
            return null;
        }
        return new TraceSansMessage(cause, profondeur + 1);
    }
}
