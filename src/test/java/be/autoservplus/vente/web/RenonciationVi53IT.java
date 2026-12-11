package be.autoservplus.vente.web;

import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.support.VehiculesDeTest;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.identite.domain.TypeDocumentConsentement;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.service.CommandeService;
import be.autoservplus.vente.service.ConfirmationCommande;
import be.autoservplus.vente.service.PanierService;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Renonciation VI.53 (F12-a), sur un PostgreSQL réel.
 *
 * <p>Vérifie ce qui ne se voit qu'en base : les <b>deux</b> écritures de V31, l'état
 * sur {@code commande.renonciation_vi53} et la preuve dans {@code consentement}, et
 * le fait que le refus s'écrit autant que l'accord.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Renonciation VI.53 (integration)")
class RenonciationVi53IT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);

    @Autowired private MockMvc mvc;
    @Autowired private PanierService paniers;
    @Autowired private CommandeService commandes;
    @Autowired private CommandeRepository commandeRepository;
    @Autowired private PrestationRepository prestations;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private JdbcTemplate jdbc;

    private String membre;

    @BeforeEach
    void setUp() {
        membre = "vi53-" + COMPTEUR.getAndIncrement() + "@exemple.be";
        utilisateurs.save(MembresDeTest.membre(membre, "$2a$12$abcdefghijklmnopqrstuv",
                "Test", "Alex"));
    }

    /**
     * Le seed ne crée AUCUNE pièce (V16 ne seede que des prestations). Les cas
     * « panier de pièces » doivent donc fabriquer la leur : un test qui se sauterait
     * faute de donnée ne prouverait rien.
     */
    private UUID unePiece() {
        jdbc.update("""
                INSERT INTO piece (categorie_id, reference_fabricant, libelle, prix_htva,
                                   quantite_stock)
                VALUES ((SELECT id FROM categorie WHERE type = 'PIECE' LIMIT 1), ?, ?, 9.00, 10)
                """, "REF-VI53-" + membre, "Piece de test VI53");
        return jdbc.queryForObject("SELECT reference FROM piece WHERE reference_fabricant = ?",
                UUID.class, "REF-VI53-" + membre);
    }

    private UUID unePrestation() {
        return prestations.findByActifTrueOrderByLibelleAsc().get(0).getReference();
    }

    private long nombreDePreuves(boolean accorde) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM consentement c
                JOIN utilisateur u ON u.id = c.utilisateur_id
                WHERE u.email = ? AND c.type_document = ? AND c.accorde = ?
                """, Long.class, membre,
                TypeDocumentConsentement.RENONCIATION_RETRACTATION.name(), accorde);
    }

    @Nested
    @DisplayName("Etat et preuve, dans la meme transaction")
    class EtatEtPreuve {

        @Test
        @WithMockUser
        @DisplayName("case cochee : colonne a true ET preuve accorde=true")
        void renonciationConsentie() {
            paniers.ajouterService(membre, unePrestation(), 1);
            VehiculesDeTest.pourLesPrestationsDuPanier(membre, paniers, vehicules, utilisateurs);

            var confirmation = commandes.passerCommande(membre, true, true, "127.0.0.1");

            var commande = commandeRepository.findByReference(confirmation.reference())
                    .orElseThrow();
            assertThat(commande.isRenonciationVi53())
                    .as("c est l ETAT que F30 lira pour decider")
                    .isTrue();
            assertThat(nombreDePreuves(true))
                    .as("et la PREUVE horodatee vit dans consentement, comme les CGV")
                    .isEqualTo(1);
            // Les deux preuves, CGV et renonciation, désignent cette commande (V52).
            assertThat(jdbc.queryForList(
                    "SELECT type_document FROM consentement WHERE commande_id = ? ORDER BY type_document",
                    String.class, commande.getId()))
                    .containsExactly("CGV", "RENONCIATION_RETRACTATION");
        }

        @Test
        @WithMockUser
        @DisplayName("case non cochee : colonne a false ET preuve accorde=false")
        void refusEnregistreAussi() {
            paniers.ajouterService(membre, unePrestation(), 1);
            VehiculesDeTest.pourLesPrestationsDuPanier(membre, paniers, vehicules, utilisateurs);

            var confirmation = commandes.passerCommande(membre, true, false, "127.0.0.1");

            var commande = commandeRepository.findByReference(confirmation.reference())
                    .orElseThrow();
            assertThat(commande.isRenonciationVi53()).isFalse();
            assertThat(nombreDePreuves(false))
                    .as("sans ligne, l absence serait ambigue entre « a refuse » et "
                            + "« jamais interroge »")
                    .isEqualTo(1);
        }

        @Test
        @WithMockUser
        @DisplayName("les deux ecritures vont ensemble : jamais d etat sans preuve")
        void atomicite() {
            paniers.ajouterService(membre, unePrestation(), 1);
            VehiculesDeTest.pourLesPrestationsDuPanier(membre, paniers, vehicules, utilisateurs);
            commandes.passerCommande(membre, true, true, "127.0.0.1");

            long etats = jdbc.queryForObject("""
                    SELECT count(*) FROM commande c
                    JOIN utilisateur u ON u.id = c.membre_id
                    WHERE u.email = ? AND c.renonciation_vi53 = true
                    """, Long.class, membre);

            assertThat(etats).isEqualTo(nombreDePreuves(true));
        }
    }

    @Nested
    @DisplayName("Validation serveur")
    class ValidationServeur {

        @Test
        @WithMockUser
        @DisplayName("une case cochee sur un panier de PIECES est ignoree")
        void panierDePiecesIgnoreLaCase() {
            paniers.ajouterPiece(membre, unePiece(), 1);

            var confirmation = commandes.passerCommande(membre, true, true, "127.0.0.1");

            assertThat(commandeRepository.findByReference(confirmation.reference())
                    .orElseThrow().isRenonciationVi53())
                    .as("jamais confiance au client : la renonciation n a de sens que "
                            + "pour un service")
                    .isFalse();
            assertThat(nombreDePreuves(true))
                    .as("et aucune preuve n est ecrite pour une question jamais posee")
                    .isZero();
        }

        @Test
        @WithMockUser
        @DisplayName("aucune preuve n est ecrite pour un panier de pieces")
        void aucunePreuveSansService() {
            paniers.ajouterPiece(membre, unePiece(), 1);
            commandes.passerCommande(membre, true, false, "127.0.0.1");

            assertThat(nombreDePreuves(false)).isZero();
        }
    }

    @Nested
    @DisplayName("Presentation de la case")
    class Presentation {

        @Test
        @WithMockUser
        @DisplayName("presentee sur un recapitulatif de services, et NON pre-cochee")
        void presenteeSurUnPanierDeServices() throws Exception {
            paniers.ajouterService(membre, unePrestation(), 1);
            VehiculesDeTest.pourLesPrestationsDuPanier(membre, paniers, vehicules, utilisateurs);

            mvc.perform(get("/commande").with(user(membre)))
                    .andExpect(status().isOk())
                    // Assertion PRÉCISE sur la balise elle-même : une case pré-cochée
                    // vaudrait consentement implicite, et chercher « checked » n'importe
                    // ou dans la page rendrait le test dépendant du reste du gabarit.
                    .andExpect(content().string(containsString(
                            "name=\"renonciationVi53\" value=\"true\">")))
                    // Le client ne voit l'heure limite qu'au retour du paiement : l'échéance de
                    // 30 minutes (RM-21), seul délai annoncé, est dite avant qu'il valide, avec ce
                    // qu'il advient d'un paiement commencé. La page suit la langue de la JVM.
                    .andExpect(content().string(matchesPattern(
                            "(?s).*(pendant 30 minutes|30 minuten voor u|for you for 30 minutes).*")))
                    .andExpect(content().string(matchesPattern(
                            "(?s).*(Un paiement commencé dans ce délai est honoré|Een betaling die binnen deze termijn"
                                    + " begonnen is, wordt aanvaard|A payment started within this time is honoured).*")));
        }

        @Test
        @WithMockUser
        @DisplayName("absente d un recapitulatif de pieces")
        void absenteSurUnPanierDePieces() throws Exception {
            paniers.ajouterPiece(membre, unePiece(), 1);

            mvc.perform(get("/commande").with(user(membre)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("renonciationVi53"))));
        }
    }

    /**
     * Confirmation du contrat (art. VI.46, § 7, CDE) composée sur une commande réelle :
     * les preuves que V52 rattache à la commande désignent la version des CGV et la
     * renonciation, et le PDF joint porte le texte gelé de V53 avec l'identité du garage.
     */
    @Nested
    @DisplayName("Confirmation du contrat, composée depuis les preuves de la commande")
    class ConfirmationDuContrat {

        @Autowired private ConfirmationCommande confirmation;

        private String texte(byte[] document) throws IOException {
            PdfReader lecteur = new PdfReader(document);
            PdfTextExtractor extracteur =
                    new PdfTextExtractor(lecteur);
            StringBuilder texte = new StringBuilder();
            for (int page = 1; page <= lecteur.getNumberOfPages(); page++) {
                texte.append(extracteur.getTextFromPage(page)).append('\n');
            }
            return texte.toString();
        }

        @Test
        @WithMockUser
        @DisplayName("prestation avec renonciation : CGV-2026-05 jointes, texte VI.53 coché confirmé")
        void prestationAvecRenonciation() throws Exception {
            paniers.ajouterService(membre, unePrestation(), 1);
            VehiculesDeTest.pourLesPrestationsDuPanier(membre, paniers, vehicules, utilisateurs);
            var passee = commandes.passerCommande(membre, true, true, "127.0.0.1");
            var commande = commandeRepository.findByReference(passee.reference()).orElseThrow();

            var details = confirmation.composer(commande);

            assertThat(details.prestations()).isTrue();
            assertThat(details.pieces()).isFalse();
            assertThat(details.versionCgv()).isEqualTo("CGV-2026-05");
            assertThat(details.renonciation()).isNotNull();
            assertThat(details.renonciation().version()).isEqualTo("VI53-2026-02");
            assertThat(details.renonciation().libelle()).startsWith("Je demande que la prestation soit exécutée immédiatement");
            assertThat(details.piecesJointes()).hasSize(2);
            String cgv = texte(details.piecesJointes().get(0).contenu());
            assertThat(cgv).contains("Version CGV-2026-05")
                    .contains("pour la commande " + commande.getNumero())
                    .contains("Numéro d'entreprise (BCE)")
                    .contains("Article 7. Droit de rétractation");
            assertThat(texte(details.piecesJointes().get(1).contenu()))
                    .contains("Modèle de formulaire de rétractation");
        }

        @Test
        @WithMockUser
        @DisplayName("commande de pièces : rien à confirmer côté renonciation, CGV jointes")
        void commandeDePieces() {
            paniers.ajouterPiece(membre, unePiece(), 1);
            var passee = commandes.passerCommande(membre, true, false, "127.0.0.1");
            var commande = commandeRepository.findByReference(passee.reference()).orElseThrow();

            var details = confirmation.composer(commande);

            assertThat(details.pieces()).isTrue();
            assertThat(details.renonciation()).isNull();
            assertThat(details.versionCgv()).isEqualTo("CGV-2026-05");
            assertThat(details.lignes()).singleElement()
                    .satisfies(ligne -> assertThat(ligne.libelle()).isEqualTo("Piece de test VI53"));
        }
    }
}
