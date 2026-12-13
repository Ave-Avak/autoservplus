package be.autoservplus.qualite;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La feuille du back-office, compilée au build depuis {@code src/main/scss/back-office.scss}
 * et lue sur le classpath, comme {@link FeuilleDuSiteTest}.
 */
@DisplayName("Feuille du back-office compilée")
class FeuilleDuBackOfficeTest {

    private static String feuille() throws IOException {
        try (InputStream flux = FeuilleDuBackOfficeTest.class.getResourceAsStream("/static/css/back-office.css")) {
            assertThat(flux).as("back-office.css absente : la phase generate-resources n'a pas tourné").isNotNull();
            return new String(flux.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("aucune image data: : la flèche des listes compactes est un fichier servi")
    void aucuneImageEnLigne() throws IOException {
        assertThat(feuille()).contains(".form-select-sm").doesNotContain("data:");
    }
}
