package be.autoservplus.vente.web;

import be.autoservplus.support.CommandesDeTest;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Chaîne de paiement de bout en bout contre le BOUCHON : conversion, initiation
 * (URL du prestataire), webhook anonyme sans CSRF traité via la relecture du
 * statut, décrément du stock, idempotence du rejeu. Aucun appel Mollie réel :
 * la passerelle de production n'est active qu'en profil prod.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(username = "marie@exemple.be")
@DisplayName("Paiement de bout en bout (integration, bouchon)")
class PaiementIT extends SocleIntegration {

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PanierService panierService;
    @Autowired private CommandeRepository commandes;
    @Autowired private PaiementRepository paiements;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entites;

    private Piece plaquettes;
    private Piece ampoule;

    @BeforeEach
    void setUp() {
        utilisateurs.save(MembresDeTest.membre(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie"));
        Categorie freinage = categories.save(
                new Categorie("IT-PAY-FRE", "Freinage", TypeCategorie.PIECE));
        plaquettes = new Piece(freinage, "IT-PAY-001", "Plaquettes avant", new BigDecimal("19.99"));
        plaquettes.setQuantiteStock(10);
        plaquettes = pieces.save(plaquettes);
        ampoule = new Piece(freinage, "IT-PAY-002", "Ampoule H7", new BigDecimal("10.01"));
        ampoule.setTauxTva(new BigDecimal("6.00"));
        ampoule.setQuantiteStock(5);
        ampoule = pieces.save(ampoule);
    }

    /** Panier RM-30 du module converti en commande. Retourne la référence de la commande. */
    private UUID commander() throws Exception {
        panierService.ajouterPiece("marie@exemple.be", ampoule.getReference(), 3);
        panierService.ajouterPiece("marie@exemple.be", plaquettes.getReference(), 2);
        String redirection = mvc.perform(post("/commande").with(csrf()).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        return UUID.fromString(CommandesDeTest.reference(redirection, jdbc));
    }

    @Test
    @DisplayName("« Commander » part droit vers la page de paiement, sans étape par la confirmation (K16)")
    void commandeDroitAuPaiement() throws Exception {
        panierService.ajouterPiece("marie@exemple.be", ampoule.getReference(), 1);
        String redirection = mvc.perform(post("/commande").with(csrf()).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        UUID commande = UUID.fromString(CommandesDeTest.reference(redirection, jdbc));

        // Le second envoi d'un double clic mène à la même page, sur la même tentative. La
        // classe partage une transaction : vider le contexte rend au second envoi ce qu'une
        // nouvelle requête lirait, un panier vide.
        entites.flush();
        entites.clear();
        mvc.perform(post("/commande").with(csrf()).param("cgv", "true"))
                .andExpect(redirectedUrl(redirection));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commande c JOIN utilisateur u ON u.id = c.membre_id "
                + "WHERE u.email = 'marie@exemple.be'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM paiement p JOIN commande c ON c.id = p.commande_id "
                + "WHERE c.reference = ?", Integer.class, commande)).isEqualTo(1);
    }

    @Test
    @DisplayName("prestataire en panne au moment de la commande : commande créée, confirmation avec le message et le bouton (K16)")
    void commandePrestataireEnPanne() throws Exception {
        panierService.ajouterPiece("marie@exemple.be", ampoule.getReference(), 1);
        prestataireFictif.programmerPanneALaCreation(true);
        try {
            String redirection = mvc.perform(post("/commande").with(csrf()).param("cgv", "true")
                            .locale(Locale.FRENCH))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrlPattern("/commande/*/confirmation"))
                    .andExpect(flash().attributeExists("erreur"))
                    .andReturn().getResponse().getRedirectedUrl();
            mvc.perform(get(redirection).locale(Locale.FRENCH))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Procéder au paiement")));
        } finally {
            prestataireFictif.programmerPanneALaCreation(false);
        }
    }

    /** Initie le paiement et retourne la référence attribuée par le prestataire fictif. */
    private String initierPaiement(UUID referenceCommande) throws Exception {
        String redirection = mvc.perform(
                        post("/commande/{ref}/payer", referenceCommande).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        return redirection.substring(redirection.lastIndexOf('/') + 1);
    }

    /**
     * Stock lu en base. Le décompte passe par une instruction SQL
     * ({@code PieceRepository.retirerAuPlus}) : la pièce déjà chargée dans la transaction
     * du test garde l'ancien stock.
     */
    private int stock(Piece piece) {
        return jdbc.queryForObject("SELECT quantite_stock FROM piece WHERE id = ?", Integer.class,
                piece.getId());
    }

    @Test
    @DisplayName("paye : webhook anonyme sans CSRF, statut relu, commande PAYEE, stock decremente, rejeu sans double effet")
    void parcoursPayeDeBoutEnBout() throws Exception {
        UUID referenceCommande = commander();
        String referencePrestataire = initierPaiement(referenceCommande);
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.REUSSI);

        // Le prestataire appelle sans session ni jeton : c'est la configuration
        // réelle de sécurité qui laisse passer, et la RELECTURE du statut qui décide.
        mvc.perform(post("/webhooks/paiement").with(anonymous())
                        .param("id", referencePrestataire))
                .andExpect(status().isOk());

        Commande commande = commandes.findByReference(referenceCommande).orElseThrow();
        assertThat(commande.getStatut()).isEqualTo(StatutCommande.PAYEE);
        assertThat(commande.getDatePaiement()).isNotNull();
        assertThat(commande.isRuptureAHonorer()).isFalse();
        Paiement paiement = paiements.findByReferenceMollie(referencePrestataire).orElseThrow();
        assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REUSSI);
        assertThat(stock(plaquettes)).isEqualTo(8);
        assertThat(stock(ampoule)).isEqualTo(2);

        // Rejeu du même webhook : idempotent, aucun double décrément.
        mvc.perform(post("/webhooks/paiement").with(anonymous())
                        .param("id", referencePrestataire))
                .andExpect(status().isOk());
        assertThat(stock(plaquettes)).isEqualTo(8);
        assertThat(stock(ampoule)).isEqualTo(2);
    }

