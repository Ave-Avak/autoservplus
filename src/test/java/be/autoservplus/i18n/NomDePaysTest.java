package be.autoservplus.i18n;

import be.autoservplus.identite.domain.Utilisateur;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Nom d'un pays dans la langue d'un document")
class NomDePaysTest {

    private static final Locale NEERLANDAIS = Locale.forLanguageTag("nl");

    @Test
    @DisplayName("« Belgique », saisi en français, s'imprime dans la langue du document")
    void belgique() {
        assertThat(NomDePays.dans("Belgique", Locale.FRENCH)).isEqualTo("Belgique");
        assertThat(NomDePays.dans("Belgique", NEERLANDAIS)).isEqualTo("België");
        assertThat(NomDePays.dans("Belgique", Locale.ENGLISH)).isEqualTo("Belgium");
    }

    @ParameterizedTest(name = "« {0} »")
    @ValueSource(strings = {"België", "Belgie", "BELGIË", " belgium ", "Belgique"})
    @DisplayName("le pays est reconnu dans les trois langues, sans égard aux accents ni aux majuscules")
    void reconnuDansLesTroisLangues(String saisi) {
        assertThat(NomDePays.dans(saisi, Locale.FRENCH)).isEqualTo("Belgique");
    }

    @Test
    @DisplayName("un autre pays suit la même règle")
    void autrePays() {
        assertThat(NomDePays.dans("Pays-Bas", NEERLANDAIS)).isEqualTo("Nederland");
        assertThat(NomDePays.dans("Duitsland", Locale.FRENCH)).isEqualTo("Allemagne");
    }

    @Test
    @DisplayName("un texte qui n'est le nom d'aucun pays s'imprime comme il a été saisi")
    void texteInconnu() {
        assertThat(NomDePays.dans("Belgiqe", NEERLANDAIS)).isEqualTo("Belgiqe");
        // Compte effacé : le marqueur d'absence reste un marqueur.
        assertThat(NomDePays.dans(Utilisateur.PAYS_ANONYME, NEERLANDAIS)).isEqualTo(Utilisateur.PAYS_ANONYME);
        assertThat(NomDePays.dans(null, NEERLANDAIS)).isNull();
    }
}
