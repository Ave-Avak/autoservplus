package be.autoservplus.reservation.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Liens de la carte d'un rendez-vous : le nom accessible commence par le texte visible
 * (WCAG 2.5.3), pour qu'un utilisateur de commande vocale qui dit le libellé lu à l'écran
 * atteigne le lien.
 */
@DisplayName("Carte d'un rendez-vous : texte visible dans le nom accessible")
class LibelleDansLeNomTest {

    private static final ResourceBundleMessageSource MESSAGES = messages();

    private static ResourceBundleMessageSource messages() {
        ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
        messages.setBasename("i18n/messages");
        messages.setDefaultEncoding("UTF-8");
        messages.setFallbackToSystemLocale(false);
        return messages;
    }

    @ParameterizedTest
    @ValueSource(strings = {"fr", "nl", "en"})
    @DisplayName("« Suivre la réparation » et « Détail » commencent leur nom accessible")
    void texteVisibleEnTete(String langue) {
        Locale locale = Locale.of(langue);
        for (String cle : new String[]{"rdv.liste.suivre", "rdv.liste.detail"}) {
            String visible = MESSAGES.getMessage(cle, null, locale);
            String nom = MESSAGES.getMessage(cle + ".aria", new Object[]{"RDV-2026-0001"}, locale);
            assertThat(nom).as("%s (%s)", cle, langue).startsWith(visible).contains("RDV-2026-0001");
        }
    }
}
