package be.autoservplus.vente.web;

import be.autoservplus.support.CommandesDeTest;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.identite.domain.Consentement;
import be.autoservplus.identite.domain.TypeDocumentConsentement;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.ConsentementRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.Panier;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.service.VersionsDocumentsService;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PanierRepository;
import be.autoservplus.vente.service.PanierService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Conversion du panier en commande de bout en bout (F14) : récapitulatif RM-30,
 * mention légale du bouton (CDE, art. VI.46, § 2), CGV revalidées serveur, PRG vers la
 * confirmation, preuve d'acceptation en base, refus total sur stock insuffisant.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(username = "marie@exemple.be")
@DisplayName("Templates commande (integration)")
class CommandeTemplatesIT extends SocleIntegration {

    @Autowired private MockMvc mvc;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PanierService panierService;
    @Autowired private PanierRepository paniers;
    @Autowired private CommandeRepository commandes;
    @Autowired private ConsentementRepository consentements;
    @Autowired private VersionsDocumentsService versionsDocuments;
    @Autowired private EntityManager entityManager;

    private Piece plaquettes;
    private Piece ampoule;

    @BeforeEach
    void setUp() {
        utilisateurs.save(MembresDeTest.membre(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie"));
        Categorie freinage = categories.save(
                new Categorie("IT-CMD-FRE", "Freinage", TypeCategorie.PIECE));
        plaquettes = new Piece(freinage, "IT-CMD-001", "Plaquettes avant", new BigDecimal("19.99"));
        plaquettes.setQuantiteStock(10);
        plaquettes = pieces.save(plaquettes);
        ampoule = new Piece(freinage, "IT-CMD-002", "Ampoule H7", new BigDecimal("10.01"));
        ampoule.setTauxTva(new BigDecimal("6.00"));
        ampoule.setQuantiteStock(5);
        ampoule = pieces.save(ampoule);
    }

    /**
     * Même cas à taux mixtes que les tests unitaires : 3 ampoules à 10,61 (6 %) et 2 jeux de
     * plaquettes à 24,19 (21 %), soit 70,01 hors TVA, 1,80 et 8,40 de TVA, 80,21 à payer.
     */
    private void remplirLePanier() {
        panierService.ajouterPiece("marie@exemple.be", ampoule.getReference(), 3);
        panierService.ajouterPiece("marie@exemple.be", plaquettes.getReference(), 2);
    }

    @Test
    @DisplayName("prix changé au catalogue : le récapitulatif le dit, et un changement avant l'envoi ramène au récapitulatif sans commande")
    void prixRevuAuRecapitulatif() throws Exception {
        remplirLePanier();
        plaquettes.modifierPrix(new BigDecimal("25.00"));
        entityManager.flush();
        entityManager.clear();

        mvc.perform(get("/commande").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Le prix de Plaquettes avant est passé de 24,19")))
                .andExpect(content().string(containsString("à 30,25")));

        // Le prix baisse entre l'affichage et l'envoi : pas de commande, retour au récapitulatif.
        jdbc.update("UPDATE piece SET prix_htva = 15.00 WHERE id = ?", plaquettes.getId());
        entityManager.clear();
        mvc.perform(post("/commande").with(csrf()).locale(Locale.FRENCH).param("cgv", "true"))
                .andExpect(redirectedUrl("/commande"));
        assertThat(commandes.findAll()).isEmpty();
        mvc.perform(get("/commande").locale(Locale.FRENCH))
                .andExpect(content().string(containsString("Le prix de Plaquettes avant est passé de 30,25")))
                .andExpect(content().string(containsString("à 18,15")));

        // Validée au prix vu : la commande porte le nouveau prix.
        mvc.perform(post("/commande").with(csrf()).locale(Locale.FRENCH).param("cgv", "true"))
                .andExpect(status().is3xxRedirection());
        entityManager.flush();
        entityManager.clear();
        assertThat(jdbc.queryForObject("SELECT prix_unitaire_htva FROM ligne_panier WHERE piece_id = ? "
                + "AND commande_id IS NOT NULL", BigDecimal.class, plaquettes.getId())).isEqualByComparingTo("15.00");
    }

    @Test
    @DisplayName("GET /commande rend le récapitulatif en prix taxe comprise, la TVA par taux et le bouton à mention légale")
    void recapitulatifRendu() throws Exception {
        remplirLePanier();

        mvc.perform(get("/commande").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Récapitulatif de commande")))
                // RM-30 : chaque ligne porte son prix unitaire et son total taxe comprise.
                .andExpect(content().string(containsString("Prix unitaire TVA comprise")))
                .andExpect(content().string(containsString("10,61")))
                .andExpect(content().string(containsString("31,83")))
                .andExpect(content().string(containsString("24,19")))
                .andExpect(content().string(containsString("48,38")))
                // Ni total hors TVA ni TVA par ligne : 30,03 était la base des ampoules.
                .andExpect(content().string(not(containsString("30,03"))))
                .andExpect(content().string(not(containsString("Taux TVA"))))
                // Totaux : hors TVA, une ligne de TVA par taux, total taxe comprise.
                .andExpect(content().string(containsString("Total HTVA")))
                .andExpect(content().string(containsString("70,01")))
                .andExpect(content().string(containsString("TVA 6 %")))
                .andExpect(content().string(containsString("1,80")))
                .andExpect(content().string(containsString("TVA 21 %")))
                .andExpect(content().string(containsString("8,40")))
                .andExpect(content().string(containsString("Total TVA comprise")))
                .andExpect(content().string(containsString("80,21")))
                // CDE, art. VI.46, § 2 : la formule exacte, pas « Valider » ni « Payer ».
                .andExpect(content().string(containsString("Commande avec obligation de paiement")))
                .andExpect(content().string(containsString("conditions générales de vente")));
    }

    @Test
    @DisplayName("moyens de paiement et délai annoncés au panier et au récapitulatif, avant la commande")
    void moyensDePaiementAnnonces() throws Exception {
        remplirLePanier();
        String phrase = "Paiement en ligne par Bancontact ou carte de crédit, dans les 30 minutes";

        mvc.perform(get("/panier").locale(Locale.FRENCH))
                .andExpect(content().string(containsString(phrase)));
        mvc.perform(get("/commande").locale(Locale.FRENCH))
                .andExpect(content().string(containsString(phrase)));
        mvc.perform(get("/commande").param("lang", "nl"))
                .andExpect(content().string(containsString("Bancontact of kredietkaart, binnen 30 minuten")));
    }

    @Test
    @DisplayName("la case des CGV est sur la même ligne que son libellé")
    void caseEnLigne() throws Exception {
        remplirLePanier();

        String page = mvc.perform(get("/commande").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(page).containsPattern(
                "<div class=\"champ-site form-check\">\\s*<input class=\"form-check-input\" type=\"checkbox\" id=\"cgv\"");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"fr, (version {0}).", "nl, (versie {0}).", "en, (version {0})."})
    @DisplayName("le libellé de la case affiche la version en vigueur, celle qu'écrit la preuve")
    void versionAffichee(String langue, String motif) throws Exception {
        remplirLePanier();
        String version = versionsDocuments.versionCourante(TypeDocumentVersionne.CGV);
        String attendu = motif.replace("{0}", version);

        mvc.perform(get("/commande").param("lang", langue))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(attendu)));
        // Réaffiché après un refus, le récapitulatif garde la version.
        mvc.perform(post("/commande").with(csrf()).param("lang", langue))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(attendu)));
    }