    @Test
    @DisplayName("echoue : paiement ECHOUE, commande toujours EN_ATTENTE_PAIEMENT, stock intact")
    void parcoursEchoue() throws Exception {
        UUID referenceCommande = commander();
        String referencePrestataire = initierPaiement(referenceCommande);
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.ECHOUE);

        mvc.perform(post("/webhooks/paiement").with(anonymous())
                        .param("id", referencePrestataire))
                .andExpect(status().isOk());

        assertThat(commandes.findByReference(referenceCommande).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
        assertThat(paiements.findByReferenceMollie(referencePrestataire).orElseThrow().getStatut())
                .isEqualTo(StatutPaiement.ECHOUE);
        assertThat(stock(plaquettes)).isEqualTo(10);
    }

    @Test
    @DisplayName("identifiant forge inconnu : 404, rien ne bouge")
    void webhookForge() throws Exception {
        commander();

        mvc.perform(post("/webhooks/paiement").with(anonymous())
                        .param("id", "tr_forge_inconnu"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("essai manqué, tentative restée ouverte sans page rendue : le membre retrouve la page "
            + "gardée à la création, aucune seconde tentative")
    void repriseParLaPageGardee() throws Exception {
        UUID referenceCommande = commander();
        String referencePrestataire = initierPaiement(referenceCommande);
        // Ce que fait le prestataire réel après un essai de carte refusé : le paiement
        // reste ouvert, la relecture n'en rend plus la page.
        prestataireFictif.programmerPageRendue(referencePrestataire, false);

        mvc.perform(post("/commande/{ref}/payer", referenceCommande).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/paiement-fictif/" + referencePrestataire));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM paiement p JOIN commande c ON c.id = p.commande_id "
                + "WHERE c.reference = ?", Integer.class, referenceCommande)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT url_paiement FROM paiement WHERE reference_mollie = ?",
                String.class, referencePrestataire)).isEqualTo("/paiement-fictif/" + referencePrestataire);
    }

    @Test
    @DisplayName("tentative ouverte sans page rendue ni page gardée : refus dit au membre, page sans bouton "
            + "de paiement, aucune seconde tentative")
    void tentativeOuverteSansAucunePage() throws Exception {
        UUID referenceCommande = commander();
        String referencePrestataire = initierPaiement(referenceCommande);
        prestataireFictif.programmerPageRendue(referencePrestataire, false);
        // Tentative créée avant que la page soit gardée. Le contexte de persistance est
        // vidé : il porte encore la tentative avec sa page.
        entites.flush();
        jdbc.update("UPDATE paiement SET url_paiement = NULL WHERE reference_mollie = ?", referencePrestataire);
        entites.clear();

        // En français quelle que soit la langue de la machine : le texte du refus est lu.
        MvcResult refus = mvc.perform(post("/commande/{ref}/payer", referenceCommande).with(csrf())
                        .locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commande/" + referenceCommande + "/confirmation"))
                .andExpect(flash().attribute("paiementRefuse", true))
                .andReturn();

        // La page qui suit dit le refus et ne propose plus de payer.
        String page = mvc.perform(get("/commande/{ref}/confirmation", referenceCommande)
                        .locale(Locale.FRENCH)
                        .flashAttrs(refus.getFlashMap()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(page)
                .contains("reste ouverte chez le prestataire")
                .doesNotContain("seconde fois")
                .doesNotContain("/commande/" + referenceCommande + "/payer");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM paiement p JOIN commande c ON c.id = p.commande_id "
                + "WHERE c.reference = ?", Integer.class, referenceCommande)).isEqualTo(1);

        // Sans le refus, la même page propose toujours de payer : la tentative locale
        // est restée ouverte.
        assertThat(mvc.perform(get("/commande/{ref}/confirmation", referenceCommande))
                .andReturn().getResponse().getContentAsString())
                .contains("/commande/" + referenceCommande + "/payer");
    }
}
