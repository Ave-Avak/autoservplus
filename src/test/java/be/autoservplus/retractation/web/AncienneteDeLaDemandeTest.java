package be.autoservplus.retractation.web;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.DisplayName;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/** Ancienneté d'une demande de rétractation dans la file du garage, dans les trois langues. */
@DisplayName("Ancienneté d'une demande de rétractation")
class AncienneteDeLaDemandeTest {

    private static final ResourceBundleMessageSource MESSAGES = messages();

    private static ResourceBundleMessageSource messages() {
        ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
        messages.setBasename("i18n/messages");
        messages.setDefaultEncoding("UTF-8");
        messages.setFallbackToSystemLocale(false);
        return messages;
    }

    @ParameterizedTest(name = "{0}, {1} jour(s) : {2}")
    @CsvSource(delimiter = '|', value = {
            "fr|1|Depuis 1 jour", "fr|3|Depuis 3 jours",
            "nl|1|Sinds 1 dag", "nl|3|Sinds 3 dagen",
            "en|1|For 1 day", "en|3|For 3 days"})
    @DisplayName("le pluriel suit le nombre de jours")
    void anciennete(String langue, long jours, String attendu) {
        assertThat(MESSAGES.getMessage("admin.retractations.depuis", new Object[]{jours}, Locale.of(langue)))
                .isEqualTo(attendu);
    }

    /** Le gabarit choisit cette clé pour une demande du jour : jamais « Depuis 0 jour ». */
    @ParameterizedTest(name = "{0} : {1}")
    @CsvSource(delimiter = '|', value = {"fr|Depuis aujourd'hui", "nl|Sinds vandaag", "en|Since today"})
    @DisplayName("une demande du jour se dit « aujourd'hui »")
    void demandeDuJour(String langue, String attendu) {
        assertThat(MESSAGES.getMessage("admin.retractations.depuis-aujourdhui", null, Locale.of(langue)))
                .isEqualTo(attendu);
    }
}
