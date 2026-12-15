package be.autoservplus.facturation.service;

import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.facturation.service.dto.DocumentAvoir;
import be.autoservplus.facturation.service.dto.DocumentFacture;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Identification de l'émetteur sur la note de crédit, lue dans le PDF lui-même. Mêmes
 * cas que {@link GenerateurPdfFactureTest} : l'avoir imprime le même en-tête et le même
 * pied, et une mention obligatoire perdue sur l'un ne se verrait pas sur l'autre.
 */
@DisplayName("GenerateurPdfAvoir")
class GenerateurPdfAvoirTest {

    private static final IdentiteGarage GARAGE = new IdentiteGarage(
            "Garage Démo", "Garage de démonstration", "SRL",
            "Rue de l'Atelier", "12", "1000", "Bruxelles", "Belgique",
            "0123.456.789", "RPM Bruxelles", "BE0123456789", "BE68 5390 0754 7034",
            "+32 2 000 00 00", "garage@demo.test");

    /** Un garage tenu par une personne physique : ni forme juridique, ni registre. */
    private static final IdentiteGarage PERSONNE_PHYSIQUE = new IdentiteGarage(
            "Garage Démo", "Jean Dupont", "",
            "Rue de l'Atelier", "12", "1000", "Bruxelles", "Belgique",
            "0123.456.789", "", "BE0123456789", "BE68 5390 0754 7034",
            "+32 2 000 00 00", "garage@demo.test");

