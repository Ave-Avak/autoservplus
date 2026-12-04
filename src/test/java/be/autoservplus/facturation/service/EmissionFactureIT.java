package be.autoservplus.facturation.service;

import be.autoservplus.support.CommandesDeTest;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.support.VehiculesDeTest;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.repository.FactureRepository;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Emission de la facture au bout de la chaine reelle : panier, commande, paiement,
 * webhook, puis la facture, produite par le listener AFTER_COMMIT (F31).
 *
 * <p>Volontairement <b>sans</b> {@code @Transactional} de classe, comme
 * {@code NotificationInterventionIT} : le contrat teste EST le commit. Une
 * transaction englobante rollbackee empecherait le listener de se declencher et ce
 * fichier ne prouverait rien. Consequence : les donnees restent en base du conteneur
 * (jetable, un par classe), d ou les references uniques par test.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@WithMockUser(username = "marie@exemple.be")
@DisplayName("Emission de la facture apres paiement (integration)")
class EmissionFactureIT extends SocleIntegration {

    /** Sans rollback, chaque test laisse ses donnees : les references doivent differer. */
    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PrestationRepository prestations;
    @Autowired private PanierService panierService;
    @Autowired private CommandeRepository commandes;
    @Autowired private FactureRepository factures;
    @Autowired private FactureService factureService;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    private Categorie categorie;

    @BeforeEach
    void setUp() {
        transactions.executeWithoutResult(statut -> {
            utilisateurs.findByEmail("marie@exemple.be")
                    .orElseGet(() -> utilisateurs.save(MembresDeTest.membre(
                            "marie@exemple.be", "$2a$12$h", "Dupont", "Marie")));
            categorie = categories.findByCode("IT-FAC-CAT")
                    .orElseGet(() -> categories.save(
                            new Categorie("IT-FAC-CAT", "Pieces", TypeCategorie.PIECE)));
        });
    }

    private Piece piece(String prixHtva, String tauxTva) {
        return transactions.execute(statut -> {
            Piece piece = new Piece(categorie, "IT-FAC-" + COMPTEUR.getAndIncrement(),
                    "Piece de test", new BigDecimal(prixHtva));
            piece.setTauxTva(new BigDecimal(tauxTva));
            piece.setQuantiteStock(50);
            return pieces.save(piece);
        });
    }

