package be.autoservplus.facturation.service;

import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.facturation.service.dto.DocumentFacture;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
 * Contenu du PDF, lu dans le PDF lui-même : chaque mention obligatoire d'une
 * facture belge doit s'y retrouver.
 *
 * <p>Le {@code MessageSource} est le vrai, chargé des fichiers {@code i18n} livrés :
 * un bouchon rendrait le test aveugle à une clé manquante, qui est précisément
 * l'erreur la plus probable sur un document multilingue.</p>
 */
@DisplayName("GenerateurPdfFacture")
class GenerateurPdfFactureTest {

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

    private final GenerateurPdfFacture generateur =
            new GenerateurPdfFacture(messageSourceReel(), GARAGE);

    private static MessageSource messageSourceReel() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }

    private static DocumentFacture.ClientFacture marie() {
        return new DocumentFacture.ClientFacture("Marie Dupont", "Avenue Louise", "250",
                "1050", "Ixelles", "Belgique");
    }

    /** Facture à taux mixtes 6 % / 21 %, le cas où la ventilation devient obligatoire. */
    private static DocumentFacture factureMultiTaux(Locale locale) {
        List<DocumentFacture.LigneFacture> lignes = List.of(
                new DocumentFacture.LigneFacture("Plaquettes de frein avant", 1,
                        new BigDecimal("100.00"), new BigDecimal("21.00"), new BigDecimal("121.00"), null),
                new DocumentFacture.LigneFacture("Recyclage huile usagee", 1,
                        new BigDecimal("50.00"), new BigDecimal("6.00"), new BigDecimal("53.00"), null));
        VentilationTva ventilation = new VentilationTva(List.of(
                new VentilationTva.TrancheTva(new BigDecimal("6"),
                        new BigDecimal("50.00"), new BigDecimal("3.00")),
                new VentilationTva.TrancheTva(new BigDecimal("21"),
                        new BigDecimal("100.00"), new BigDecimal("21.00"))));
        return new DocumentFacture("2026-0042", Instant.parse("2026-08-22T14:30:00Z"),
                "CMD-2026-0107", Instant.parse("2026-08-22T14:28:00Z"),
                marie(), lignes, ventilation,
                new BigDecimal("150.00"), new BigDecimal("24.00"), new BigDecimal("174.00"),
                locale);
    }

    /**
     * Texte du PDF, blancs normalisés : une cellule étroite renvoie son libellé à la
     * ligne (« Maatstaf van / heffing »), ce qui n'est pas un défaut du document mais
     * casserait des assertions littérales.
     */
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
    @DisplayName("porte le numero, la date d'emission et la commande d'origine")
    void identificationDuDocument() throws Exception {
        String texte = texteDu(generateur.engendrer(factureMultiTaux(Locale.FRENCH)));

        assertThat(texte).contains("Facture", "2026-0042", "CMD-2026-0107");
        assertThat(texte).contains("22 août 2026");
    }

    @Test
    @DisplayName("au nom du garage, AutoServ+ au bas de la page, milliers séparés par l'espace fine en Inter")
    void nomDuGarageEtMilliers() throws Exception {
        DocumentFacture facture = new DocumentFacture("2026-0043", Instant.parse("2026-08-22T14:30:00Z"),
                "CMD-2026-0108", Instant.parse("2026-08-22T14:28:00Z"), marie(),
                List.of(new DocumentFacture.LigneFacture("Distribution complète", 1, new BigDecimal("1000.00"),
                        new BigDecimal("21.00"), new BigDecimal("1210.00"), null)),
                new VentilationTva(List.of(new VentilationTva.TrancheTva(new BigDecimal("21"),
                        new BigDecimal("1000.00"), new BigDecimal("210.00")))),
                new BigDecimal("1000.00"), new BigDecimal("210.00"), new BigDecimal("1210.00"), Locale.FRENCH);

        String texte = texteDu(generateur.engendrer(facture));

        assertThat(texte).contains("Garage de démonstration")
                .contains("Propulsé par AutoServ+")
                // Helvetica n'a pas l'espace fine insécable que Java place entre les milliers.
                // L'extracteur de texte ajoute une espace autour de chaque espace spéciale.
                .satisfies(t -> assertThat(t.replace(" ", "")).contains("1\u202F210,00\u00A0€"));
    }

    @Test
    @DisplayName("porte l'identification legale complete du garage : BCE, TVA, siege, IBAN")
    void mentionsDuGarage() throws Exception {
        String texte = texteDu(generateur.engendrer(factureMultiTaux(Locale.FRENCH)));

        assertThat(texte)
                .contains("Garage de démonstration SRL")
                .contains("RPM Bruxelles")
                .contains("Rue de l'Atelier 12, 1000 Bruxelles")
                .contains("0123.456.789")
                .contains("BE0123456789")
                .contains("BE68 5390 0754 7034");
    }

    @Test
    @DisplayName("personne physique : ni forme juridique ni mention RPM, et rien à leur place")
    void personnePhysique() throws Exception {
        GenerateurPdfFacture sansSociete = new GenerateurPdfFacture(messageSourceReel(), PERSONNE_PHYSIQUE);

        // L'extraction rend chaque fin de ligne par une espace : l'en-tête se lit donc
        // « Jean Dupont Rue de l'Atelier », et la ligne BCE enchaîne sur la TVA.
        String texte = texteDu(sansSociete.engendrer(factureMultiTaux(Locale.FRENCH)));

        assertThat(texte)
                .contains("Jean Dupont, BCE : 0123.456.789, TVA : BE0123456789")
                .contains("Jean Dupont Rue de l'Atelier")
                .contains("BCE : 0123.456.789 TVA : BE0123456789")
                .doesNotContain("RPM");
    }

    @Test
    @DisplayName("identifie le client et son adresse")
    void identificationDuClient() throws Exception {
        String texte = texteDu(generateur.engendrer(factureMultiTaux(Locale.FRENCH)));

        assertThat(texte).contains("Marie Dupont", "Avenue Louise 250, 1050 Ixelles")
                .doesNotContain("@");
    }

    /**
     * Lignes à quantité plusieurs et à prix unitaire distinct de toute base et de tout total :
     * une colonne absente ou permutée ne retrouve pas sa valeur ailleurs sur la page.
     */
    private static DocumentFacture factureAQuantites(Locale locale) {
        List<DocumentFacture.LigneFacture> lignes = List.of(
                new DocumentFacture.LigneFacture("Plaquettes de frein avant", 3,
                        new BigDecimal("41.30"), new BigDecimal("21.00"), new BigDecimal("149.91"), null),
                new DocumentFacture.LigneFacture("Liquide de frein DOT 4", 2,
                        new BigDecimal("7.45"), new BigDecimal("6.00"), new BigDecimal("15.80"), null));
        VentilationTva ventilation = new VentilationTva(List.of(
                new VentilationTva.TrancheTva(new BigDecimal("6"),
                        new BigDecimal("14.91"), new BigDecimal("0.89")),
                new VentilationTva.TrancheTva(new BigDecimal("21"),
                        new BigDecimal("123.89"), new BigDecimal("26.02"))));
        return new DocumentFacture("2026-0045", Instant.parse("2026-08-22T14:30:00Z"),
                "CMD-2026-0110", Instant.parse("2026-08-22T14:28:00Z"),
                marie(), lignes, ventilation,
                new BigDecimal("138.80"), new BigDecimal("26.91"), new BigDecimal("165.71"),
                locale);
    }

    @Test
    @DisplayName("détaille chaque ligne : description, quantité, prix unitaire, taux et total, dans cet ordre")
    void detailDesLignes() throws Exception {
        // L'extracteur colle les cellules d'une ligne sans séparateur, et le format monétaire
        // place une espace insécable avant l'euro : seule compte la suite des cinq colonnes.
        // Les valeurs de la fixture n'apparaissent qu'une fois, aucun autre découpage ne
        // redonne la même suite.
        String texte = texteDu(generateur.engendrer(factureAQuantites(Locale.FRENCH)))
                .replace('\u00A0', ' ').replace('\u202F', ' ');

        assertThat(texte).containsPattern(
                "Plaquettes de frein avant\\s*3\\s*41,30\\s*€\\s*21 %\\s*149,91\\s*€");
        assertThat(texte).containsPattern(
                "Liquide de frein DOT 4\\s*2\\s*7,45\\s*€\\s*6 %\\s*15,80\\s*€");
    }

    @Test
    @DisplayName("ventile la TVA par taux et affiche les trois totaux")
    void ventilationEtTotaux() throws Exception {
        String texte = texteDu(generateur.engendrer(factureMultiTaux(Locale.FRENCH)));

        // Ventilation : base imposable et TVA de chaque taux, mention obligatoire
        // dès qu'une facture mélange plusieurs taux.
        assertThat(texte).contains("Base imposable");
        assertThat(texte).contains("50,00", "3,00", "100,00", "21,00");
        // Totaux : HTVA, TVA, TVAC.
        assertThat(texte).contains("Total HTVA", "Total TVA", "Total TVAC");
        // Lignes : unitaire hors TVA, taux et total taxe comprise. Le total hors TVA ne
        // figure qu'une fois, au pied : une ligne n'a pas de base propre.
        assertThat(texte).contains("P.U. HTVA", "121,00", "53,00");
        assertThat(texte.split("Total HTVA", -1)).hasSize(2);
        assertThat(texte).contains("150,00", "24,00", "174,00");
    }

    @Test
    @DisplayName("porte les conditions de paiement et la mention de conservation")
    void mentionsLegales() throws Exception {
        String texte = texteDu(generateur.engendrer(factureMultiTaux(Locale.FRENCH)));

        assertThat(texte).contains("acquittée");
        assertThat(texte).contains("sept ans");
    }

    @Test
    @DisplayName("la facture est emise dans la langue du membre, en euros")
    void factureEnNeerlandais() throws Exception {
        String texte = texteDu(generateur.engendrer(factureMultiTaux(Locale.forLanguageTag("nl"))));

        assertThat(texte).contains("Factuur", "Gefactureerd aan", "Maatstaf van heffing");
        assertThat(texte).doesNotContain("Base imposable");
    }

    @Test
    @DisplayName("en anglais aussi, les montants restent en euros et non en dollars")
    void deviseForceeEnEuros() throws Exception {
        String texte = texteDu(generateur.engendrer(factureMultiTaux(Locale.ENGLISH)));

        assertThat(texte).contains("Invoice", "Taxable base");
        assertThat(texte)
                .as("Une locale anglaise non contrainte imprimerait des dollars")
                .doesNotContain("$");
    }

    @Test
    @DisplayName("un membre sans adresse obtient quand meme sa facture")
    void clientSansAdresse() throws Exception {
        DocumentFacture sansAdresse = new DocumentFacture("2026-0043",
                Instant.parse("2026-08-22T14:30:00Z"), "CMD-2026-0108",
                Instant.parse("2026-08-22T14:28:00Z"),
                new DocumentFacture.ClientFacture("Jean Sansadresse", null, null, null, null,
                        "Belgique"),
                List.of(new DocumentFacture.LigneFacture("Ampoule H7", 2,
                        new BigDecimal("9.90"), new BigDecimal("21.00"), new BigDecimal("23.96"), null)),
                new VentilationTva(List.of(new VentilationTva.TrancheTva(
                        new BigDecimal("21"), new BigDecimal("19.80"), new BigDecimal("4.16")))),
                new BigDecimal("19.80"), new BigDecimal("4.16"), new BigDecimal("23.96"),
                Locale.FRENCH);

        String texte = texteDu(generateur.engendrer(sansAdresse));

        assertThat(texte).contains("Jean Sansadresse", "2026-0043");
    }

    @Test
    @DisplayName("facture d'atelier : intervention, heures, à régler à l'échéance, renvoi à la facture complétée")
    void factureDAtelier() throws IOException {
        DocumentFacture atelier = new DocumentFacture("2026-0050", Instant.parse("2026-11-24T15:00:00Z"),
                null, null, marie(),
                List.of(new DocumentFacture.LigneFacture("Main-d'œuvre (heure)", "1,5 h",
                        new BigDecimal("65.00"), new BigDecimal("21.00"), new BigDecimal("117.98"), null)),
                new VentilationTva(List.of(new VentilationTva.TrancheTva(new BigDecimal("21"),
                        new BigDecimal("97.50"), new BigDecimal("20.48")))),
                new BigDecimal("97.50"), new BigDecimal("20.48"), new BigDecimal("117.98"),
                Locale.FRENCH, "INT-2026-0012", LocalDate.of(2026, 11, 24),
                "2026-0042", Instant.parse("2026-10-02T10:00:00Z"));

        String texte = texteDu(generateur.engendrer(atelier));

        assertThat(texte).contains("Intervention", "INT-2026-0012", "1,5 h");
        assertThat(texte).contains("À régler à l'atelier. Échéance : 24 novembre 2026.");
        assertThat(texte).contains("Complète la facture 2026-0042 du 02/10/2026.");
        assertThat(texte).doesNotContain("Facture acquittée", "Commande :");
    }

    private static DocumentFacture deuxVidanges(Locale langue) {
        return new DocumentFacture("2026-0044", Instant.parse("2026-08-22T14:30:00Z"), "CMD-2026-0109",
                Instant.parse("2026-08-22T14:28:00Z"), marie(),
                List.of(new DocumentFacture.LigneFacture("Vidange", 1, new BigDecimal("80.00"),
                                new BigDecimal("21.00"), new BigDecimal("96.80"), null,
                                new DocumentFacture.VehiculeDeLaLigne("1-ABC-123", "WVWZZZ1KZAW000001")),
                        new DocumentFacture.LigneFacture("Vidange", 1, new BigDecimal("80.00"),
                                new BigDecimal("21.00"), new BigDecimal("96.80"), null,
                                new DocumentFacture.VehiculeDeLaLigne("1-ABC-124", null))),
                new VentilationTva(List.of(new VentilationTva.TrancheTva(new BigDecimal("21"),
                        new BigDecimal("160.00"), new BigDecimal("33.60")))),
                new BigDecimal("160.00"), new BigDecimal("33.60"), new BigDecimal("193.60"), langue);
    }

    @Test
    @DisplayName("prestation commandée : la ligne nomme son véhicule, avec le châssis quand il est connu")
    void vehiculeSousLaLigne() throws IOException {
        String texte = texteDu(generateur.engendrer(deuxVidanges(Locale.FRENCH)));

        assertThat(texte)
                .contains("Véhicule : 1-ABC-123, châssis WVWZZZ1KZAW000001")
                .contains("Véhicule : 1-ABC-124")
                .doesNotContain("1-ABC-124, châssis");
    }

    @Test
    @DisplayName("le véhicule de la ligne se rédige dans la langue de la facture")
    void vehiculeSousLaLigneEnNeerlandais() throws IOException {
        assertThat(texteDu(generateur.engendrer(deuxVidanges(Locale.forLanguageTag("nl")))))
                .contains("Voertuig: 1-ABC-123, chassisnummer WVWZZZ1KZAW000001")
                .contains("Voertuig: 1-ABC-124");
    }

    @Test
    @DisplayName("une pièce commandée ne nomme aucun véhicule")
    void pieceSansVehicule() throws Exception {
        assertThat(texteDu(generateur.engendrer(factureMultiTaux(Locale.FRENCH)))).doesNotContain("Véhicule :");
    }

    private static DocumentFacture atelierAvecVehicule(Locale langue, DocumentFacture.VehiculeDuDocument vehicule) {
        return new DocumentFacture("2026-0051", Instant.parse("2026-11-24T15:00:00Z"), null, null, marie(),
                List.of(new DocumentFacture.LigneFacture("Main-d'œuvre (heure)", "1,5 h",
                        new BigDecimal("65.00"), new BigDecimal("21.00"), new BigDecimal("117.98"), null)),
                new VentilationTva(List.of(new VentilationTva.TrancheTva(new BigDecimal("21"),
                        new BigDecimal("97.50"), new BigDecimal("20.48")))),
                new BigDecimal("97.50"), new BigDecimal("20.48"), new BigDecimal("117.98"),
                langue, "INT-2026-0013", LocalDate.of(2026, 11, 24), null, null, vehicule);
    }

    @Test
    @DisplayName("facture d'atelier : plaque, numéro de châssis et kilométrage relevé du véhicule")
    void vehiculeDeLaFactureDAtelier() throws IOException {
        String texte = texteDu(generateur.engendrer(atelierAvecVehicule(Locale.FRENCH,
                new DocumentFacture.VehiculeDuDocument("1-ABC-123", "WVWZZZ1KZAW000001", 123_456))));

        assertThat(texte)
                .contains("Véhicule", "Plaque : 1-ABC-123", "Numéro de châssis : WVWZZZ1KZAW000001");
        // L'extracteur de texte ajoute une espace autour de l'espace fine des milliers.
        assertThat(texte.replace(" ", "")).contains("Kilométragerelevé:123\u202F456km");
    }

    @Test
    @DisplayName("le véhicule de la facture d'atelier se rédige dans la langue du document")
    void vehiculeDeLaFactureDAtelierEnNeerlandais() throws IOException {
        assertThat(texteDu(generateur.engendrer(atelierAvecVehicule(Locale.forLanguageTag("nl"),
                new DocumentFacture.VehiculeDuDocument("1-ABC-123", "WVWZZZ1KZAW000001", 987)))))
                .contains("Nummerplaat: 1-ABC-123", "Chassisnummer: WVWZZZ1KZAW000001",
                        "Afgelezen kilometerstand: 987 km");
    }

    @Test
    @DisplayName("facture d'atelier d'avant le relevé : la plaque seule, sans ligne vide pour le reste")
    void vehiculeSansChassisNiKilometrage() throws IOException {
        String texte = texteDu(generateur.engendrer(atelierAvecVehicule(Locale.FRENCH,
                new DocumentFacture.VehiculeDuDocument("1-ABC-123", null, null))));

        assertThat(texte).contains("Plaque : 1-ABC-123").doesNotContain("Numéro de châssis", "Kilométrage relevé");
    }

    @Test
    @DisplayName("le pays du client, saisi en français, s'imprime dans la langue de la facture")
    void paysDuClientDansLaLangueDuDocument() throws Exception {
        assertThat(texteDu(generateur.engendrer(factureMultiTaux(Locale.forLanguageTag("nl")))))
                .contains("1050 Ixelles België");
        assertThat(texteDu(generateur.engendrer(factureMultiTaux(Locale.ENGLISH))))
                .contains("1050 Ixelles Belgium");
        assertThat(texteDu(generateur.engendrer(factureMultiTaux(Locale.FRENCH))))
                .contains("1050 Ixelles Belgique");
    }
}