    private static MessageSource messageSourceReel() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }

    private static DocumentAvoir avoir() {
        List<DocumentFacture.LigneFacture> lignes = List.of(
                new DocumentFacture.LigneFacture("Plaquettes de frein avant", 1,
                        new BigDecimal("100.00"), new BigDecimal("21.00"), new BigDecimal("121.00"), null));
        VentilationTva ventilation = new VentilationTva(List.of(
                new VentilationTva.TrancheTva(new BigDecimal("21"),
                        new BigDecimal("100.00"), new BigDecimal("21.00"))));
        return new DocumentAvoir("AV-2026-0001", Instant.parse("2026-08-30T10:00:00Z"),
                "2026-0042", Instant.parse("2026-08-22T14:30:00Z"), "CMD-2026-0107",
                "RETRACTATION_F30",
                new DocumentFacture.ClientFacture("Marie Dupont", "Avenue Louise", "250",
                        "1050", "Ixelles", "Belgique"),
                lignes, ventilation,
                new BigDecimal("100.00"), new BigDecimal("21.00"), new BigDecimal("121.00"),
                Locale.FRENCH);
    }

    /** Texte du PDF, blancs normalisés : chaque fin de ligne devient une espace. */
    private static String texteDu(byte[] pdf) throws IOException {
        PdfReader lecteur = new PdfReader(pdf);
        try {
            StringBuilder texte = new StringBuilder();
            PdfTextExtractor extracteur = new PdfTextExtractor(lecteur);
            for (int page = 1; page <= lecteur.getNumberOfPages(); page++) {
                texte.append(extracteur.getTextFromPage(page)).append('\n');
            }
            return texte.toString().replaceAll("\\s+", " ");
        } finally {
            lecteur.close();
        }
    }

    @Test
    @DisplayName("porte l'identification légale complète du garage : forme juridique, RPM, BCE, TVA, siège, IBAN")
    void mentionsDuGarage() throws Exception {
        String texte = texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(avoir()));

        assertThat(texte)
                .contains("AV-2026-0001")
                .contains("Garage de démonstration SRL")
                .contains("RPM Bruxelles")
                .contains("Rue de l'Atelier 12, 1000 Bruxelles")
                .contains("0123.456.789")
                .contains("BE0123456789")
                .contains("BE68 5390 0754 7034");
    }

    @Test
    @DisplayName("remboursée par virement (V1003) : la mention dit le virement et sa date, plus le moyen de paiement")
    void mentionDuVirement() throws Exception {
        DocumentAvoir modele = avoir();
        DocumentAvoir parVirement = new DocumentAvoir(modele.numero(), modele.dateEmission(),
                modele.numeroFactureOrigine(), modele.dateFactureOrigine(), modele.numeroCommande(),
                modele.cleMotif(), modele.client(), modele.lignes(), modele.ventilation(), modele.totalHtva(),
                modele.totalTva(), modele.totalTvac(), modele.locale(), null, null, null,
                LocalDate.of(2026, 12, 9));

        String texte = texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(parVirement))
                .replaceAll("\s+", " ");
        String parPrestataire = texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(modele))
                .replaceAll("\s+", " ");

        assertThat(texte).contains("Le montant crédité a été remboursé par virement bancaire le")
                .doesNotContain("moyen de paiement utilisé");
        assertThat(parPrestataire).contains("remboursé sur le moyen de paiement utilisé")
                .doesNotContain("virement bancaire");
    }

    @Test
    @DisplayName("porte la mention de l'arrêté royal n° 4, article 4, qui conditionne la restitution de la TVA")
    void mentionDeRestitution() throws Exception {
        String texte = texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(avoir()))
                .replaceAll("\s+", " ");

        assertThat(texte).contains("TVA à reverser à l'État dans la mesure où elle a été initialement déduite")
                .doesNotContain("restituée par le fournisseur");
    }

    @Test
    @DisplayName("personne physique : ni forme juridique ni mention RPM, et rien à leur place")
    void personnePhysique() throws Exception {
        String texte = texteDu(new GenerateurPdfAvoir(messageSourceReel(), PERSONNE_PHYSIQUE)
                .engendrer(avoir()));

        assertThat(texte)
                .contains("Jean Dupont, BCE : 0123.456.789, TVA : BE0123456789")
                .contains("Jean Dupont Rue de l'Atelier")
                .contains("BCE : 0123.456.789 TVA : BE0123456789")
                .doesNotContain("RPM");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "fr, Annulation de la commande par le garage",
            "nl, Annulering van de bestelling door de garage",
            "en, Cancellation of the order by the garage"})
    @DisplayName("commande annulée par le garage : le motif de la note de crédit est traduit dans les trois langues")
    void annulationParLeGarage(String langue, String libelle) throws Exception {
        DocumentAvoir modele = avoir();
        DocumentAvoir annulation = new DocumentAvoir(modele.numero(), modele.dateEmission(),
                "2026-0042", modele.dateFactureOrigine(), "CMD-2026-0107",
                "ANNULATION_GARAGE", modele.client(), modele.lignes(), modele.ventilation(), modele.totalHtva(),
                modele.totalTva(), modele.totalTvac(), Locale.forLanguageTag(langue));

        String texte = texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(annulation));

        assertThat(texte).contains(libelle).contains("CMD-2026-0107").doesNotContain("avoir.motif.");
    }

    @Test
    @DisplayName("note de crédit d'atelier : intervention, motif traduit, précision telle que saisie, remboursement à l'atelier")
    void noteDeCreditDAtelier() throws Exception {
        DocumentAvoir modele = avoir();
        DocumentAvoir atelier = new DocumentAvoir(modele.numero(), modele.dateEmission(),
                "2026-0050", modele.dateFactureOrigine(), null, "ANNULATION_ATELIER", modele.client(),
                modele.lignes(), modele.ventilation(), modele.totalHtva(), modele.totalTva(), modele.totalTvac(),
                Locale.FRENCH, "INT-2026-0012", "Quantité d'huile facturée deux fois");

        String texte = texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(atelier));

        assertThat(texte)
                .contains("Intervention : INT-2026-0012")
                .contains("Motif de la note de crédit : Annulation de la facture d'atelier")
                .contains("Précision : Quantité d'huile facturée deux fois")
                .contains("Si la facture a été réglée à l'atelier, le garage rembourse le montant crédité.")
                .doesNotContain("Commande :")
                .doesNotContain("moyen de paiement utilisé lors de la commande");
    }

    @Test
    @DisplayName("note de crédit d'une prestation commandée : la ligne nomme le véhicule de sa facture")
    void vehiculeSousLaLigne() throws IOException {
        DocumentAvoir prestation = new DocumentAvoir("AV-2026-0002", Instant.parse("2026-08-30T10:00:00Z"),
                "2026-0044", Instant.parse("2026-08-22T14:30:00Z"), "CMD-2026-0109", "RETRACTATION_F30",
                new DocumentFacture.ClientFacture("Marie Dupont", "Avenue Louise", "250", "1050", "Ixelles",
                        "Belgique"),
                List.of(new DocumentFacture.LigneFacture("Vidange", 1, new BigDecimal("80.00"),
                        new BigDecimal("21.00"), new BigDecimal("96.80"), null,
                        new DocumentFacture.VehiculeDeLaLigne("1-ABC-123", "WVWZZZ1KZAW000001"))),
                new VentilationTva(List.of(new VentilationTva.TrancheTva(new BigDecimal("21"),
                        new BigDecimal("80.00"), new BigDecimal("16.80")))),
                new BigDecimal("80.00"), new BigDecimal("16.80"), new BigDecimal("96.80"), Locale.FRENCH);

        assertThat(texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(prestation)))
                .contains("Véhicule : 1-ABC-123, châssis WVWZZZ1KZAW000001");
    }

    @Test
    @DisplayName("note de crédit d'atelier : le véhicule de la facture annulée, plaque, châssis et kilométrage")
    void vehiculeDeLaFactureAnnulee() throws IOException {
        DocumentAvoir modele = avoir();
        DocumentAvoir atelier = new DocumentAvoir(modele.numero(), modele.dateEmission(),
                "2026-0050", modele.dateFactureOrigine(), null, "ANNULATION_ATELIER", modele.client(),
                modele.lignes(), modele.ventilation(), modele.totalHtva(), modele.totalTva(), modele.totalTvac(),
                Locale.FRENCH, "INT-2026-0012", "Quantité d'huile facturée deux fois",
                new DocumentFacture.VehiculeDuDocument("1-ABC-123", "WVWZZZ1KZAW000001", 987));

        assertThat(texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(atelier)))
                .contains("Plaque : 1-ABC-123", "Numéro de châssis : WVWZZZ1KZAW000001",
                        "Kilométrage relevé : 987 km");
    }

    @Test
    @DisplayName("le pays du client suit la langue de la note de crédit")
    void paysDuClientDansLaLangueDuDocument() throws IOException {
        DocumentAvoir modele = avoir();
        DocumentAvoir enNeerlandais = new DocumentAvoir(modele.numero(), modele.dateEmission(),
                modele.numeroFactureOrigine(), modele.dateFactureOrigine(), modele.numeroCommande(),
                modele.cleMotif(), modele.client(), modele.lignes(), modele.ventilation(), modele.totalHtva(),
                modele.totalTva(), modele.totalTvac(), Locale.forLanguageTag("nl"));

        assertThat(texteDu(new GenerateurPdfAvoir(messageSourceReel(), GARAGE).engendrer(enNeerlandais)))
                .contains("1050 Ixelles België");
    }
}