    /** Panier converti en commande. Retourne la reference de la commande. */
    private UUID commander(Piece piece, int quantite) throws Exception {
        panierService.ajouterPiece("marie@exemple.be", piece.getReference(), quantite);
        String redirection = mvc.perform(post("/commande").with(csrf()).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        return UUID.fromString(CommandesDeTest.reference(redirection, jdbc));
    }

    /** Paie la commande jusqu au webhook confirme : c est le commit qui declenche tout. */
    private void payer(UUID referenceCommande) throws Exception {
        notifier(regler(referenceCommande));
    }

    /** Ouvre le paiement et le règle chez le prestataire, sans notification. Rend sa référence. */
    private String regler(UUID referenceCommande) throws Exception {
        String redirection = mvc.perform(
                        post("/commande/{ref}/payer", referenceCommande).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        String referencePrestataire = redirection.substring(redirection.lastIndexOf('/') + 1);
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.REUSSI);
        return referencePrestataire;
    }

    private void notifier(String referencePrestataire) throws Exception {
        mvc.perform(post("/webhooks/paiement").with(anonymous())
                .param("id", referencePrestataire)).andExpect(status().isOk());
    }

    /** Facture d une commande, lue dans sa propre transaction (la classe n en a pas). */
    private Facture factureDe(UUID referenceCommande) {
        return transactions.execute(statut ->
                factureService.factureDe(referenceCommande).orElseThrow());
    }

    private String referencePrestataireDe(UUID referenceCommande) {
        return jdbc.queryForObject("""
                SELECT p.reference_mollie FROM paiement p
                JOIN commande c ON c.id = p.commande_id
                WHERE c.reference = ?
                """, String.class, referenceCommande);
    }

    @Test
    @DisplayName("le paiement confirme fait naitre la facture, numerotee et montants figes")
    void factureEmiseApresLeCommit() throws Exception {
        Piece plaquettes = piece("19.99", "21.00");
        UUID referenceCommande = commander(plaquettes, 2);

        payer(referenceCommande);

        Facture facture = factureDe(referenceCommande);
        assertThat(facture.getNumero()).matches("2\\d{3}-\\d{4}");
        assertThat(facture.getMontantHtva()).isEqualByComparingTo("39.98");
        assertThat(facture.getMontantTva()).isEqualByComparingTo("8.40");
        assertThat(facture.getMontantTvac()).isEqualByComparingTo("48.38");
        assertThat(facture.getTauxTvaApplique()).isEqualByComparingTo("21.00");
        assertThat(facture.getCheminPdf())
                .as("Aucun PDF a l emission : il sera fabrique a la premiere demande")
                .isNull();
        assertThat(commandes.findByReference(referenceCommande).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.PAYEE);
    }

    @Test
    @DisplayName("webhook rejoue : une seule facture, un seul numero consomme")
    void idempotenceSurRejeuDuWebhook() throws Exception {
        Piece piece = piece("10.00", "21.00");
        UUID referenceCommande = commander(piece, 1);
        payer(referenceCommande);
        String numeroInitial = factureDe(referenceCommande).getNumero();

        // Trois rejeux du meme webhook, comme un prestataire qui reessaie.
        String referencePrestataire = referencePrestataireDe(referenceCommande);
        notifier(referencePrestataire);
        notifier(referencePrestataire);
        notifier(referencePrestataire);

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM facture f
                JOIN commande c ON c.id = f.commande_id
                WHERE c.reference = ?
                """, Integer.class, referenceCommande))
                .as("Une commande, au plus une facture")
                .isEqualTo(1);
        assertThat(factureDe(referenceCommande).getNumero()).isEqualTo(numeroInitial);
    }

    @Test
    @DisplayName("prestataire en panne pendant la notification : 503 sans détail, rien d'écrit, puis le rejeu traite une seule fois")
    void panneDuPrestatairePendantLaNotification() throws Exception {
        Piece piece = piece("10.00", "21.00");
        UUID referenceCommande = commander(piece, 2);
        String referencePrestataire = regler(referenceCommande);
        Map<String, Object> avant = etatDe(referenceCommande, piece);

        prestataireFictif.programmerPanne(referencePrestataire, true);
        MockHttpServletResponse reponse = mvc.perform(post("/webhooks/paiement").with(anonymous())
                        .param("id", referencePrestataire))
                .andExpect(status().isServiceUnavailable())
                .andReturn().getResponse();

        // Ni corps ni message : rien du prestataire ne sort dans la réponse.
        assertThat(reponse.getContentAsString()).isEmpty();
        assertThat(reponse.getErrorMessage()).isNull();
        // Le statut est relu avant toute écriture : la panne ne laisse rien derrière elle.
        assertThat(etatDe(referenceCommande, piece)).isEqualTo(avant)
                .containsEntry("commande", "EN_ATTENTE_PAIEMENT").containsEntry("factures", 0L);

        // La panne levée, le prestataire rejoue la même notification, deux fois ici.
        prestataireFictif.programmerPanne(referencePrestataire, false);
        notifier(referencePrestataire);
        notifier(referencePrestataire);

        assertThat(etatDe(referenceCommande, piece))
                .containsEntry("commande", "PAYEE").containsEntry("paiement", "REUSSI")
                .containsEntry("factures", 1L).containsEntry("stock", 48);
    }

    /** Ce qu'une notification traitée change : la commande, le paiement, la facture et le stock. */
    private Map<String, Object> etatDe(UUID referenceCommande, Piece piece) {
        return jdbc.queryForMap("""
                SELECT c.statut AS commande, c.date_paiement, c.updated_at AS commande_modifiee,
                       p.statut AS paiement, p.updated_at AS paiement_modifie,
                       (SELECT count(*) FROM facture f WHERE f.commande_id = c.id) AS factures,
                       (SELECT quantite_stock FROM piece WHERE id = ?) AS stock
                FROM commande c JOIN paiement p ON p.commande_id = c.id
                WHERE c.reference = ?
                """, piece.getId(), referenceCommande);
    }

    @Test
    @DisplayName("modifier le catalogue apres coup ne reecrit pas la facture emise")
    void montantsFigesApresEmission() throws Exception {
        Piece piece = piece("100.00", "21.00");
        UUID referenceCommande = commander(piece, 1);
        payer(referenceCommande);

        // Le garage double son prix apres l encaissement.
        transactions.executeWithoutResult(statut -> {
            Piece rechargee = pieces.findByReference(piece.getReference()).orElseThrow();
            rechargee.modifierPrix(new BigDecimal("200.00"));
            rechargee.renommer("Piece renommee");
            pieces.saveAndFlush(rechargee);
        });

        Facture facture = factureDe(referenceCommande);
        assertThat(facture.getMontantHtva())
                .as("La facture porte le prix encaisse, pas le catalogue du jour")
                .isEqualByComparingTo("100.00");
        assertThat(facture.getMontantTvac()).isEqualByComparingTo("121.00");
        // La ligne facturee garde aussi son libelle fige.
        assertThat(jdbc.queryForObject("""
                SELECT l.libelle_fige FROM ligne_panier l
                JOIN commande c ON c.id = l.commande_id
                WHERE c.reference = ?
                """, String.class, referenceCommande))
                .isEqualTo("Piece de test");
    }

    @Test
    @DisplayName("taux mixtes : le taux unique est NULL, les montants restent coherents")
    void factureMultiTaux() throws Exception {
        Piece standard = piece("100.00", "21.00");
        Piece reduit = piece("50.00", "6.00");
        panierService.ajouterPiece("marie@exemple.be", standard.getReference(), 1);
        UUID referenceCommande = commander(reduit, 1);

        payer(referenceCommande);

        Facture facture = factureDe(referenceCommande);
        assertThat(facture.getTauxTvaApplique())
                .as("Aucun taux unique n est vrai sur une facture multi-taux")
                .isNull();
        assertThat(facture.getMontantHtva()).isEqualByComparingTo("150.00");
        assertThat(facture.getMontantTva()).isEqualByComparingTo("24.00");
        assertThat(facture.getMontantTvac()).isEqualByComparingTo("174.00");

        VentilationTva ventilation = transactions.execute(statut ->
                factureService.ventilationDe(
                        factures.findByReference(facture.getReference()).orElseThrow()));
        assertThat(ventilation.tranches())
                .extracting(v -> v.taux().toPlainString(), v -> v.montantTva().toPlainString())
                .containsExactly(tuple6(), tuple21());
    }

    @Test
    @DisplayName("commande d'une prestation : la facture, sa ventilation et le détail du membre portent la ligne")
    void factureDUnePrestation() throws Exception {
        Prestation vidange = transactions.execute(statut -> {
            Categorie atelier = categories.findByCode("IT-FAC-ATE").orElseGet(() -> categories.save(
                    new Categorie("IT-FAC-ATE", "Entretien", TypeCategorie.SERVICE)));
            return prestations.save(new Prestation(atelier, "IT-FAC-" + COMPTEUR.getAndIncrement(),
                    "Vidange de test", new BigDecimal("49.00"), 30));
        });
        panierService.ajouterService("marie@exemple.be", vidange.getReference(), 1);
        VehiculesDeTest.pourLesPrestationsDuPanier("marie@exemple.be", panierService, vehicules, utilisateurs);
        String redirection = mvc.perform(post("/commande").with(csrf()).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        UUID referenceCommande = UUID.fromString(
                CommandesDeTest.reference(redirection, jdbc));

        payer(referenceCommande);

        Facture facture = factureDe(referenceCommande);
        assertThat(facture.getTauxTvaApplique()).isEqualByComparingTo("21.00");
        assertThat(facture.getMontantTvac()).isEqualByComparingTo("59.29");
        transactions.executeWithoutResult(statut -> {
            Facture relue = factures.findByReference(facture.getReference()).orElseThrow();
            assertThat(factureService.ventilationDe(relue).tranches())
                    .extracting(v -> v.taux().toPlainString(), v -> v.montantTva().toPlainString())
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("21", "10.29"));
            assertThat(factureService.lignesDuDocument(relue))
                    .singleElement()
                    .satisfies(ligne -> assertThat(ligne.toString()).contains("Vidange de test").contains("49.00"));
        });
        mvc.perform(get("/commandes/{ref}", referenceCommande))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Vidange de test")));
    }

    private static org.assertj.core.groups.Tuple tuple6() {
        return org.assertj.core.groups.Tuple.tuple("6", "3.00");
    }

    private static org.assertj.core.groups.Tuple tuple21() {
        return org.assertj.core.groups.Tuple.tuple("21", "21.00");
    }
}
