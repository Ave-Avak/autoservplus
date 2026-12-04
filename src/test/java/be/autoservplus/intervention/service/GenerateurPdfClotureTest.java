package be.autoservplus.intervention.service;

import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.facturation.service.dto.DocumentFacture;
import be.autoservplus.intervention.service.dto.DocumentCloture;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Document de fin de travaux, en PDF")
class GenerateurPdfClotureTest {

    private static final IdentiteGarage GARAGE = new IdentiteGarage(
            "Garage Démo", "Garage de démonstration", "SRL",
            "Rue de l'Atelier", "12", "1000", "Bruxelles", "Belgique",
            "0123.456.789", "RPM Bruxelles", "BE0123456789", "BE68 5390 0754 7034",
            "+32 2 000 00 00", "garage@demo.test");

    private final GenerateurPdfCloture generateur = new GenerateurPdfCloture(messageSourceReel(), GARAGE);

    private static MessageSource messageSourceReel() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }

    private static DocumentCloture document(Locale langue, DocumentCloture.FactureCitee commande,
                                            DocumentCloture.FactureCitee atelier) {
        return new DocumentCloture("INT-2026-0012", Instant.parse("2026-12-04T15:00:00Z"),
                new DocumentFacture.ClientFacture("Marie Dupont", "Avenue Louise", "250", "1050", "Ixelles",
                        "Belgique"),
                "Volkswagen Golf",
                new DocumentFacture.VehiculeDuDocument("1-ABC-123", "WVWZZZ1KZAW000001", 123_456),
                List.of(new DocumentCloture.Travail("Vidange", "1", null),
                        new DocumentCloture.Travail("Main-d'œuvre (heure)", "1,5 h", null)),
                commande, atelier, langue);
    }

    private static final DocumentCloture.FactureCitee COMMANDE =
            new DocumentCloture.FactureCitee("2026-0042", Instant.parse("2026-12-02T10:00:00Z"));
    private static final DocumentCloture.FactureCitee ATELIER =
            new DocumentCloture.FactureCitee("2026-0050", Instant.parse("2026-12-04T15:00:00Z"));

    private static String texteDu(byte[] pdf) throws IOException {
        PdfReader lecteur = new PdfReader(pdf);
        try {
            StringBuilder texte = new StringBuilder();
            for (int page = 1; page <= lecteur.getNumberOfPages(); page++) {
                texte.append(new PdfTextExtractor(lecteur).getTextFromPage(page)).append('\n');
            }
            return texte.toString().replaceAll("\\s+", " ");
        } finally {
            lecteur.close();
        }
    }

    @Test
    @DisplayName("porte le dossier, le client, le véhicule avec ses trois mentions et les travaux, sans aucun prix")
    void contenu() throws IOException {
        String texte = texteDu(generateur.engendrer(document(Locale.FRENCH, COMMANDE, ATELIER)));

        assertThat(texte)
                .contains("DOCUMENT DE FIN DE TRAVAUX", "Intervention : INT-2026-0012",
                        "Travaux terminés le 4 décembre 2026")
                .contains("Garage de démonstration SRL", "Marie Dupont", "Avenue Louise 250, 1050 Ixelles")
                .contains("Volkswagen Golf", "Plaque : 1-ABC-123", "Numéro de châssis : WVWZZZ1KZAW000001")
                .contains("Travaux exécutés", "Vidange", "Main-d'œuvre (heure)", "1,5 h")
                .doesNotContain("€", "TVAC", "HTVA", "IBAN");
        // L'extracteur de texte ajoute une espace autour de l'espace fine des milliers.
        assertThat(texte.replace(" ", "")).contains("Kilométragerelevé:123\u202F456km");
    }

    @Test
    @DisplayName("dit qu'il n'est pas une facture et cite l'arrêté qui demande ses mentions")
    void mentions() throws IOException {
        assertThat(texteDu(generateur.engendrer(document(Locale.FRENCH, null, null))))
                .contains("Ce document n'est pas une facture.")
                .contains("arrêté royal du 30 septembre 2004, article 1er")
                .contains("Aucun montant n'est facturé pour ce dossier.");
    }

    @Test
    @DisplayName("renvoie à la facture de la commande, à la facture d'atelier, ou aux deux")
    void renvoisAuxFactures() throws IOException {
        assertThat(texteDu(generateur.engendrer(document(Locale.FRENCH, COMMANDE, null))))
                .contains("Ces travaux ont été payés à la commande : facture 2026-0042 du 02/12/2026.")
                .doesNotContain("Aucun montant");
        assertThat(texteDu(generateur.engendrer(document(Locale.FRENCH, null, ATELIER))))
                .contains("Ces travaux font l'objet de la facture 2026-0050 du 04/12/2026.");
        assertThat(texteDu(generateur.engendrer(document(Locale.FRENCH, COMMANDE, ATELIER))))
                .contains("facture 2026-0042 du 02/12/2026")
                .contains("Les travaux ajoutés à l'atelier font l'objet de la facture 2026-0050 du 04/12/2026.");
    }

    /**
     * Les trois PDF restent dans {@code target/documents-de-test}, pour être ouverts et
     * relus à l'œil : un texte extrait ne dit rien de la mise en page.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"fr", "nl", "en"})
    @DisplayName("se rédige dans la langue du dossier")
    void troisLangues(String code) throws IOException {
        byte[] pdf = generateur.engendrer(document(Locale.forLanguageTag(code), COMMANDE, ATELIER));
        Path dossier = Files.createDirectories(Path.of("target", "documents-de-test"));
        Files.write(dossier.resolve("document-de-fin-de-travaux-" + code + ".pdf"), pdf);

        String texte = texteDu(pdf);
        assertThat(texte).contains(switch (code) {
            case "nl" -> "Dit document is geen factuur. Dit document bevestigt de werken";
            case "en" -> "This document is not an invoice.";
            default -> "Ce document n'est pas une facture.";
        });
        assertThat(texte).contains(switch (code) {
            case "nl" -> "Chassisnummer: WVWZZZ1KZAW000001";
            case "en" -> "Chassis number: WVWZZZ1KZAW000001";
            default -> "Numéro de châssis : WVWZZZ1KZAW000001";
        });
        // Le titre, le renvoi aux factures et le pays du client suivent la langue du dossier.
        assertThat(texte).contains(switch (code) {
            case "nl" -> "DOCUMENT EINDE WERKEN";
            case "en" -> "WORK COMPLETION DOCUMENT";
            default -> "DOCUMENT DE FIN DE TRAVAUX";
        });
        assertThat(texte).contains(switch (code) {
            case "nl" -> "factuur 2026-0042 van 02/12/2026";
            case "en" -> "The work added at the workshop is covered by invoice 2026-0050 dated 04/12/2026.";
            default -> "facture 2026-0042 du 02/12/2026";
        });
        assertThat(texte).contains(switch (code) {
            case "nl" -> "1050 Ixelles België";
            case "en" -> "1050 Ixelles Belgium";
            default -> "1050 Ixelles Belgique";
        });
    }
}
