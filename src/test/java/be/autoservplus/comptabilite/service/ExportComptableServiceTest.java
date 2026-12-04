package be.autoservplus.comptabilite.service;

import be.autoservplus.comptabilite.repository.ExportComptableRepository;
import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.facturation.domain.Avoir;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.service.FactureService;
import be.autoservplus.facturation.service.VentilationTva;
import be.autoservplus.facturation.service.VentilationTva.TrancheTva;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.reservation.domain.ParametreAtelier;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import be.autoservplus.vente.domain.Commande;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.MessageSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le journal des factures et celui des notes de crédit donnent une ligne par taux de TVA.
 * La période ne compte pas ici : le dépôt rend ce que le test lui fait rendre.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Export comptable : une ligne par taux de TVA")
class ExportComptableServiceTest {

    private static final LocalDate JOUR = LocalDate.of(2026, 9, 14);
    private static final Instant EMISSION = Instant.parse("2026-09-14T09:00:00Z");

    @Mock private ExportComptableRepository pieces;
    @Mock private ParametreAtelierRepository parametres;
    @Mock private ParametreAtelier atelier;
    @Mock private MessageSource messages;
    @Mock private IdentiteGarage identite;
    @Mock private FactureService factures;

    private ExportComptableService export;
    private Utilisateur marie;

    @BeforeEach
    void setUp() {
        when(parametres.courants()).thenReturn(atelier);
        when(atelier.zone()).thenReturn(ZoneId.of("Europe/Brussels"));
        when(identite.langueParDefaut()).thenReturn(Langue.fr);
        // L'en-tête et les libellés sont rendus par leur clé : seules les lignes sont lues.
        lenient().when(messages.getMessage(anyString(), any(), any()))
                .thenAnswer(appel -> appel.getArgument(0));
        export = new ExportComptableService(pieces, parametres, messages, identite, factures);
        marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
    }

    private Facture facture(String numero, String htva, String tva, String taux) {
        BigDecimal base = new BigDecimal(htva);
        BigDecimal taxe = new BigDecimal(tva);
        Commande commande = new Commande("CMD-2026-0001", marie, base, taxe, base.add(taxe), EMISSION);
        return Facture.pourCommande(numero, (short) 2026, 1, commande,
                taux == null ? null : new BigDecimal(taux), EMISSION);
    }

    private static List<String> lignes(String csv) {
        // La première ligne est l'en-tête.
        return csv.lines().skip(1).toList();
    }

    @Test
    @DisplayName("facture à un seul taux : une ligne, les montants figés du document, rien n'est relu")
    void tauxUnique() {
        Facture facture = facture("2026-0001", "39.98", "8.40", "21.00");
        when(pieces.facturesEmises(any(), any())).thenReturn(List.of(facture));

        List<String> lignes = lignes(export.facturesEnCsv(JOUR, JOUR));

        assertThat(lignes).singleElement().asString()
                .startsWith("2026-0001;14/09/2026;Marie Dupont;CMD-2026-0001;")
                .contains(";39,98;8,40;48,38;21,00;");
        verify(factures, never()).ventilationDe(any());
    }

    @Test
    @DisplayName("facture à 6 et à 21 % : deux lignes sous le même numéro, dont la somme est le total")
    void deuxTaux() {
        Facture facture = facture("2026-0002", "70.01", "10.20", null);
        when(pieces.facturesEmises(any(), any())).thenReturn(List.of(facture));
        when(factures.ventilationDe(facture)).thenReturn(new VentilationTva(List.of(
                new TrancheTva(new BigDecimal("6.00"), new BigDecimal("30.03"), new BigDecimal("1.80")),
                new TrancheTva(new BigDecimal("21.00"), new BigDecimal("39.98"), new BigDecimal("8.40")))));

        List<String> lignes = lignes(export.facturesEnCsv(JOUR, JOUR));

        assertThat(lignes).hasSize(2).allSatisfy(ligne -> assertThat(ligne).startsWith("2026-0002;"));
        assertThat(lignes.get(0)).contains(";30,03;1,80;31,83;6,00;");
        assertThat(lignes.get(1)).contains(";39,98;8,40;48,38;21,00;");
    }

    @Test
    @DisplayName("ventilation qui ne retrouve pas les totaux de la facture : une ligne, les montants du "
            + "document, taux vide")
    void ventilationInfidele() {
        Facture facture = facture("2026-0003", "70.01", "10.20", null);
        when(pieces.facturesEmises(any(), any())).thenReturn(List.of(facture));
        when(factures.ventilationDe(facture)).thenReturn(new VentilationTva(List.of(
                new TrancheTva(new BigDecimal("6.00"), new BigDecimal("30.03"), new BigDecimal("1.80")),
                new TrancheTva(new BigDecimal("21.00"), new BigDecimal("39.98"), new BigDecimal("8.41")))));

        List<String> lignes = lignes(export.facturesEnCsv(JOUR, JOUR));

        assertThat(lignes).singleElement().asString().contains(";70,01;10,20;80,21;;");
    }

    @Test
    @DisplayName("note de crédit d'une facture à deux taux : deux lignes, celles de sa facture")
    void noteDeCreditParTaux() {
        Facture facture = facture("2026-0004", "70.01", "10.20", null);
        Avoir avoir = Avoir.contrePassant("AV-2026-0001", facture, Avoir.MOTIF_RETRACTATION, EMISSION);
        when(pieces.avoirsEmis(any(), any())).thenReturn(List.of(avoir));
        when(factures.ventilationDe(facture)).thenReturn(new VentilationTva(List.of(
                new TrancheTva(new BigDecimal("6.00"), new BigDecimal("30.03"), new BigDecimal("1.80")),
                new TrancheTva(new BigDecimal("21.00"), new BigDecimal("39.98"), new BigDecimal("8.40")))));

        List<String> lignes = lignes(export.avoirsEnCsv(JOUR, JOUR));

        assertThat(lignes).hasSize(2).allSatisfy(ligne ->
                assertThat(ligne).startsWith("AV-2026-0001;14/09/2026;Marie Dupont;2026-0004;CMD-2026-0001;"));
        assertThat(lignes.get(0)).contains(";30,03;1,80;31,83;6,00;avoir.motif.RETRACTATION_F30");
        assertThat(lignes.get(1)).contains(";39,98;8,40;48,38;21,00;avoir.motif.RETRACTATION_F30");
    }
}
