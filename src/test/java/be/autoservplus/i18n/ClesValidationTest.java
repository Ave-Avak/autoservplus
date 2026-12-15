package be.autoservplus.i18n;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Toute clé citée par une annotation de validation existe dans les <b>trois</b>
 * langues.
 *
 * <h2>Le défaut que ce test aurait empêché</h2>
 *
 * <p>Huit clés {@code validation.*} étaient citées par {@code InscriptionForm} et
 * {@code Vehicule} sans figurer dans aucun fichier de messages. Une clé introuvable
 * n'est pas une erreur au sens de Bean Validation : le message est rendu <b>tel
 * quel</b>. Le formulaire public d'inscription affichait donc
 * {@code {validation.email.format}} à l'utilisateur, constaté en soumettant le
 * formulaire sur une application démarrée, pas déduit.</p>
 *
 * <p>Le défaut avait survécu parce que <b>rien ne le regardait</b> : aucun test ne
 * couvrait ces messages, et une clé manquante ne casse ni la compilation, ni le
 * démarrage, ni le rendu. Elle ne se voit qu'à l'écran, au moment où un visiteur se
 * trompe de saisie.</p>
 *
 * <h2>Pourquoi balayer les annotations plutôt que vérifier une liste</h2>
 *
 * <p>Une liste de clés écrite à la main dans un test vieillit comme le reste : elle
 * ne dit rien de la clé ajoutée demain. Ce test lit les <b>sources</b>, en extrait
 * les clés réellement citées, et échoue sur la première qui n'est pas traduite. Même
 * patron que {@code SchemaIT.listeDesTracesExhaustive} et
 * {@code GabaritsAccessiblesTest} : ce qui protège n'est pas la déclaration, c'est le
 * test qui échoue quand elle cesse d'être vraie.</p>
 */
@DisplayName("Cles de validation traduites")
class ClesValidationTest {

    private static final Path SOURCES = Path.of("src/main/java");
    private static final Path I18N = Path.of("src/main/resources/i18n");

    /**
     * Ne retient que l'attribut {@code message} d'une annotation, et seulement quand
     * sa valeur est <b>entièrement</b> une clé entre accolades. Bean Validation ne
     * résout que cette forme-là. Un message littéral ne concerne pas ce test.
     */
    private static final Pattern MESSAGE = Pattern.compile("message\\s*=\\s*\"\\{([^}]+)}\"");

    @Test
    @DisplayName("chaque clé citée par une annotation existe en FR, NL et EN")
    void toutesLesClesSontTraduites() throws IOException {
        Set<String> citees = clesCitees();
        // Garde-fou du garde-fou : si l'extraction ne trouve plus rien, le test
        // passerait au vert en ne vérifiant rien. Le projet en cite une vingtaine.
        assertThat(citees)
                .as("Aucune clé extraite : l'extraction des annotations ne fonctionne plus")
                .hasSizeGreaterThan(10);

        List<String> manquantes = new ArrayList<>();
        for (String fichier : List.of("messages.properties", "messages_nl.properties",
                "messages_en.properties")) {
            Properties traductions = charger(I18N.resolve(fichier));
            citees.stream()
                    .filter(cle -> !traductions.containsKey(cle))
                    .forEach(cle -> manquantes.add(fichier + " : " + cle));
        }

        assertThat(manquantes)
                .as("Ces clés sont citées par une annotation de validation mais ne sont "
                        + "traduites nulle part. Bean Validation rendrait la clé telle "
                        + "quelle, accolades comprises, à l'utilisateur.")
                .isEmpty();
    }

    private static Set<String> clesCitees() throws IOException {
        Set<String> cles = new LinkedHashSet<>();
        try (Stream<Path> fichiers = Files.walk(SOURCES)) {
            fichiers.filter(chemin -> chemin.toString().endsWith(".java"))
                    .forEach(chemin -> {
                        Matcher trouve = MESSAGE.matcher(lire(chemin));
                        while (trouve.find()) {
                            cles.add(trouve.group(1));
                        }
                    });
        }
        return cles;
    }

    private static String lire(Path chemin) {
        try {
            return Files.readString(chemin, StandardCharsets.UTF_8);
        } catch (IOException echec) {
            throw new UncheckedIOException(echec);
        }
    }

    /**
     * Lecture en <b>UTF-8</b> et non par {@code Properties.load(InputStream)}, qui
     * suppose ISO-8859-1 : les valeurs accentuées seraient illisibles. Seules les clés
     * comptent ici, mais lire faux pour n'en regarder qu'une moitié serait un piège
     * posé pour le prochain.
     */
    private static Properties charger(Path fichier) throws IOException {
        Properties proprietes = new Properties();
        try (var lecteur = Files.newBufferedReader(fichier, StandardCharsets.UTF_8)) {
            proprietes.load(lecteur);
        }
        return proprietes;
    }
}
