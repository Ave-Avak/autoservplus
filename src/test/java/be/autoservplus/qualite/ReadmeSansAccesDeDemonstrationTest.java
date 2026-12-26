package be.autoservplus.qualite;

import be.autoservplus.identite.service.SecondFacteurDemonstration;
import be.autoservplus.support.AccesDeDemonstration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le README nomme les comptes de démonstration mais ne publie plus leurs accès, qui se
 * communiquent sur demande.
 *
 * <p>Chaque contrôle passe par un booléen : un échec ne recopie pas la valeur cherchée
 * dans le journal de build, qui est public lui aussi en CI. La clé du second facteur est
 * cherchée sans espaces et sans casse, les deux formes sous lesquelles une application
 * d'authentification l'accepte.</p>
 */
@DisplayName("README sans les accès de démonstration")
class ReadmeSansAccesDeDemonstrationTest {

    private static String readme;

    @BeforeAll
    static void lireLeReadme() throws IOException {
        readme = Files.readString(Path.of("README.md"), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("aucun mot de passe des comptes de démonstration")
    void aucunMotDePasse() {
        String texte = readme.toLowerCase(Locale.ROOT);
        assertThat(texte.contains(AccesDeDemonstration.MOT_DE_PASSE_ADMINISTRATEUR.toLowerCase(Locale.ROOT)))
                .as("mot de passe de l'administrateur de démonstration présent dans le README")
                .isFalse();
        assertThat(texte.contains(AccesDeDemonstration.MOT_DE_PASSE_MEMBRE.toLowerCase(Locale.ROOT)))
                .as("mot de passe du membre de démonstration présent dans le README")
                .isFalse();
    }

    @Test
    @DisplayName("aucune clé du second facteur de démonstration")
    void aucuneCleDuSecondFacteur() {
        String texte = readme.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        assertThat(texte.contains(SecondFacteurDemonstration.SECRET_PUBLIE.toUpperCase(Locale.ROOT)))
                .as("clé du second facteur de démonstration présente dans le README")
                .isFalse();
    }
}
