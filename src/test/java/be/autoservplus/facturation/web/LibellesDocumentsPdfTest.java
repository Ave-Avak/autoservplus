package be.autoservplus.facturation.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Factures, notes de crédit et documents de fin de travaux s'ouvrent dans le navigateur
 * (Content-Disposition inline) : leurs liens disent « Voir », jamais « Télécharger ».
 */
@DisplayName("Liens des documents PDF ouverts dans le navigateur")
class LibellesDocumentsPdfTest {

    private static final List<String> CLES = List.of(
            "commandes.telecharger", "commandes.avoir.telecharger",
            "documents.facture.telecharger", "documents.avoir.telecharger", "documents.dossier.document",
            "intervention.facture.pdf", "intervention.facture.avoir.pdf", "intervention.document-cloture.pdf",
            "admin.intervention.document-cloture.pdf", "admin.intervention.facture.pdf",
            "admin.ventes.telecharger.facture", "admin.ventes.telecharger.avoir");

    private static final ResourceBundleMessageSource MESSAGES = messages();

    private static ResourceBundleMessageSource messages() {
        ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
        messages.setBasename("i18n/messages");
        messages.setDefaultEncoding("UTF-8");
        messages.setFallbackToSystemLocale(false);
        return messages;
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"fr,Voir,Télécharger", "nl,bekijken,downloaden", "en,View,Download"})
    @DisplayName("« Voir » et la mention PDF, dans les trois langues")
    void voirEtNonTelecharger(String langue, String voir, String telecharger) {
        for (String cle : CLES) {
            String libelle = MESSAGES.getMessage(cle, new Object[]{"F-2026-0001"}, Locale.of(langue));
            assertThat(libelle).as("%s (%s)", cle, langue)
                    .contains(voir).containsIgnoringCase("(pdf)").doesNotContain(telecharger);
        }
    }
}
