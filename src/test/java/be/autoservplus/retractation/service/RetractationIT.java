package be.autoservplus.retractation.service;

import be.autoservplus.support.CommandesDeTest;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.facturation.domain.Avoir;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.repository.AvoirRepository;
import be.autoservplus.facturation.service.FactureService;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.retractation.domain.DemandeAnnulation;
import be.autoservplus.retractation.domain.StatutDemandeAnnulation;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.DelaiRetractation;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

/**
 * Rétractation au bout de la chaîne réelle (F30, RM-23) : panier, commande,
 * paiement, facture, demande du membre, décision du garage, puis la note de crédit
 * et le remboursement.
 *
 * <p>Volontairement <b>sans</b> {@code @Transactional} de classe, comme
 * {@code EmissionFactureIT} : la facture naît d'un listener AFTER_COMMIT, et une
 * transaction englobante rollbackee empêcherait tout de se déclencher. Conséquence :
 * les données restent en base du conteneur (jetable, un par classe), d'où les
 * références uniques par test.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@WithMockUser(username = "marie@exemple.be")
@DisplayName("Retractation de bout en bout (integration)")
class RetractationIT extends SocleIntegration {

    /** Sans rollback, chaque test laisse ses données : les références doivent différer. */
    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);

    private static final String MARIE = "marie@exemple.be";
    private static final String JEAN = "jean@exemple.be";
    private static final String ADMIN = "admin@autoservplus.be";
    private static final String MEMBRE = "ROLE_MEMBRE";
    private static final String ADMINISTRATEUR = "ROLE_ADMINISTRATEUR";

    @Autowired private MockMvc mvc;
    @Autowired private Clock horloge;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PanierService panierService;
    @Autowired private CommandeRepository commandes;
    @Autowired private FactureService factures;
    @Autowired private RetractationService retractations;
    @Autowired private AdminRetractationService adminRetractations;
    @Autowired private AvoirRepository avoirs;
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
            utilisateurs.findByEmail("jean@exemple.be")
                    .orElseGet(() -> utilisateurs.save(MembresDeTest.membre(
                            "jean@exemple.be", "$2a$12$h", "Martin", "Jean")));
            categorie = categories.findByCode("IT-RET-CAT")
                    .orElseGet(() -> categories.save(
                            new Categorie("IT-RET-CAT", "Pieces", TypeCategorie.PIECE)));
        });
    }

    // --- montage de la chaîne ------------------------------------------------------------

    private Piece piece(String prixHtva, String tauxTva) {
        return transactions.execute(statut -> {
            Piece piece = new Piece(categorie, "IT-RET-" + COMPTEUR.getAndIncrement(),
                    "Piece de test", new BigDecimal(prixHtva));
            piece.setTauxTva(new BigDecimal(tauxTva));
            piece.setQuantiteStock(50);
            return pieces.save(piece);
        });
    }

    /** Panier, commande, paiement confirmé : la commande ressort PAYEE et facturée. */
    private UUID commandePayee(Piece piece, int quantite) throws Exception {
        panierService.ajouterPiece("marie@exemple.be", piece.getReference(), quantite);
        String redirection = mvc.perform(post("/commande").with(csrf()).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        UUID reference = UUID.fromString(
                CommandesDeTest.reference(redirection, jdbc));

        String paiement = mvc.perform(post("/commande/{ref}/payer", reference).with(csrf()))
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        String referencePrestataire = paiement.substring(paiement.lastIndexOf('/') + 1);
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement").with(anonymous())
                .param("id", referencePrestataire)).andExpect(status().isOk());
        return reference;
    }

    private DemandeAnnulation demanderAnnulation(UUID referenceCommande) {
        return executerEn(MARIE, MEMBRE, () -> retractations.demander(
                "marie@exemple.be", referenceCommande, "piece non compatible"));
    }

    /**
     * Avoir de la commande, charge avec ses associations : la requête du repository
     * fetche la facture et son membre, que le test lit hors transaction.
     */
    private Avoir avoirDe(UUID referenceCommande) {
        UUID reference = jdbc.queryForObject("""
                SELECT a.reference FROM avoir a
                JOIN facture f ON f.id = a.facture_id
                JOIN commande c ON c.id = f.commande_id
                WHERE c.reference = ?
                """, UUID.class, referenceCommande);
        return transactions.execute(statut -> avoirs.findByReference(reference).orElseThrow());
    }

    // --- scenarios --------------------------------------------------------------------

    @Test
    @DisplayName("chaine complete : la validation contre-passe la facture, rembourse et cloture")
    void chaineComplete() throws Exception {
        UUID commande = commandePayee(piece("19.99", "21.00"), 2);
        Facture facture = transactions.execute(s -> factures.factureDe(commande).orElseThrow());
        DemandeAnnulation demande = demanderAnnulation(commande);
        assertThat(demande.getStatut()).isEqualTo(StatutDemandeAnnulation.EN_ATTENTE);

        validerParAdmin(demande.getReference());

        Avoir avoir = avoirDe(commande);
        // Numéro de la suite des avoirs, distincte de celle des factures.
        assertThat(avoir.getNumero()).matches("AV-2\\d{3}-\\d{4}");
        assertThat(avoir.getNumero()).isNotEqualTo(facture.getNumero());
        // Contre-passation au centime : ce sont les montants de la facture, pas un
        // recalcul depuis le catalogue.
        assertThat(avoir.getMontantHtva()).isEqualByComparingTo("39.98");
        assertThat(avoir.getMontantTva()).isEqualByComparingTo("8.40");
        assertThat(avoir.getMontantTvac()).isEqualByComparingTo("48.38");
        assertThat(avoir.getCheminPdf())
                .as("Aucun PDF a l emission : il sera fabrique a la premiere demande")
                .isNull();

        assertThat(commandes.findByReference(commande).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.REMBOURSEE);
        assertThat(jdbc.queryForObject("""
                SELECT p.statut FROM paiement p JOIN commande c ON c.id = p.commande_id
                WHERE c.reference = ? AND p.statut = 'REMBOURSE'
                """, String.class, commande)).isEqualTo("REMBOURSE");
        assertThat(jdbc.queryForObject("""
                SELECT p.reference_remboursement FROM paiement p
                JOIN commande c ON c.id = p.commande_id WHERE c.reference = ?
                """, String.class, commande)).startsWith("re_fictif_");
        // La facture d'origine reste intacte : c'est l'avoir qui la corrige.
        assertThat(jdbc.queryForObject(
                "SELECT montant_tvac FROM facture WHERE id = ?", BigDecimal.class, facture.getId()))
                .isEqualByComparingTo("48.38");
    }

    @Test
    @DisplayName("double validation : un seul avoir, un seul remboursement")
    void doubleValidation() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);
        validerParAdmin(demande.getReference());
        String numeroInitial = avoirDe(commande).getNumero();

        // Second clic de l'administrateur : la machine à états de la demande refuse.
        assertThatThrownBy(() -> validerParAdmin(demande.getReference()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM avoir a
                JOIN facture f ON f.id = a.facture_id
                JOIN commande c ON c.id = f.commande_id
                WHERE c.reference = ?
                """, Integer.class, commande))
                .as("Une facture, au plus un avoir (uq_avoir_facture)")
                .isEqualTo(1);
        assertThat(avoirDe(commande).getNumero()).isEqualTo(numeroInitial);
    }

    @Test
    @DisplayName("une seule demande en attente par commande (index partiel)")
    void uneSeuleDemandeEnAttente() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        demanderAnnulation(commande);

        assertThatThrownBy(() -> demanderAnnulation(commande))
                .isInstanceOf(RetractationImpossibleException.class);

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM demande_annulation d
                JOIN commande c ON c.id = d.commande_id
                WHERE c.reference = ? AND d.statut = 'EN_ATTENTE'
                """, Integer.class, commande)).isEqualTo(1);
    }

    @Test
    @DisplayName("refus motive : aucun avoir, aucun remboursement, la commande reste PAYEE")
    void refusMotive() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);

        refuserParAdmin(demande.getReference(), "Piece deja montee sur le vehicule");

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM avoir a
                JOIN facture f ON f.id = a.facture_id
                JOIN commande c ON c.id = f.commande_id
                WHERE c.reference = ?
                """, Integer.class, commande))
                .as("Un refus ne produit aucun mouvement comptable")
                .isZero();
        assertThat(commandes.findByReference(commande).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.PAYEE);
        assertThat(jdbc.queryForObject("""
                SELECT d.motif_decision FROM demande_annulation d
                JOIN commande c ON c.id = d.commande_id WHERE c.reference = ?
                """, String.class, commande)).isEqualTo("Piece deja montee sur le vehicule");
    }

    @Test
    @DisplayName("apres un refus, le membre peut redemander tant que le delai court")
    void redemandeApresRefus() throws Exception {
        // Un refus porte sur un constat date. Il ne prive pas le consommateur de
        // son droit pour toujours. L'index partiel ne contraint que EN_ATTENTE.
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation premiere = demanderAnnulation(commande);
        refuserParAdmin(premiere.getReference(), "Emballage manquant");

        DemandeAnnulation seconde = demanderAnnulation(commande);

        assertThat(seconde.getReference()).isNotEqualTo(premiere.getReference());
        assertThat(seconde.getStatut()).isEqualTo(StatutDemandeAnnulation.EN_ATTENTE);
    }

    @Test
    @DisplayName("le membre ne peut pas valider sa propre demande (@PreAuthorize)")
    void membreNePeutPasValider() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);

        // Défense en profondeur : la protection d'URL /admin/** n'est pas la seule
        // garde, l'appel direct au service est refusé lui aussi.
        assertThatThrownBy(() -> executerEn(MARIE, MEMBRE, () ->
                adminRetractations.valider(demande.getReference(), "marie@exemple.be")))
                .isInstanceOf(AccessDeniedException.class);
        mvc.perform(post("/admin/retractations/{ref}/valider", demande.getReference())
                        .with(user(MARIE)).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/retractations").with(user(MARIE)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("remboursement refusé par Mollie à la validation : la demande reste en attente, l'écran dit quoi faire")
    void validationRefuseeParMollie() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);
        String chezLePrestataire = jdbc.queryForObject("""
                SELECT p.reference_mollie FROM paiement p JOIN commande c ON c.id = p.commande_id WHERE c.reference = ?
                """, String.class, commande);

        prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, true);
        try {
            mvc.perform(post("/admin/retractations/{ref}/valider", demande.getReference())
                            .with(user(ADMIN).roles("ADMINISTRATEUR")).with(csrf()).locale(Locale.FRENCH))
                    .andExpect(redirectedUrl("/admin/retractations/" + demande.getReference() + "/virement"))
                    .andExpect(flash().attribute("erreur", allOf(
                            containsString("Mollie a refusé de rembourser ce paiement."),
                            containsString("article VI.50)"))));
        } finally {
            prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, false);
        }
        assertThat(jdbc.queryForObject("SELECT statut FROM demande_annulation WHERE reference = ?", String.class,
                demande.getReference())).isEqualTo("EN_ATTENTE");
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("PAYEE");
    }

    @Test
    @DisplayName("refus de Mollie puis virement noté : rétractation validée, note de crédit et paiement qui disent le virement (V1003)")
    void virementApresRefusDeMollie() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);
        String chezLePrestataire = jdbc.queryForObject("""
                SELECT p.reference_mollie FROM paiement p JOIN commande c ON c.id = p.commande_id WHERE c.reference = ?
                """, String.class, commande);
        var admin = user(ADMIN).roles("ADMINISTRATEUR");
        LocalDate jour = LocalDate.ofInstant(horloge.instant(), ZoneId.of("Europe/Brussels"));

        // Avant tout refus, la page du virement renvoie à la liste, sans lien vers elle.
        mvc.perform(get("/admin/retractations/{ref}/virement", demande.getReference()).with(admin).locale(Locale.FRENCH))
                .andExpect(redirectedUrl("/admin/retractations"));
        mvc.perform(get("/admin/retractations").with(admin).locale(Locale.FRENCH))
                .andExpect(content().string(not(containsString("/virement"))));

        prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, true);
        try {
            mvc.perform(post("/admin/retractations/{ref}/valider", demande.getReference()).with(admin).with(csrf()))
                    .andExpect(redirectedUrl("/admin/retractations/" + demande.getReference() + "/virement"));
        } finally {
            prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, false);
        }
        mvc.perform(get("/admin/retractations").with(admin).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("/admin/retractations/" + demande.getReference() + "/virement")));
        mvc.perform(get("/admin/retractations/{ref}/virement", demande.getReference()).with(admin).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("dans les quatorze jours qui suivent sa rétractation")))
                .andExpect(content().string(containsString("href=\"/admin/commandes/" + commande + "\"")));

        mvc.perform(post("/admin/retractations/{ref}/virement", demande.getReference()).with(admin).with(csrf())
                        .param("date", jour.toString()).param("reference", "VIR-RET-0001").param("accord", "true")
                        .param("dateAccord", jour.toString()).locale(Locale.FRENCH))
                .andExpect(redirectedUrl("/admin/retractations"))
                .andExpect(flash().attribute("message", containsString("remboursée par virement")));

        assertThat(jdbc.queryForObject("SELECT statut FROM demande_annulation WHERE reference = ?", String.class,
                demande.getReference())).isEqualTo("VALIDEE");
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("REMBOURSEE");
        assertThat(jdbc.queryForObject("SELECT mode_remboursement FROM paiement WHERE reference_mollie = ?",
                String.class, chezLePrestataire)).isEqualTo("VIREMENT");
        assertThat(jdbc.queryForObject("""
                SELECT a.mode_remboursement FROM avoir a JOIN facture f ON f.id = a.facture_id
                JOIN commande c ON c.id = f.commande_id WHERE c.reference = ?""", String.class, commande))
                .isEqualTo("VIREMENT");
        // Une seconde note de virement est refusée : la demande n'est plus en attente.
        mvc.perform(post("/admin/retractations/{ref}/virement", demande.getReference()).with(admin).with(csrf())
                        .param("date", jour.toString()).param("reference", "VIR-RET-0002").param("accord", "true")
                        .param("dateAccord", jour.toString()).locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT reference_virement FROM paiement WHERE reference_mollie = ?",
                String.class, chezLePrestataire)).isEqualTo("VIR-RET-0001");
    }

    @Test
    @DisplayName("la validation au back-office se confirme : la boîte dit le remboursement et la note de crédit")
    void validationAConfirmer() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        demanderAnnulation(commande);

        String page = mvc.perform(get("/admin/retractations").with(user(ADMIN).roles("ADMINISTRATEUR"))
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(page).contains("formulaire-en-ligne formulaire-suppression")
                .contains("Valider la rétractation de la commande ")
                .contains("une note de crédit est émise")
                .contains("/js/confirmation.js");
    }

    @Test
    @DisplayName("la liste dit l'échéance du remboursement, en évidence une fois passée, et le report pour une pièce")
    void echeanceDuRemboursement() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);
        LocalDate demandeLe = LocalDate.ofInstant(horloge.instant(), ZoneId.of("Europe/Brussels"));
        String echeance = enToutesLettres(DelaiRetractation.dernierJourDuRemboursement(demandeLe));

        String page = mvc.perform(get("/admin/retractations").with(user(ADMIN).roles("ADMINISTRATEUR"))
                        .locale(Locale.FRENCH)).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("<p class=\"texte-info\">Si la rétractation est recevable, remboursement au plus tard le "
                        + echeance + " (CDE, art. VI.50).</p>")
                .contains("Pour une pièce, le remboursement peut attendre la réception du bien");

        // Vingt jours plus tard, la demande toujours en attente : l'échéance est passée. Quinze ne
        // suffisaient pas un dimanche ou un lundi, l'échéance tombée un week-end étant reportée
        // au jour ouvrable suivant.
        jdbc.update("UPDATE demande_annulation SET date_demande = date_demande - interval '20 days' WHERE reference = ?",
                demande.getReference());
        String passee = enToutesLettres(DelaiRetractation.dernierJourDuRemboursement(demandeLe.minusDays(20)));
        page = mvc.perform(get("/admin/retractations").with(user(ADMIN).roles("ADMINISTRATEUR"))
                        .locale(Locale.FRENCH)).andReturn().getResponse().getContentAsString();
        // Commande de pièces : l'échéance passée dit quoi vérifier, pas un retard. La liste porte
        // aussi les demandes des autres cas : seule la carte de celle-ci compte.
        String carte = page.substring(page.indexOf("/admin/commandes/" + commande));
        carte = carte.substring(0, carte.indexOf("</li>"));
        assertThat(carte).contains("<p class=\"texte-erreur\">Quatorze jours sont passés : vérifiez si la pièce")
                .doesNotContain("Pour une pièce, le remboursement peut attendre la réception du bien")
                .doesNotContain(passee + " (CDE, art. VI.50) : échéance dépassée.");
    }

    @Test
    @DisplayName("une rétractation demandée un dimanche est à rembourser le jour ouvrable qui suit le quatorzième jour")
    void echeanceDuRemboursementDemandeUnDimanche() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);
        // Le dernier dimanche passé : son quatorzième jour est un dimanche, encore à venir.
        ZoneId bruxelles = ZoneId.of("Europe/Brussels");
        LocalDate dimanche = LocalDate.ofInstant(horloge.instant(), bruxelles)
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY));
        jdbc.update("UPDATE demande_annulation SET date_demande = ? WHERE reference = ?",
                Timestamp.from(dimanche.atTime(10, 0).atZone(bruxelles).toInstant()), demande.getReference());
        LocalDate echeance = DelaiRetractation.dernierJourDuRemboursement(dimanche);
        assertThat(echeance).isAfter(dimanche.plusDays(14));

        String page = mvc.perform(get("/admin/retractations").with(user(ADMIN).roles("ADMINISTRATEUR"))
                        .locale(Locale.FRENCH)).andReturn().getResponse().getContentAsString();
        String carte = page.substring(page.indexOf("/admin/commandes/" + commande));
        carte = carte.substring(0, carte.indexOf("</li>"));
        assertThat(carte).contains("remboursement au plus tard le " + enToutesLettres(echeance) + " (CDE, art. VI.50).")
                .doesNotContain(enToutesLettres(dimanche.plusDays(14)));
    }

    /** La date comme la carte l'écrit, en toutes lettres comme ses autres dates. */
    private static String enToutesLettres(LocalDate jour) {
        return jour.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH));
    }

    @Test
    @DisplayName("le membre ne demande l'annulation que de ses propres commandes")
    void commandeDAutrui() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);

        // 404, jamais 403 : un 403 confirmerait à Jean que cette commande existe.
        assertThatThrownBy(() -> executerEn(JEAN, MEMBRE, () ->
                retractations.demander("jean@exemple.be", commande, null)))
                .isInstanceOf(RessourceIntrouvableException.class);
    }

    @Test
    @DisplayName("la note de credit se telecharge, et seulement par son titulaire")
    void telechargementAvoir() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);
        validerParAdmin(demande.getReference());
        UUID referenceAvoir = avoirDe(commande).getReference();

        mvc.perform(get("/avoirs/{ref}/pdf", referenceAvoir).with(user(MARIE)))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsByteArray())
                        .startsWith("%PDF".getBytes()));

        // Le PDF est archivé à la première demande, puis relu tel quel (sept ans).
        assertThat(jdbc.queryForObject(
                "SELECT chemin_pdf FROM avoir WHERE reference = ?", String.class, referenceAvoir))
                .matches("\\d{4}/avoirs/AV-\\d{4}-\\d{4}\\.pdf");
    }

    @Test
    @DisplayName("l'avoir d'autrui remonte en 404, jamais en 403")
    void avoirDAutrui() throws Exception {
        UUID commande = commandePayee(piece("10.00", "21.00"), 1);
        DemandeAnnulation demande = demanderAnnulation(commande);
        validerParAdmin(demande.getReference());

        // Jean demande le document de Marie : 404. Un 403 lui apprendrait que cette
        // note de crédit existe, et donc que sa titulaire s'est rétractée.
        mvc.perform(get("/avoirs/{ref}/pdf", avoirDe(commande).getReference())
                        .with(user(JEAN)))
                .andExpect(status().isNotFound());
    }

    // --- helpers d'exécution sous l'identité de l'administrateur -----------------------------

    /**
     * L'administrateur de seed (V10) : il existe réellement en base, ce qui compte,
     * car la demande stocke son décideur en clé étrangère, et un principal purement fictif
     * ne suffirait pas.
     */
    private void validerParAdmin(UUID referenceDemande) {
        executerEn(ADMIN, ADMINISTRATEUR, () ->
                adminRetractations.valider(referenceDemande, "admin@autoservplus.be"));
    }

    private void refuserParAdmin(UUID referenceDemande, String motif) {
        executerEn(ADMIN, ADMINISTRATEUR, () ->
                adminRetractations.refuser(referenceDemande, motif, "admin@autoservplus.be"));
    }

    /**
     * Exécute une action de service sous une identité donnée, dans sa transaction.
     *
     * <p>Le contexte de sécurité est posé <b>explicitement</b> et non hérité de
     * {@code @WithMockUser} : la chaîne de filtres vide le {@code SecurityContextHolder}
     * à la fin de chaque requête MockMvc, si bien qu'un appel de service direct
     * effectué après un {@code mvc.perform} ne trouverait plus d'authentification et
     * échouerait sur le {@code @PreAuthorize} du service. Poser le contexte ici rend
     * chaque appel indépendant de ce qui le précède, et permet d'exercer les deux
     * rôles dans un même test.</p>
     */
    private <T> T executerEn(String email, String role, Supplier<T> action) {
        SecurityContext contexte = SecurityContextHolder.createEmptyContext();
        List<SimpleGrantedAuthority> roles = List.of(new SimpleGrantedAuthority(role));
        contexte.setAuthentication(new UsernamePasswordAuthenticationToken(
                new User(email, "n/a", roles), "n/a", roles));
        SecurityContextHolder.setContext(contexte);
        try {
            return transactions.execute(statut -> action.get());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