    @Test
    @DisplayName("POST sans case CGV : refus serveur, aucune commande ni preuve en base")
    void refusSansCgv() throws Exception {
        remplirLePanier();

        mvc.perform(post("/commande").with(csrf()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Vous devez accepter")));

        assertThat(commandes.count()).isZero();
        assertThat(consentements.count()).isZero();
    }

    @Test
    @DisplayName("conversion nominale : PRG, commande EN_ATTENTE_PAIEMENT, preuve CGV, panier vide")
    void conversionNominale() throws Exception {
        remplirLePanier();

        // La commande part droit au paiement. La page de confirmation reste celle du repli
        // et du retour du prestataire : elle se lit par la référence de la commande.
        String redirection = mvc.perform(post("/commande").with(csrf())
                        .locale(Locale.FRENCH).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        String urlConfirmation = "/commande/" + CommandesDeTest.reference(redirection, jdbc) + "/confirmation";

        // Artefact de test : toute la classe partage une transaction et un contexte de
        // persistance, la collection du panier resterait à jour d'avant-conversion.
        // En production, chaque requête a son propre contexte. flush + clear simulent
        // ce rechargement.
        entityManager.flush();
        entityManager.clear();

        mvc.perform(get(urlConfirmation).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("CMD-")))
                .andExpect(content().string(containsString("80,21")))
                // Le module paiement a remplacé le placeholder par le vrai départ.
                .andExpect(content().string(containsString("Procéder au paiement")));

        List<Commande> enBase = commandes.findAll();
        assertThat(enBase).hasSize(1);
        assertThat(enBase.get(0).getStatut()).isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
        assertThat(enBase.get(0).getMontantTvac()).isEqualByComparingTo("80.21");

        List<Consentement> preuves = consentements
                .findByUtilisateurEmailAndTypeDocument(
                        "marie@exemple.be", TypeDocumentConsentement.CGV);
        assertThat(preuves).hasSize(1);
        // Comparée à la version RÉELLEMENT en vigueur et non à un identifiant écrit ici :
        // ce que ce test doit établir, c'est que la conversion fige la version du jour,
        // pas laquelle elle est. Le littéral « CGV-2026-01 » qui figurait là a fait
        // échouer ce test à la publication de CGV-2026-02 (V35), alors que le
        // comportement vérifié n'avait pas bougé : un test couplé au calendrier
        // editorial des conditions générales, ce qui n'est pas son sujet.
        assertThat(preuves.get(0).getVersionAcceptee())
                .isEqualTo(versionsDocuments.versionCourante(TypeDocumentVersionne.CGV));
        assertThat(preuves.get(0).isAccorde()).isTrue();
        assertThat(preuves.get(0).getAdresseIp()).isEqualTo("127.0.0.1");

        // Les lignes ont été DEPLACEES : preuve COTE BASE, après vidage de la session
        // (le clear ci-dessus). Le panier RECHARGÉ depuis PostgreSQL n'a plus aucune
        // ligne, ce n'est pas un état d'instance en mémoire. La gestion du piège
        // orphanRemoval est donc vérifiée là où elle compte : sur les FK.
        Panier recharge = paniers.findByMembreEmail("marie@exemple.be").orElseThrow();
        assertThat(recharge.getLignes())
                .as("Le panier-contenant survit mais ne contient plus de ligne active")
                .isEmpty();

        mvc.perform(get("/panier").locale(Locale.FRENCH))
                .andExpect(content().string(containsString("Votre panier est vide.")))
                .andExpect(content().string(containsString("Panier (0)")));
    }

    @Test
    @DisplayName("stock devenu insuffisant : refus TOTAL, panier intact, zero commande, zero preuve")
    void stockInsuffisantRefusTotal() throws Exception {
        remplirLePanier();
        // Un autre membre a raflé le stock entre l'ajout au panier et la conversion.
        plaquettes.setQuantiteStock(1);
        pieces.saveAndFlush(plaquettes);

        mvc.perform(post("/commande").with(csrf()).locale(Locale.FRENCH).param("cgv", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Stock insuffisant")))
                .andExpect(content().string(containsString("Plaquettes avant")));

        assertThat(commandes.count()).isZero();
        assertThat(consentements.count()).isZero();
        mvc.perform(get("/panier").locale(Locale.FRENCH))
                .andExpect(content().string(containsString("Plaquettes avant")))
                .andExpect(content().string(containsString("Panier (5)")));
    }

    @Test
    @DisplayName("POST sans jeton CSRF est rejete")
    void csrfRequis() throws Exception {
        mvc.perform(post("/commande").param("cgv", "true"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithAnonymousUser
    @DisplayName("non authentifie : redirection vers la connexion")
    void accesRefuseNonAuthentifie() throws Exception {
        mvc.perform(get("/commande"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/connexion"));
    }
}
