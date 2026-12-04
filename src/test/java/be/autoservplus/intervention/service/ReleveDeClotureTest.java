package be.autoservplus.intervention.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Relevé de clôture : kilométrage et numéro de châssis saisis par le garage")
class ReleveDeClotureTest {

    @Test
    @DisplayName("champs vides : rien n'est relevé, et rien n'est refusé ici")
    void champsVides() {
        assertThat(ReleveDeCloture.saisi("  ", "", false)).isEqualTo(new ReleveDeCloture(null, null));
        assertThat(ReleveDeCloture.saisi(null, null, false)).isEqualTo(new ReleveDeCloture(null, null));
    }

    @ParameterizedTest(name = "« {0} »")
    @ValueSource(strings = {"123456", " 123456 ", "123 456", "123.456", "123\u202F456", "123\u00A0456"})
    @DisplayName("kilométrage lu avec ou sans séparateur de milliers")
    void kilometrageLu(String saisie) {
        assertThat(ReleveDeCloture.saisi(saisie, null, false).kilometrage()).isEqualTo(123_456);
    }

    @ParameterizedTest(name = "« {0} »")
    @ValueSource(strings = {"abc", "-5", "12,5", "12345678", "12 km"})
    @DisplayName("kilométrage qui n'est pas un entier de sept chiffres au plus : refusé avec sa phrase")
    void kilometrageInvalide(String saisie) {
        assertThatThrownBy(() -> ReleveDeCloture.saisi(saisie, null, false))
                .isInstanceOf(ClotureRefuseeException.class)
                .extracting(e -> ((ClotureRefuseeException) e).getCleMessage())
                .isEqualTo("admin.intervention.erreur.kilometrage-invalide");
    }

    @Test
    @DisplayName("châssis mis en majuscules et sans espaces, comme sur le véhicule")
    void chassisNormalise() {
        assertThat(ReleveDeCloture.saisi("1", " wvwzzz 1kzaw000001 ", false).numeroChassis())
                .isEqualTo("WVWZZZ1KZAW000001");
    }

    @Test
    @DisplayName("châssis de plus de vingt caractères : refusé avant d'atteindre la colonne")
    void chassisTropLong() {
        assertThatThrownBy(() -> ReleveDeCloture.saisi("1", "WVWZZZ1KZAW0000012345", false))
                .isInstanceOf(ClotureRefuseeException.class)
                .extracting(e -> ((ClotureRefuseeException) e).getCleMessage())
                .isEqualTo("admin.intervention.erreur.chassis-longueur");
    }

    @Test
    @DisplayName("la confirmation d'un relevé inférieur voyage avec le relevé, et manque par défaut")
    void confirmation() {
        assertThat(ReleveDeCloture.saisi("1", null, true).inferieurConfirme()).isTrue();
        assertThat(new ReleveDeCloture(1, null).inferieurConfirme()).isFalse();
    }
}
