package be.autoservplus.common.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.mfa.ChiffrementSecretMfa;
import be.autoservplus.identite.mfa.Totp;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.service.CommandeService;
import be.autoservplus.vente.service.PaiementService;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Pages d'erreur 403, 404 et 500 : traduites, sans détail technique, avec un retour vers
 * la page d'arrivée du rôle, à la place de la page Whitelabel de Spring Boot.
 *
 * <p>Le test démarre un vrai serveur. Une erreur que le contrôleur ne rattrape pas
 * repasse par le conteneur ({@code sendError}, puis dispatch {@code ERROR} vers
 * {@code /error}). MockMvc ne fait jamais ce second passage. Seul le cas 500, qu'aucune
 * requête ne sait provoquer proprement, est rendu en appelant {@code /error} avec le
 * statut que le conteneur y aurait posé.</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("Pages d'erreur (serveur réel)")
class PagesErreurIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final Pattern JETON_CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");
    private static final String MOT_DE_PASSE = "phrase de passe du test des erreurs";
    private static final byte[] SECRET = "secret de vingt octs".getBytes();
    private static final String WHITELABEL = "Whitelabel";

    @LocalServerPort private int port;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private PasswordEncoder encodeur;
    @Autowired private ChiffrementSecretMfa chiffrement;
    @Autowired private Clock horloge;
    @Autowired private WebApplicationContext contexte;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PanierService panierService;
    @Autowired private CommandeService commandeService;
    @Autowired private PaiementService paiements;
    @Autowired private PrestatairePaiementFictif prestataire;
    @Autowired private TransactionTemplate transactions;

    /** Un navigateur : cookies conservés, redirections non suivies. */
    private final class Navigateur {
        private final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        HttpResponse<String> lire(String chemin, String langue) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + chemin))
                            .header("Accept", "text/html").header("Accept-Language", langue).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> lire(String chemin) throws Exception {
            return lire(chemin, "fr");
        }

        HttpResponse<String> envoyer(String chemin, String... paires) throws Exception {
            Matcher jeton = JETON_CSRF.matcher(lire(chemin).body());
            assertThat(jeton.find()).as("jeton CSRF dans " + chemin).isTrue();
            StringBuilder corps = new StringBuilder("_csrf=").append(encoder(jeton.group(1)));
            for (int i = 0; i < paires.length; i += 2) {
                corps.append('&').append(paires[i]).append('=').append(encoder(paires[i + 1]));
            }
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + chemin))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString(corps.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    private static String encoder(String valeur) {
        return URLEncoder.encode(valeur, StandardCharsets.UTF_8);
    }

    private Utilisateur creer(TypeUtilisateur type) {
        Utilisateur u = new Utilisateur("erreurs-" + COMPTEUR.getAndIncrement() + "@exemple.be",
                encodeur.encode(MOT_DE_PASSE), "Nom", "Prenom", type);
        u.confirmerAdresseEmail();
        u.setStatut(StatutUtilisateur.ACTIF);
        u = utilisateurs.saveAndFlush(u);
        if (type != TypeUtilisateur.MEMBRE) {
            ChiffrementSecretMfa.SecretChiffre chiffre = chiffrement.chiffrer(SECRET, u.getId());
            u.commencerEnrolement(chiffre.donnees(), chiffre.version());
            u.confirmerEnrolement(horloge.instant(), Totp.pasDe(horloge.instant()) - 10);
            u = utilisateurs.saveAndFlush(u);
        }
        return u;
    }

    private Navigateur connecte(TypeUtilisateur type) throws Exception {
        Utilisateur compte = creer(type);
        Navigateur navigateur = new Navigateur();
        navigateur.envoyer("/connexion", "email", compte.getEmail(), "password", MOT_DE_PASSE);
        if (type != TypeUtilisateur.MEMBRE) {
            navigateur.envoyer("/connexion/etape/second-facteur",
                    "code", Totp.code(SECRET, Totp.pasDe(horloge.instant())));
        }
        return navigateur;
    }

    @Nested
    @DisplayName("404")
    class Introuvable {

        /** Avant l'ouverture du dispatch ERROR, ce visiteur était renvoyé à la connexion. */
        @Test
        @DisplayName("visiteur anonyme, adresse inconnue d'une zone publique : page traduite, retour à l'accueil")
        void anonyme() throws Exception {
            Navigateur visiteur = new Navigateur();

            HttpResponse<String> fr = visiteur.lire("/pieces/inconnue/sous-page");
            assertThat(fr.statusCode()).isEqualTo(404);
            assertThat(fr.body()).contains("<h1 class=\"page-formulaire__titre\">Page introuvable</h1>", "<a class=\"btn btn-action btn-lg\" href=\"/\">Retour à l&#39;accueil</a>")
                    .doesNotContain(WHITELABEL)
                    // Première page d'une session neuve : aucun lien ne porte son identifiant.
                    .doesNotContain("jsessionid");

            HttpResponse<String> nl = visiteur.lire("/pieces/inconnue/sous-page", "nl");
            assertThat(nl.body()).contains("<h1 class=\"page-formulaire__titre\">Pagina niet gevonden</h1>").doesNotContain(WHITELABEL);
        }

        @Test
        @DisplayName("membre connecté : retour à « Mon compte »")
        void membre() throws Exception {
            HttpResponse<String> page = connecte(TypeUtilisateur.MEMBRE).lire("/adresse-inconnue");
            assertThat(page.statusCode()).isEqualTo(404);
            assertThat(page.body()).contains("<h1 class=\"page-formulaire__titre\">Page introuvable</h1>", "<a class=\"btn btn-action btn-lg\" href=\"/mon-compte\">")
                    .doesNotContain(WHITELABEL);
        }

        /**
         * Une référence inconnue lève une exception que le conteneur rend par
         * {@code /error}. Le sélecteur y pointait {@code /error}, et le bandeau manquait
         * quand la page était rendue par un gestionnaire d'exception.
         */
        @Test
        @DisplayName("référence inconnue : sélecteur de langue vers la page demandée, bandeau des cookies")
        void selecteurEtBandeau() throws Exception {
            String chemin = "/commandes/" + UUID.randomUUID();
            HttpResponse<String> page = connecte(TypeUtilisateur.MEMBRE).lire(chemin + "?jeton=secret");
            assertThat(page.statusCode()).isEqualTo(404);
            assertThat(page.body())
                    .contains("<h1 class=\"page-formulaire__titre\">Page introuvable</h1>")
                    .contains("href=\"" + chemin + "?lang=nl\"", "href=\"" + chemin + "?lang=en\"")
                    .contains("class=\"bandeau-cookies\"")
                    .doesNotContain("/error?lang", "jeton=secret");
        }
    }

    @Nested
    @DisplayName("403")
    class Refus {

        @Test
        @DisplayName("membre sur le back-office : refus par la chaîne de filtres")
        void membreSurLeBackOffice() throws Exception {
            HttpResponse<String> page = connecte(TypeUtilisateur.MEMBRE).lire("/admin");
            assertThat(page.statusCode()).isEqualTo(403);
            assertThat(page.body()).contains("<h1 class=\"page-formulaire__titre\">Accès refusé</h1>", "<a class=\"btn btn-action btn-lg\" href=\"/mon-compte\">")
                    .doesNotContain(WHITELABEL);
        }

        @Test
        @DisplayName("administrateur sur un écran du super-administrateur : refus au service, retour au back-office")
        void administrateurSurUnEcranReserve() throws Exception {
            HttpResponse<String> page = connecte(TypeUtilisateur.ADMINISTRATEUR)
                    .lire("/admin/comptes/administrateurs");
            assertThat(page.statusCode()).isEqualTo(403);
            assertThat(page.body()).contains("<h1 class=\"page-formulaire__titre\">Accès refusé</h1>", "<a class=\"btn btn-action btn-lg\" href=\"/admin\">")
                    .doesNotContain(WHITELABEL);
        }
    }

    @Nested
    @DisplayName("500 et autres statuts")
    class AutresStatuts {

        private MockMvc mvc() {
            return MockMvcBuilders.webAppContextSetup(contexte).apply(springSecurity()).build();
        }

        private String rendre(int statut) throws Exception {
            return mvc().perform(get("/error").with(user("membre@exemple.be").roles("MEMBRE"))
                            .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, statut)
                            .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/quelque-part")
                            .accept(MediaType.TEXT_HTML).locale(Locale.FRENCH))
                    .andReturn().getResponse().getContentAsString();
        }

        @Test
        @DisplayName("500 : page traduite, sans trace ni message technique")
        void erreurInterne() throws Exception {
            assertThat(rendre(500)).contains("<h1 class=\"page-formulaire__titre\">Erreur inattendue</h1>")
                    .doesNotContain(WHITELABEL, "Exception", "/quelque-part");
        }

        @Test
        @DisplayName("503 : prestataire de paiement injoignable, page traduite")
        void prestataireInjoignable() throws Exception {
            assertThat(rendre(503))
                    .contains("<h1 class=\"page-formulaire__titre\">Paiement momentanément indisponible</h1>")
                    .doesNotContain(WHITELABEL, "Exception", "/quelque-part");
        }

        @Test
        @DisplayName("tout autre statut (405) : page de repli du projet")
        void repli() throws Exception {
            assertThat(rendre(405)).contains("<h1 class=\"page-formulaire__titre\">Demande impossible</h1>").doesNotContain(WHITELABEL);
        }
    }

    @Nested
    @DisplayName("503 du webhook de paiement")
    class WebhookPendantUnePanne {

        /** Un paiement ouvert chez le prestataire fictif, par les services. Rend sa référence. */
        private String paiementOuvert() {
            String email = "erreurs-webhook-" + COMPTEUR.getAndIncrement() + "@exemple.be";
            Piece piece = transactions.execute(statut -> {
                utilisateurs.save(MembresDeTest.membre(email, "$2a$12$h", "Dupont", "Marie"));
                Categorie categorie = categories.findByCode("IT-ERR-CAT").orElseGet(() -> categories.save(
                        new Categorie("IT-ERR-CAT", "Pièces du test des erreurs", TypeCategorie.PIECE)));
                Piece nouvelle = new Piece(categorie, "IT-ERR-" + COMPTEUR.getAndIncrement(),
                        "Filtre du test des erreurs", new BigDecimal("10.00"));
                nouvelle.setQuantiteStock(5);
                return pieces.save(nouvelle);
            });
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    email, null, List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"))));
            try {
                panierService.ajouterPiece(email, piece.getReference(), 1);
                UUID commande = commandeService.passerCommande(email, true, false, null).reference();
                String page = paiements.initierPaiement(commande, email).urlRedirection();
                return page.substring(page.lastIndexOf('/') + 1);
            } finally {
                SecurityContextHolder.clearContext();
            }
        }

        @Test
        @DisplayName("prestataire en panne : le correspondant reçoit 503, sans le message de la panne ni page du site")
        void reponseSansDetail() throws Exception {
            String chezLePrestataire = paiementOuvert();
            prestataire.programmerPanne(chezLePrestataire, true);
            try {
                // Comme le prestataire : ni session, ni jeton, ni en-tête Accept.
                HttpResponse<String> reponse = HttpClient.newHttpClient().send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/webhooks/paiement"))
                                .header("Content-Type", "application/x-www-form-urlencoded")
                                .POST(HttpRequest.BodyPublishers.ofString("id=" + chezLePrestataire)).build(),
                        HttpResponse.BodyHandlers.ofString());

                assertThat(reponse.statusCode()).isEqualTo(503);
                assertThat(reponse.body()).contains("\"status\":503")
                        .doesNotContain("Panne", chezLePrestataire, "Exception", "trace", WHITELABEL);
            } finally {
                prestataire.programmerPanne(chezLePrestataire, false);
            }
        }
    }
}
