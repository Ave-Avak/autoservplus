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
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Détail d'une commande passée de bout en bout (F32), sur un PostgreSQL réel.
 *
 * <p>La commande est fabriquée par la <b>vraie chaîne</b> (panier, conversion,
 * paiement, webhook) et non montée à la main : c'est ainsi que les lignes portent
 * de vrais prix figés, que le paiement existe réellement et que la facture est
 * émise par son événement. Un montage direct en base testerait le gabarit, pas
 * l'écran.</p>
 *
 * <p>Sans {@code @Transactional} de classe : l'émission de facture pend à un
 * {@code AFTER_COMMIT}, elle n'arriverait jamais dans une transaction de test
 * rollbackée. D'où des références uniques par test, les données restant dans le
 * conteneur.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@WithMockUser(username = "marie@exemple.be")
@DisplayName("Detail d une commande passee (integration)")
class CommandeDetailIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final String MARIE = "marie@exemple.be";
    private static final String JEAN = "jean@exemple.be";

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PanierService panierService;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private TransactionTemplate transactions;

    private Categorie categorie;

    @BeforeEach
    void setUp() {
        transactions.executeWithoutResult(statut -> {
            membre(MARIE, "Dupont", "Marie");
            membre(JEAN, "Martin", "Jean");
            categorie = categories.findByCode("IT-DET-CAT")
                    .orElseGet(() -> categories.save(
                            new Categorie("IT-DET-CAT", "Pieces", TypeCategorie.PIECE)));
        });
    }

    private void membre(String email, String nom, String prenom) {
        utilisateurs.findByEmail(email)
                .orElseGet(() -> utilisateurs.save(MembresDeTest.membre(
                        email, "$2a$12$h", nom, prenom)));
    }

    private Piece piece(String libelle, String prixHtva) {
        return transactions.execute(statut -> {
            Piece piece = new Piece(categorie, "IT-DET-" + COMPTEUR.getAndIncrement(),
                    libelle, new BigDecimal(prixHtva));
            piece.setTauxTva(new BigDecimal("21.00"));
            piece.setQuantiteStock(50);
            return pieces.save(piece);
        });
    }

    /** Panier converti en commande, pour le membre indiqué. Rend sa référence. */
    private UUID commander(String email, Piece piece, int quantite) throws Exception {
        // Une seule commande attend son paiement par client : la précédente du test est soldée.
        CommandesDeTest.solderLesCommandesEnAttente(jdbc, email);
        panierService.ajouterPiece(email, piece.getReference(), quantite);
        String redirection = mvc.perform(post("/commande").with(user(email).roles("MEMBRE"))
                        .with(csrf()).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        return UUID.fromString(CommandesDeTest.reference(redirection, jdbc));
    }

    /** Paie jusqu'au webhook confirmé : c'est le commit qui émet la facture. */
    private void payer(String email, UUID referenceCommande) throws Exception {
        String redirection = mvc.perform(post("/commande/{ref}/payer", referenceCommande)
                        .with(user(email).roles("MEMBRE")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        String referencePrestataire = redirection.substring(redirection.lastIndexOf('/') + 1);
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement")
                        .with(csrf())
                        .param("id", referencePrestataire))
                .andExpect(status().isOk());
    }

    @Autowired private JdbcTemplate jdbc;

    private String detail(String email, UUID reference) throws Exception {
        return mvc.perform(get("/commandes/{ref}", reference)
                        .with(user(email).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Nested
    @DisplayName("appartenance")
    class Appartenance {

        /**
         * La garde du bloc. Un 403 confirmerait à Jean que cette commande existe.
         * Seul un 404 ne dit rien : même code qu'une référence inventée.
         */
        @Test
        @DisplayName("la commande d'un autre membre remonte en 404, jamais en 403")
        void commandeDAutrui() throws Exception {
            UUID deMarie = commander(MARIE, piece("Plaquettes", "19.99"), 2);

            mvc.perform(get("/commandes/{ref}", deMarie)
                            .with(user(JEAN).roles("MEMBRE")).locale(Locale.FRENCH))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("une reference inconnue remonte en 404")
        void referenceInconnue() throws Exception {
            mvc.perform(get("/commandes/{ref}", UUID.randomUUID())
                            .with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("le membre voit sa propre commande")
        void saPropreCommande() throws Exception {
            UUID reference = commander(MARIE, piece("Plaquettes", "19.99"), 1);

            mvc.perform(get("/commandes/{ref}", reference)
                            .with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                    .andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("contenu de la page")
    class Contenu {

        @Test
        @DisplayName("affiche les lignes avec quantites, prix unitaires et totaux de ligne")
        void lignesEtQuantites() throws Exception {
            Piece plaquettes = piece("Plaquettes de frein avant", "20.00");
            UUID reference = commander(MARIE, plaquettes, 3);

            String page = detail(MARIE, reference);

            assertContient(page, "Plaquettes de frein avant");
            assertContient(page, "Articles commandés");
            // Le membre lit des prix taxe comprise : 20,00 à 21 %, soit 24,20 l'unité.
            assertContient(page, "Prix unitaire TVA comprise");
            assertContient(page, euros("24,20"));   // prix unitaire TVAC
            assertContient(page, euros("72,60"));   // total de la ligne : 3 x 24,20
            assertNeContientPas(page, "Prix unitaire HTVA");
        }

        @Test
        @DisplayName("affiche le hors TVA, la TVA de chaque taux et le total taxe comprise")
        void troisTotaux() throws Exception {
            UUID reference = commander(MARIE, piece("Ampoule", "10.00"), 2);

            String page = detail(MARIE, reference);

            assertContient(page, "Total HTVA");
            assertContient(page, "TVA 21 %");
            assertContient(page, "Total TVA comprise");
            assertContient(page, euros("20,00"));   // HTVA : 2 x 10,00
            assertContient(page, euros("4,20"));    // TVA à 21 %
            assertContient(page, euros("24,20"));   // TVAC
        }

        /**
         * RM-30 : le détail doit continuer de concorder avec la facture archivée, qui
         * est immuable. Un tarif révisé après l'achat ne réécrit pas ce qui a été payé.
         */
        @Test
        @DisplayName("les prix restent ceux figes a la commande, meme si le catalogue change")
        void prixFiges() throws Exception {
            Piece filtre = piece("Filtre a huile", "15.00");
            UUID reference = commander(MARIE, filtre, 1);

            transactions.executeWithoutResult(statut -> {
                Piece rechargee = pieces.findById(filtre.getId()).orElseThrow();
                rechargee.modifierPrix(new BigDecimal("99.00"));
                pieces.saveAndFlush(rechargee);
            });

            String page = detail(MARIE, reference);

            assertContient(page, euros("15,00"));
            assertNeContientPas(page, euros("99,00"));
        }

        @Test
        @DisplayName("moyen constaté chez le prestataire : traduit dans la langue de l'écran, jamais en code")
        void moyenTraduit() throws Exception {
            UUID reference = commander(MARIE, piece("Raclette", "8.00"), 1);
            payer(MARIE, reference);
            // Le bouchon ne renseigne pas le moyen : il est posé comme le prestataire réel
            // le rapporte, par son identifiant.
            jdbc.update("UPDATE paiement SET methode = 'creditcard' WHERE commande_id = "
                    + "(SELECT id FROM commande WHERE reference = ?)", reference);

            assertContient(detail(MARIE, reference), "Carte de crédit");
            assertNeContientPas(detail(MARIE, reference), "creditcard");
            String neerlandais = mvc.perform(get("/commandes/{ref}", reference)
                            .with(user(MARIE).roles("MEMBRE")).locale(Locale.forLanguageTag("nl")))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertContient(neerlandais, "Kredietkaart");
        }

        @Test
        @DisplayName("affiche le statut courant et, une fois payee, le paiement")
        void statutEtPaiement() throws Exception {
            UUID reference = commander(MARIE, piece("Balai", "12.00"), 1);

            assertContient(detail(MARIE, reference), "En attente de paiement");
            // Tant qu'aucun paiement n'a abouti, aucune section paiement : une case
            // vide donnerait à croire à une information perdue.
            assertNeContientPas(detail(MARIE, reference), "Mode de paiement");

            payer(MARIE, reference);

            String apresPaiement = detail(MARIE, reference);
            assertContient(apresPaiement, "Payée");
            assertContient(apresPaiement, "Mode de paiement");
            // Le bouchon ne renseigne pas le moyen employé : l'écran dit le paiement en
            // ligne sans inventer de moyen.
            assertContient(apresPaiement, "Paiement en ligne");
        }
    }

    @Nested
    @DisplayName("liens conditionnels")
    class LiensConditionnels {

        @Test
        @DisplayName("commande payee : lien de facture et demande d'annulation")
        void commandePayee() throws Exception {
            UUID reference = commander(MARIE, piece("Disque", "45.00"), 1);
            payer(MARIE, reference);

            String page = detail(MARIE, reference);

            assertContient(page, "/factures/");
            assertContient(page, "Voir la facture");
            // Lien permanent vers le modèle de formulaire de rétractation (CGV, art. 7).
            assertContient(page, "/retractation/formulaire");
            // Même calcul d'éligibilité que la liste : commande payée, délai en cours.
            assertContient(page, "/commandes/" + reference + "/annulation");
        }

        @Test
        @DisplayName("commande non payee : ni facture ni annulation, mais la reprise du paiement")
        void commandeNonPayee() throws Exception {
            UUID reference = commander(MARIE, piece("Essuie-glace", "9.00"), 1);

            String page = detail(MARIE, reference);

            assertNeContientPas(page, "/factures/");
            assertNeContientPas(page, "/annulation");
            assertContient(page, "/commande/" + reference + "/payer");
            // La ligne d'état vide ne tient plus : une démarche est disponible. La
            // laisser sous un bouton la contredirait mot pour mot.
            assertNeContientPas(page, "Aucun document ni démarche");
        }

        @Test
        @DisplayName("commande annulée faute de paiement : la page dit quand et pourquoi, sans rétractation ni garantie (K23)")
        void annuleeFauteDePaiement() throws Exception {
            UUID reference = commander(MARIE, piece("Balai d'essuie-glace", "12.00"), 1);
            // Ce que l'expiration (RM-21) écrit trente minutes après la commande.
            jdbc.update("UPDATE commande SET statut = 'ANNULEE', motif_annulation = 'TIMEOUT_PAIEMENT', "
                    + "date_annulation = now() WHERE reference = ?", reference);

            // Le pied du site porte les mêmes liens pour tout visiteur : seul le contenu compte.
            String tout = detail(MARIE, reference);
            String page = tout.substring(tout.indexOf("<main"), tout.indexOf("</main>"));

            assertContient(page, "Cette commande a été annulée le");
            assertContient(page, "n&#39;est pas arrivé dans les 30 minutes qui suivaient la commande");
            assertNeContientPas(page, "/retractation/formulaire");
            assertNeContientPas(page, "/garantie-legale");
            assertNeContientPas(page, "/payer");
        }

        @Test
        @DisplayName("commande payee : plus de reprise du paiement")
        void plusDeRepriseUneFoisPayee() throws Exception {
            UUID reference = commander(MARIE, piece("Amortisseur", "80.00"), 1);
            payer(MARIE, reference);

            assertNeContientPas(detail(MARIE, reference), "/payer");
        }

        /**
         * Le POST avec jeton, qui part vers la passerelle bouchonnée, est déjà
         * exercé par {@link CommandeDetailIT#payer} et par
         * {@code ParcoursPaiementSimuleIT.urlDePaiement} : inutile de le redire. Le
         * refus sans jeton, lui, n'était vérifié que sur {@code POST /commande} :
         * ce bouton place la reprise sur deux écrans de plus, d'où la garde ici.
         */
        @Test
        @DisplayName("la reprise sans jeton CSRF est rejetee")
        void repriseSansCsrfRejetee() throws Exception {
            UUID reference = commander(MARIE, piece("Filtre a air", "14.00"), 1);

            mvc.perform(post("/commande/{ref}/payer", reference)
                            .with(user(MARIE).roles("MEMBRE")))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("presentation")
    class Presentation {

        @Test
        @DisplayName("l'ecran est traduit : rien n'est en dur dans le gabarit")
        void ecranTraduit() throws Exception {
            UUID reference = commander(MARIE, piece("Courroie", "30.00"), 1);

            String page = mvc.perform(get("/commandes/{ref}", reference)
                            .with(user(MARIE).roles("MEMBRE"))
                            .locale(Locale.forLanguageTag("nl")))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();

            assertContient(page, "Bestelde artikelen");
            assertContient(page, "Totaal incl. btw");
            assertNeContientPas(page, "Articles commandés");
        }

        @Test
        @DisplayName("libellés dans la langue du contrat, dite à l'écran et posée en attribut lang")
        void langueDuContrat() throws Exception {
            UUID reference = commander(MARIE, piece("Courroie de distribution", "30.00"), 1);

            String page = mvc.perform(get("/commandes/{ref}", reference)
                            .with(user(MARIE).roles("MEMBRE"))
                            .locale(Locale.forLanguageTag("nl")))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();

            assertContient(page, "Omschrijvingen zoals in het contract, in het Frans.");
            assertContient(page, "<span lang=\"fr\">Courroie de distribution</span>");
        }

        @Test
        @DisplayName("la liste mene au detail : le numero est un lien")
        void listeMeneAuDetail() throws Exception {
            UUID reference = commander(MARIE, piece("Bougie", "8.00"), 1);

            mvc.perform(get("/commandes").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("/commandes/" + reference + "\"")));
        }
    }

    /**
     * Montant tel que le rend {@code FormatageRdv.euros} : le symbole est séparé par
     * une espace <b>insécable</b>, invisible à la relecture. L'écrire en clair ici
     * évite un test qui échoue sur un caractère qu'on ne voit pas.
     */
    private static String euros(String montant) {
        return montant + " €";
    }

    private static void assertContient(String page, String attendu) {
        Assertions.assertThat(page).contains(attendu);
    }

    private static void assertNeContientPas(String page, String interdit) {
        Assertions.assertThat(page).doesNotContain(interdit);
    }
}
