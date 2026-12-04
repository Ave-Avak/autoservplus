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
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import be.autoservplus.vente.service.PanierService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Chaine marchande parcourue COMME UN MEMBRE LA PARCOURT : chaque etape suit la
 * redirection precedente, du panier jusqu a la commande payee.
 *
 * <p><b>Ce que ce test verrouille, et pourquoi il a fallu l ecrire.</b>
 * {@code PaiementIT} couvrait deja la meme chaine, mais il sautait une marche :
 * apres avoir constate que l initiation redirige vers {@code /paiement-fictif/*},
 * il abandonnait cette URL et appelait {@code POST /webhooks/paiement} en direct.
 * Or aucun controleur ne servait cette adresse : le membre qui suivait la
 * redirection recevait un 404, et la chaine marchande etait donc verte en
 * integration et impraticable a l ecran.</p>
 *
 * <p>La lecon vaut au-dela du defaut : <b>un test qui construit lui-meme l etape
 * suivante ne prouve pas que l utilisateur peut l atteindre</b>. Ici aucune URL
 * n est fabriquee : toutes sont lues dans la reponse precedente. C est ce qui rend
 * le 404 impossible a reintroduire en silence.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(username = "marie@exemple.be")
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Parcours marchand complet par l interface (bouchon)")
class ParcoursPaiementSimuleIT extends SocleIntegration {

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PanierService panierService;
    @Autowired private CommandeRepository commandes;
    @Autowired private PaiementRepository paiements;
    @Autowired private be.autoservplus.vente.service.PrestatairePaiementFictif prestataireFictif;
    @Autowired private JdbcTemplate jdbc;

    private Piece filtre;

    @BeforeEach
    void setUp() {
        utilisateurs.save(MembresDeTest.membre(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie"));
        utilisateurs.save(MembresDeTest.membre(
                "luc@exemple.be", "$2a$12$h", "Martin", "Luc"));
        Categorie moteur = categories.save(
                new Categorie("IT-SIM-MOT", "Moteur", TypeCategorie.PIECE));
        filtre = new Piece(moteur, "IT-SIM-001", "Filtre a huile", new BigDecimal("12.50"));
        filtre.setQuantiteStock(7);
        filtre = pieces.save(filtre);
    }

    /** Panier puis commande. Rend la reference lue dans la redirection. */
    private UUID commander() throws Exception {
        panierService.ajouterPiece("marie@exemple.be", filtre.getReference(), 2);
        String redirection = mvc.perform(post("/commande").with(csrf()).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        return UUID.fromString(CommandesDeTest.reference(redirection, jdbc));
    }

    /** Initiation. Rend l URL de paiement TELLE QUE le membre la recoit. */
    private String urlDePaiement(UUID commande) throws Exception {
        return mvc.perform(post("/commande/{ref}/payer", commande).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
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
    @DisplayName("du panier a la commande payee sans jamais fabriquer d URL ni appeler le webhook")
    void parcoursCompletParLInterface() throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);
        assertThat(urlPaiement).startsWith("/paiement-fictif/");

        // L etape que PaiementIT n empruntait pas : suivre la redirection. Elle
        // repondait 404 avant ce lot.
        mvc.perform(get(urlPaiement))
                .andExpect(status().isOk())
                // La page s annonce comme simulee : une page qui se ferait passer pour
                // une vraie page de paiement serait indefendable.
                .andExpect(content().string(containsString("simul")))
                .andExpect(content().string(containsString("CMD-")));

        // Le retour passe par la meme porte qu un prestataire reel : /retour, qui
        // reconcilie, puis la confirmation.
        mvc.perform(post(urlPaiement).with(csrf()).param("issue", "REUSSITE"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commande/" + reference + "/retour"));
        mvc.perform(get("/commande/{ref}/retour", reference))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commande/" + reference + "/confirmation"));

        Commande commande = commandes.findByReference(reference).orElseThrow();
        assertThat(commande.getStatut()).isEqualTo(StatutCommande.PAYEE);
        assertThat(commande.getDatePaiement()).isNotNull();
        assertThat(stock(filtre))
                .isEqualTo(5);
    }

    @Test
    @DisplayName("l echec simule laisse la commande en attente et le stock intact")
    void echecSimule() throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);

        mvc.perform(post(urlPaiement).with(csrf()).param("issue", "ECHEC"))
                .andExpect(status().is3xxRedirection());

        Commande commande = commandes.findByReference(reference).orElseThrow();
        assertThat(commande.getStatut()).isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
        String referencePrestataire = urlPaiement.substring(urlPaiement.lastIndexOf('/') + 1);
        assertThat(paiements.findByReferenceMollie(referencePrestataire).orElseThrow()
                .getStatut()).isEqualTo(StatutPaiement.ECHOUE);
        assertThat(stock(filtre))
                .isEqualTo(7);
    }

    @Test
    @DisplayName("rejouer l issue est sans double effet : le stock ne bouge qu une fois")
    void rejeuSansDoubleEffet() throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);

        mvc.perform(post(urlPaiement).with(csrf()).param("issue", "REUSSITE"))
                .andExpect(status().is3xxRedirection());
        // Le membre rafraichit, ou revient en arriere : le traitement est idempotent
        // parce qu il passe par le meme chemin que le webhook rejoue.
        mvc.perform(post(urlPaiement).with(csrf()).param("issue", "REUSSITE"))
                .andExpect(status().is3xxRedirection());

        assertThat(stock(filtre))
                .isEqualTo(5);
    }

    private long tentativesDe(UUID reference) {
        Commande commande = commandes.findByReference(reference).orElseThrow();
        return paiements.findAll().stream()
                .filter(p -> p.getCommande().getId().equals(commande.getId()))
                .count();
    }

    @Test
    @DisplayName("reprise d'une tentative ouverte : meme page de paiement, aucune seconde tentative")
    void repriseTentativeOuverte() throws Exception {
        UUID reference = commander();
        String premiere = urlDePaiement(reference);

        // Le membre quitte la page sans choisir, puis clique de nouveau « payer ».
        assertThat(urlDePaiement(reference)).isEqualTo(premiere);
        assertThat(tentativesDe(reference)).isEqualTo(1);
    }

    @Test
    @DisplayName("reprise d'une tentative en cours : refus avec message, aucune seconde tentative")
    void repriseTentativeEnCours() throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);
        mvc.perform(post(urlPaiement).with(csrf()).param("issue", "ATTENTE"))
                .andExpect(status().is3xxRedirection());

        mvc.perform(post("/commande/{ref}/payer", reference).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commande/" + reference + "/confirmation"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .flash().attributeExists("erreur"));

        assertThat(tentativesDe(reference)).isEqualTo(1);
        assertThat(commandes.findByReference(reference).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', value = {
            "fr | Un paiement de cette commande est en cours de traitement chez le prestataire | Paiement en cours de traitement",
            "nl | Een betaling van deze bestelling wordt bij de betaaldienst verwerkt | Betaling in verwerking",
            "en | A payment for this order is being processed by the payment provider | Payment being processed"
    })
    @DisplayName("paiement en cours : confirmation, liste et détail le disent, sans bouton ni invitation à reprendre")
    void ecransPaiementEnCours(String langue, String phrase, String mention) throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);
        mvc.perform(post(urlPaiement).with(csrf()).param("issue", "ATTENTE"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/commande/{ref}/retour", reference))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .flash().attributeCount(0));

        mvc.perform(get("/commande/{ref}/confirmation", reference).param("lang", langue))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(phrase)))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        containsString("/commande/" + reference + "/payer"))));
        mvc.perform(get("/commandes").param("lang", langue))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(mention)))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        containsString("/commande/" + reference + "/payer"))));
        mvc.perform(get("/commandes/{ref}", reference).param("lang", langue))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(phrase)))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        containsString("/commande/" + reference + "/payer"))));
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', value = {
            "fr | Votre paiement a échoué. Vous pouvez réessayer. | Paiement échoué | Réessayer le paiement",
            "nl | Uw betaling is mislukt. U kunt het opnieuw proberen. | Betaling mislukt | Betaling opnieuw proberen",
            "en | Your payment failed. You can try again. | Payment failed | Retry payment"
    })
    @DisplayName("paiement échoué : confirmation, liste et détail le disent et proposent de réessayer")
    void ecransPaiementEchoue(String langue, String phrase, String mention, String bouton) throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);
        mvc.perform(post(urlPaiement).with(csrf()).param("issue", "ECHEC"))
                .andExpect(status().is3xxRedirection());

        mvc.perform(get("/commande/{ref}/confirmation", reference).param("lang", langue))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(phrase)))
                .andExpect(content().string(containsString(bouton)))
                .andExpect(content().string(containsString("/commande/" + reference + "/payer")));
        mvc.perform(get("/commandes").param("lang", langue))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(mention)))
                .andExpect(content().string(containsString(bouton)));
        mvc.perform(get("/commandes/{ref}", reference).param("lang", langue))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(phrase)))
                .andExpect(content().string(containsString(bouton)))
                .andExpect(content().string(containsString("/commande/" + reference + "/payer")));
    }

    @Test
    @DisplayName("reprise apres un echec : une nouvelle tentative, une autre page")
    void repriseApresEchec() throws Exception {
        UUID reference = commander();
        String premiere = urlDePaiement(reference);
        mvc.perform(post(premiere).with(csrf()).param("issue", "ECHEC"))
                .andExpect(status().is3xxRedirection());

        String seconde = urlDePaiement(reference);

        assertThat(seconde).startsWith("/paiement-fictif/").isNotEqualTo(premiere);
        assertThat(tentativesDe(reference)).isEqualTo(2);
    }

    @Test
    @DisplayName("reprise d'une tentative payee sans notification : commande payee, aucune tentative")
    void repriseTentativeDejaPayee() throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);
        // Encaisse chez le prestataire, ni notification ni retour du membre.
        prestataireFictif.programmerStatut(
                urlPaiement.substring(urlPaiement.lastIndexOf('/') + 1), StatutPaiement.REUSSI);

        mvc.perform(post("/commande/{ref}/payer", reference).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commande/" + reference + "/confirmation"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .flash().attributeExists("succes"));

        assertThat(commandes.findByReference(reference).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.PAYEE);
        assertThat(tentativesDe(reference)).isEqualTo(1);
        assertThat(stock(filtre))
                .isEqualTo(5);
    }

    @Test
    @DisplayName("le retour reconcilie meme si AUCUNE notification n est arrivee")
    void reconciliationSansNotification() throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);
        String referencePrestataire = urlPaiement.substring(urlPaiement.lastIndexOf('/') + 1);

        // Le paiement aboutit CHEZ le prestataire, et rien ne le notifie : exactement
        // ce qui se produit lorsque le site n est pas joignable depuis l exterieur et
        // qu aucune URL de notification n a donc ete transmise.
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.REUSSI);
        assertThat(commandes.findByReference(reference).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);

        // Sans cette reconciliation, la commande resterait en attente puis serait
        // annulee par le job RM-21 : un encaissement reel sans commande en face.
        mvc.perform(get("/commande/{ref}/retour", reference))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commande/" + reference + "/confirmation"));

        assertThat(commandes.findByReference(reference).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.PAYEE);
    }

    @Test
    @DisplayName("le retour ne conclut rien de lui-meme : sans paiement abouti, la commande attend")
    void retourNEstPasUnePreuve() throws Exception {
        UUID reference = commander();
        urlDePaiement(reference);

        // Le membre revient sans avoir paye : le prestataire renvoie aussi apres un
        // abandon. Visiter l adresse ne doit rien confirmer.
        mvc.perform(get("/commande/{ref}/retour", reference))
                .andExpect(status().is3xxRedirection());

        assertThat(commandes.findByReference(reference).orElseThrow().getStatut())
                .isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
    }

    @Test
    @DisplayName("un retour sur une commande jamais mise en paiement ne rompt pas")
    void retourSansAucunPaiement() throws Exception {
        UUID reference = commander();

        // Aucune tentative n a ete initiee : il n y a rien a relire chez le
        // prestataire, et l ecran doit malgre tout repondre.
        mvc.perform(get("/commande/{ref}/retour", reference))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commande/" + reference + "/confirmation"));
    }

    @Test
    @DisplayName("le retour d autrui repond 404, jamais 403")
    void retourDAutrui() throws Exception {
        UUID reference = commander();

        mvc.perform(get("/commande/{ref}/retour", reference).with(user("luc@exemple.be")))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("une fois payee, la confirmation ne propose plus de payer")
    void plusDeBoutonDePaiementApresPaiement() throws Exception {
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);
        mvc.perform(post(urlPaiement).with(csrf()).param("issue", "REUSSITE"));
        mvc.perform(get("/commande/{ref}/retour", reference));

        // Reproposer le paiement a qui vient de payer invite a payer deux fois.
        mvc.perform(get("/commande/{ref}/confirmation", reference))
                .andExpect(status().isOk())
                .andExpect(content().string(
                        org.hamcrest.Matchers.not(containsString("/payer"))));
    }

    @Test
    @DisplayName("le paiement d autrui repond 404, jamais 403")
    void paiementDAutrui() throws Exception {
        String urlPaiement = urlDePaiement(commander());

        // Luc est authentifie, mais la commande est celle de Marie. Un 403
        // confirmerait que la reference existe. Le projet repond 404 partout ou une
        // ressource est nominative.
        mvc.perform(get(urlPaiement).with(user("luc@exemple.be")))
                .andExpect(status().isNotFound());
        mvc.perform(post(urlPaiement).with(user("luc@exemple.be")).with(csrf())
                        .param("issue", "REUSSITE"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("une reference de prestataire inconnue repond 404")
    void referenceInconnue() throws Exception {
        mvc.perform(get("/paiement-fictif/tr_inexistant"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("notification puis retour : deux lignes distinctes, une seule transition")
    void lesDeuxDeclencheursSeLisentCoteACote(CapturedOutput journal) throws Exception {
        // docs/deploiement.md §B.5 promet de « voir les deux arriver tour a tour, sans
        // double facture ». Avant ce lot la promesse n etait pas tenable : aucune ligne
        // de journal ne distinguait le retour du membre de la notification serveur a
        // serveur, et rien ne disait laquelle des deux avait ecrit quelque chose.
        UUID reference = commander();
        String urlPaiement = urlDePaiement(reference);
        String referencePrestataire = urlPaiement.substring(urlPaiement.lastIndexOf('/') + 1);
        String numero = commandes.findByReference(reference).orElseThrow().getNumero();

        // Le paiement aboutit chez le prestataire sans que rien ne l ait encore
        // constate ici : c est la notification qui arrive la premiere.
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement").param("id", referencePrestataire))
                .andExpect(status().isOk());

        assertThat(journal).contains("Notification du prestataire pour le paiement "
                + referencePrestataire + " : statut relu = REUSSI, commande passee PAYEE, "
                + "facture emise.");

        // Le membre revient ensuite. Meme chemin, meme relecture, mais plus rien a
        // ecrire, et c est ce que la ligne doit rendre visible.
        mvc.perform(get("/commande/{ref}/retour", reference))
                .andExpect(status().is3xxRedirection());

        assertThat(journal).contains("Retour du membre pour la commande " + numero
                + " : statut relu chez le prestataire = REUSSI, deja traite, "
                + "aucune ecriture.");

        // L idempotence n est pas seulement annoncee par les libelles : une seule
        // transition a eu lieu, donc un seul decrement de stock.
        assertThat(stock(filtre))
                .isEqualTo(5);
    }

    @Test
    @DisplayName("retour sans tentative partie : la ligne le dit au lieu de se taire")
    void retourSansTentativeEstTraceAussi(CapturedOutput journal) throws Exception {
        // La commande part au paiement dès sa validation : elle n'est sans tentative que si
        // le prestataire était en panne à ce moment.
        UUID reference;
        prestataireFictif.programmerPanneALaCreation(true);
        try {
            reference = commander();
        } finally {
            prestataireFictif.programmerPanneALaCreation(false);
        }
        String numero = commandes.findByReference(reference).orElseThrow().getNumero();

        mvc.perform(get("/commande/{ref}/retour", reference))
                .andExpect(status().is3xxRedirection());

        // Un silence se confondrait avec une panne de journalisation. L exploitant doit
        // pouvoir distinguer « rien a relire » de « rien ne s est execute ».
        assertThat(journal).contains("Retour du membre pour la commande " + numero
                + " : statut relu chez le prestataire = aucun, aucune tentative n a "
                + "quitte le site.");
    }
}
