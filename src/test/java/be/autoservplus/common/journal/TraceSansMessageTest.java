package be.autoservplus.common.journal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pile d'une exception, sans son message")
class TraceSansMessageTest {

    private static String imprimee(Throwable erreur) {
        StringWriter sortie = new StringWriter();
        erreur.printStackTrace(new PrintWriter(sortie));
        return sortie.toString();
    }

    @Test
    @DisplayName("garde la classe et la pile de l'exception et de ses causes, laisse leurs messages")
    void classesEtPilesSansMessages() {
        IllegalStateException origine = new IllegalStateException("refus pour marie@exemple.be",
                new IllegalArgumentException("adresse marie@exemple.be invalide"));

        String trace = imprimee(TraceSansMessage.de(origine));

        assertThat(trace)
                .contains("java.lang.IllegalStateException", "java.lang.IllegalArgumentException")
                .contains("TraceSansMessageTest.classesEtPilesSansMessages")
                .doesNotContain("marie@exemple.be", "refus pour", "invalide");
    }

    @Test
    @DisplayName("la pile est celle de l'exception d'origine, pas celle de la copie")
    void pileDOrigine() {
        IllegalStateException origine = new IllegalStateException("peu importe");

        assertThat(TraceSansMessage.de(origine).getStackTrace()).isEqualTo(origine.getStackTrace());
    }

    @Test
    @DisplayName("nomme la classe de la cause la plus profonde")
    void classeRacine() {
        RuntimeException panne = new RuntimeException("appel impossible",
                new IllegalStateException("accès", new SocketTimeoutException("Read timed out")));

        assertThat(TraceSansMessage.classeRacine(panne)).isEqualTo("SocketTimeoutException");
        assertThat(TraceSansMessage.classeRacine(new IllegalStateException("seule")))
                .isEqualTo("IllegalStateException");
    }

    @Test
    @DisplayName("une chaîne de causes qui boucle ne fait pas tourner la copie sans fin")
    void causesEnBoucle() {
        RuntimeException premiere = new RuntimeException("un");
        RuntimeException seconde = new RuntimeException("deux", premiere);
        premiere.initCause(seconde);

        assertThat(imprimee(TraceSansMessage.de(premiere))).contains("java.lang.RuntimeException");
        assertThat(TraceSansMessage.classeRacine(premiere)).isEqualTo("RuntimeException");
    }
}
