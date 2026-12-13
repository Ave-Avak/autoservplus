package be.autoservplus.i18n;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Un message électronique porte un seul nom par langue : « courriel » en français,
 * « email » en anglais. La page qui renvoie le lien de vérification écrivait « e-mail »,
 * seule de tout le site.
 */
@DisplayName("Terminologie du courriel")
class TerminologieDuCourrielTest {

    private static final Path I18N = Path.of("src", "main", "resources", "i18n");

    private static List<String> lignes(String fichier) throws Exception {
        return Files.readAllLines(I18N.resolve(fichier), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("français : « courriel », jamais « e-mail »")
    void francais() throws Exception {
        List<String> lignes = lignes("messages.properties");

        assertThat(lignes).filteredOn(ligne -> ligne.toLowerCase(Locale.ROOT).contains("e-mail")).isEmpty();
        assertThat(lignes).contains("verification.renvoi.titre=Renvoyer le courriel de vérification");
    }

    @Test
    @DisplayName("anglais : « email », jamais « e-mail »")
    void anglais() throws Exception {
        List<String> lignes = lignes("messages_en.properties");

        assertThat(lignes).filteredOn(ligne -> ligne.toLowerCase(Locale.ROOT).contains("e-mail")).isEmpty();
        assertThat(lignes).contains("verification.renvoi.titre=Resend the verification email");
    }
}
