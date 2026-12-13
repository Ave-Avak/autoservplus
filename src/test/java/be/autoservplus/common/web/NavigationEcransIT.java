package be.autoservplus.common.web;

import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.navigation.TableFilAriane;
import be.autoservplus.support.SocleIntegration;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Navigation des écrans : chaque route GET est classee, chaque menu s'ouvre, chaque
 * écran est atteignable par des clics.
 *
 * <p>Le tableau de bord du back-office n'avait aucun lien
 * entrant, cinq écrans n'étaient atteints que par leur adresse, un lien menait un
 * administrateur à un 403 et un autre à un 404. Le {@code verify} restait vert, aucun
 * test n'ouvrant ce qu'un utilisateur ouvre. Trois volets :</p>
 * <ol>
 *   <li>Balayage : les routes GET sont lues dans le mapping de Spring MVC et
 *       confrontées à la table {@link #ROUTES}. Une route absente de la table, ou une
 *       entrée sans route, fait échouer le test : une route neuve doit être classee.
 *       Le statut attendu est vérifié pour chaque rôle : anonyme, membre,
 *       administrateur, super-administrateur. Les variables de chemin reçoivent une
 *       référence aléatoire : le rôle autorisé reçoit 404, le rôle refusé 403. Le
 *       refus précède toute recherche, ce que le volet « refus sans oracle » vérifie
 *       avec une ressource réelle.</li>
 *   <li>Cohérence des menus : la page d'arrivée de chaque rôle est rendue, ses
 *       liens d'en-tête, de menu et de cartes sont ouverts un à un. Aucun ne doit
 *       répondre 403, 404 ou 500.</li>
 *   <li>Atteignabilité : chaque écran sans variable figure dans un menu d'un rôle
 *       autorisé, ou dans {@link #ATTEINTS_DEPUIS}, qui nomme la page qui y mène.
 *       Le test vérifie que cette page porte bien le lien. Les écrans qu'aucun clic
 *       n'atteint par construction (lien de courriel, étape de connexion) sont dans
 *       {@link #HORS_NAVIGATION}, avec leur motif.</li>
 * </ol>
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Navigation des écrans (integration)")
class NavigationEcransIT extends SocleIntegration {

    enum Role { ANONYME, MEMBRE, ADMINISTRATEUR, SUPER_ADMINISTRATEUR }

    /** Qui peut ouvrir la route. */
    enum Acces { PUBLIC, CONNECTE, BACK_OFFICE, SUPER, ETAPE }

    /**
     * Une route GET classee.
     *
     * @param appel           adresse concrète appelée (variables remplacées, paramètres requis)
     * @param ecran           page HTML de navigation. {@code false} pour un fichier, un
     *                        fragment HTMX ou un retour de prestataire
     * @param statutAutorise  statut attendu pour un rôle autorisé
     */
    record Route(String patron, String appel, Acces acces, boolean ecran, int statutAutorise) {

        boolean aVariable() {
            return patron.contains("{");
        }
    }

    private static final String REF = UUID.randomUUID().toString();
    private static final String PERIODE = "?depuis=2026-01-01&jusqua=2026-01-31";

    private static final List<Route> ROUTES = List.of(
            // --- public
            ecran("/", Acces.PUBLIC),
            ecran("/accueil", Acces.PUBLIC),
            ecran("/services", Acces.PUBLIC),
            ecran("/pieces", Acces.PUBLIC),
            ecran("/accessoires", Acces.PUBLIC),
            ecran("/entretien", Acces.PUBLIC),
            // Ancienne adresse d'un catalogue unique, redirigée vers les prestations.
            new Route("/catalogue", "/catalogue", Acces.PUBLIC, false, 302),
            ecran("/recherche", Acces.PUBLIC),
            ecran("/contact", Acces.PUBLIC),
            ecran("/cookies", Acces.PUBLIC),
            ecran("/cgv", Acces.PUBLIC),
            ecran("/mentions-legales", Acces.PUBLIC),
            ecran("/confidentialite", Acces.PUBLIC),
            ecran("/garantie-legale", Acces.PUBLIC),
            ecran("/retractation/formulaire", Acces.PUBLIC),
            ecran("/connexion", Acces.PUBLIC),
            ecran("/inscription", Acces.PUBLIC),
            ecran("/inscription/renvoyer-verification", Acces.PUBLIC),
            ecran("/inscription/confirmee", Acces.PUBLIC),
            ecran("/mot-de-passe/oublie", Acces.PUBLIC),
            ecran("/compte-supprime", Acces.PUBLIC),
            // Liens reçus par courriel : un jeton inconnu rend la page « lien invalide » en 404.
            new Route("/inscription/verification", "/inscription/verification?jeton=inconnu",
                    Acces.PUBLIC, true, 404),
            new Route("/mot-de-passe/nouveau", "/mot-de-passe/nouveau?jeton=inconnu",
                    Acces.PUBLIC, true, 404),
            new Route("/changement-adresse/confirmation", "/changement-adresse/confirmation?jeton=inconnu",
                    Acces.PUBLIC, true, 404),
            new Route("/compte/definition", "/compte/definition?jeton=inconnu", Acces.PUBLIC, true, 404),
            // Abonnement à l'agenda (F38) : lu par un client de calendrier, sans session. Un
            // jeton bien formé mais inconnu répond 404, comme un jeton révoqué.
            new Route("/agenda/{jeton}.ics", "/agenda/" + "A".repeat(43) + ".ics", Acces.PUBLIC, false, 404),
            variable("/services/{reference}", Acces.PUBLIC),
            variable("/pieces/{reference}", Acces.PUBLIC),
            variable("/accessoires/{reference}", Acces.PUBLIC),
            variable("/entretien/{reference}", Acces.PUBLIC),
            new Route("/documents/{type}/{version}", "/documents/CGV/inconnue", Acces.PUBLIC, true, 404),
            new Route("/retractation/formulaire/pdf", "/retractation/formulaire/pdf", Acces.PUBLIC, false, 200),
            new Route("/images/galerie/{reference}", "/images/galerie/" + REF, Acces.PUBLIC, false, 404),
            new Route("/images/galerie/{reference}/vignette", "/images/galerie/" + REF + "/vignette", Acces.PUBLIC, false, 404),
            // --- étapes de connexion : une connexion aboutie est renvoyée à sa page d'arrivée
            ecran("/connexion/etape", Acces.ETAPE),
            ecran("/connexion/etape/second-facteur", Acces.ETAPE),
            ecran("/connexion/etape/mot-de-passe", Acces.ETAPE),
            ecran("/connexion/etape/enrolement", Acces.ETAPE),
            // --- espace connecté
            ecran("/mon-compte", Acces.CONNECTE),
            ecran("/mon-profil", Acces.CONNECTE),
            ecran("/mon-profil/adresse", Acces.CONNECTE),
            ecran("/mon-profil/mot-de-passe", Acces.CONNECTE),
            ecran("/mon-profil/securite", Acces.CONNECTE),
            ecran("/mon-profil/securite/enrolement", Acces.CONNECTE),
            new Route("/mon-profil/securite/codes", "/mon-profil/securite/codes", Acces.CONNECTE, true, 302),
            ecran("/mes-vehicules", Acces.CONNECTE),
            ecran("/mes-vehicules/nouveau", Acces.CONNECTE),
            variable("/mes-vehicules/{reference}/modifier", Acces.CONNECTE),
            variable("/mes-vehicules/{reference}/historique", Acces.CONNECTE),
            new Route("/mes-vehicules/{reference}/carnet.jsonld", "/mes-vehicules/" + REF + "/carnet.jsonld",
                    Acces.CONNECTE, false, 404),
            ecran("/mes-rendez-vous", Acces.CONNECTE),
            ecran("/mes-rendez-vous/abonnement", Acces.CONNECTE),
            ecran("/mes-rendez-vous/nouveau", Acces.CONNECTE),
            new Route("/mes-rendez-vous/nouveau/creneaux", "/mes-rendez-vous/nouveau/creneaux?date=2026-01-05",
                    Acces.CONNECTE, false, 200),
            new Route("/mes-rendez-vous/nouveau/jours", "/mes-rendez-vous/nouveau/jours", Acces.CONNECTE, false, 200),
            variable("/mes-rendez-vous/{reference}", Acces.CONNECTE),
            variable("/mes-rendez-vous/{reference}/modifier", Acces.CONNECTE),
            new Route("/mes-rendez-vous/{reference}/modifier/creneaux",
                    "/mes-rendez-vous/" + REF + "/modifier/creneaux?date=2026-01-05", Acces.CONNECTE, false, 404),
            new Route("/mes-rendez-vous/{reference}/agenda.ics", "/mes-rendez-vous/" + REF + "/agenda.ics",
                    Acces.CONNECTE, false, 404),
            variable("/mes-interventions/{reference}", Acces.CONNECTE),
            new Route("/mes-interventions/{reference}/statut", "/mes-interventions/" + REF + "/statut",
                    Acces.CONNECTE, false, 404),
            new Route("/mes-interventions/depuis-rdv/{rdvReference}", "/mes-interventions/depuis-rdv/" + REF,
                    Acces.CONNECTE, true, 404),
            variable("/mes-interventions/{reference}/validation", Acces.CONNECTE),
            new Route("/mes-interventions/{reference}/document-de-cloture.pdf",
                    "/mes-interventions/" + REF + "/document-de-cloture.pdf", Acces.CONNECTE, false, 404),
            new Route("/mes-interventions/{reference}/photos/{photo}",
                    "/mes-interventions/" + REF + "/photos/" + REF, Acces.CONNECTE, false, 404),
            variable("/mes-avis/{reference}/nouveau", Acces.CONNECTE),
            ecran("/mes-messages", Acces.CONNECTE),
            ecran("/mes-messages/nouveau", Acces.CONNECTE),
            variable("/mes-messages/{reference}", Acces.CONNECTE),
            // Fragments rafraîchis par HTMX : un fil inconnu répond 404, le compteur rend son nombre.
            new Route("/mes-messages/{reference}/messages", "/mes-messages/" + REF + "/messages?apres=0",
                    Acces.CONNECTE, false, 404),
            new Route("/mes-messages/compteur", "/mes-messages/compteur", Acces.CONNECTE, false, 200),
            ecran("/mes-notifications", Acces.CONNECTE),
            // Fragment HTMX du récapitulatif : sans jour choisi, il invite à en choisir un.
            new Route("/commande/creneaux", "/commande/creneaux?vehicule=" + REF, Acces.CONNECTE, false, 200),
            new Route("/commande/jours", "/commande/jours?vehicule=" + REF, Acces.CONNECTE, false, 200),
            // Ouvre l'objet de la notification : une notification inconnue répond 404.
            new Route("/mes-notifications/{id}/ouvrir", "/mes-notifications/999999999/ouvrir",
                    Acces.CONNECTE, false, 404),
            ecran("/mes-donnees", Acces.CONNECTE),
            ecran("/supprimer-mon-compte", Acces.CONNECTE),
            ecran("/panier", Acces.CONNECTE),
            ecran("/panier/vider", Acces.CONNECTE),
            new Route("/commande", "/commande", Acces.CONNECTE, true, 302),
            new Route("/commande/{reference}/retour", "/commande/" + REF + "/retour", Acces.CONNECTE, false, 404),
            variable("/commande/{reference}/confirmation", Acces.CONNECTE),
            ecran("/commandes", Acces.CONNECTE),
            variable("/commandes/{reference}", Acces.CONNECTE),
            variable("/commandes/{reference}/annulation", Acces.CONNECTE),
            variable("/commandes/{reference}/rendez-vous", Acces.CONNECTE),
            new Route("/commandes/{reference}/rendez-vous/creneaux",
                    "/commandes/" + REF + "/rendez-vous/creneaux?date=2026-01-05", Acces.CONNECTE, false, 404),
            new Route("/commandes/{reference}/rendez-vous/jours",
                    "/commandes/" + REF + "/rendez-vous/jours", Acces.CONNECTE, false, 404),
            new Route("/factures/{reference}/pdf", "/factures/" + REF + "/pdf", Acces.CONNECTE, false, 404),
            ecran("/mes-devis", Acces.CONNECTE),
            ecran("/mes-documents", Acces.CONNECTE),
            new Route("/mes-devis/{reference}/pdf", "/mes-devis/" + REF + "/pdf", Acces.CONNECTE, false, 404),
            new Route("/avoirs/{reference}/pdf", "/avoirs/" + REF + "/pdf", Acces.CONNECTE, false, 404),
            new Route("/paiement-fictif/{referencePrestataire}", "/paiement-fictif/inconnue",
                    Acces.CONNECTE, false, 404),
            // --- back-office
            ecran("/admin", Acces.BACK_OFFICE),
            ecran("/admin/rendez-vous", Acces.BACK_OFFICE),
            ecran("/admin/rendez-vous/agenda", Acces.BACK_OFFICE),
            ecran("/admin/rendez-vous/historique", Acces.BACK_OFFICE),
            variable("/admin/rendez-vous/{reference}", Acces.BACK_OFFICE),
            variable("/admin/rendez-vous/{reference}/refuser", Acces.BACK_OFFICE),
            variable("/admin/rendez-vous/{reference}/annuler", Acces.BACK_OFFICE),
            variable("/admin/rendez-vous/{reference}/modifier", Acces.BACK_OFFICE),
            new Route("/admin/rendez-vous/{reference}/modifier/creneaux",
                    "/admin/rendez-vous/" + REF + "/modifier/creneaux?date=2026-01-05", Acces.BACK_OFFICE, false, 404),
            ecran("/admin/interventions", Acces.BACK_OFFICE),
            variable("/admin/interventions/{reference}", Acces.BACK_OFFICE),
            new Route("/admin/interventions/{reference}/document-de-cloture.pdf",
                    "/admin/interventions/" + REF + "/document-de-cloture.pdf", Acces.BACK_OFFICE, false, 404),
            new Route("/admin/interventions/{reference}/photos/{photo}",
                    "/admin/interventions/" + REF + "/photos/" + REF, Acces.BACK_OFFICE, false, 404),
            variable("/admin/vehicules/{reference}/historique", Acces.BACK_OFFICE),
            ecran("/admin/commandes-a-planifier", Acces.BACK_OFFICE),
            variable("/admin/commandes-a-planifier/{reference}", Acces.BACK_OFFICE),
            ecran("/admin/catalogue/prestations", Acces.BACK_OFFICE),
            ecran("/admin/catalogue/prestations/nouvelle", Acces.BACK_OFFICE),
            variable("/admin/catalogue/prestations/{reference}/modifier", Acces.BACK_OFFICE),
            variable("/admin/catalogue/prestations/{reference}/supprimer", Acces.BACK_OFFICE),
            ecran("/admin/catalogue/pieces", Acces.BACK_OFFICE),
            ecran("/admin/catalogue/pieces/nouvelle", Acces.BACK_OFFICE),
            variable("/admin/catalogue/pieces/{reference}/modifier", Acces.BACK_OFFICE),
            variable("/admin/catalogue/pieces/{reference}/supprimer", Acces.BACK_OFFICE),
            ecran("/admin/catalogue/categories", Acces.BACK_OFFICE),
            ecran("/admin/catalogue/categories/nouvelle", Acces.BACK_OFFICE),
            variable("/admin/catalogue/categories/{code}/modifier", Acces.BACK_OFFICE),
            variable("/admin/catalogue/categories/{code}/supprimer", Acces.BACK_OFFICE),
            ecran("/admin/planning/plages", Acces.BACK_OFFICE),
            ecran("/admin/planning/plages/nouvelle", Acces.BACK_OFFICE),
            // Les plages n'ont pas de référence publique : identifiant numérique inconnu.
            new Route("/admin/planning/plages/{id}/modifier", "/admin/planning/plages/999999999/modifier",
                    Acces.BACK_OFFICE, true, 404),
            new Route("/admin/planning/plages/{id}/retirer", "/admin/planning/plages/999999999/retirer",
                    Acces.BACK_OFFICE, true, 404),
            ecran("/admin/planning/postes", Acces.BACK_OFFICE),
            ecran("/admin/planning/postes/nouveau", Acces.BACK_OFFICE),
            variable("/admin/planning/postes/{reference}/modifier", Acces.BACK_OFFICE),
            variable("/admin/planning/postes/{reference}/supprimer", Acces.BACK_OFFICE),
            ecran("/admin/planning/indisponibilites", Acces.BACK_OFFICE),
            ecran("/admin/planning/parametres", Acces.BACK_OFFICE),
            ecran("/admin/planning/indisponibilites/nouvelle", Acces.BACK_OFFICE),
            variable("/admin/planning/indisponibilites/{reference}/modifier", Acces.BACK_OFFICE),
            variable("/admin/planning/indisponibilites/{reference}/retirer", Acces.BACK_OFFICE),
            new Route("/admin/galerie/{type}/{reference}", "/admin/galerie/interventions/" + REF,
                    Acces.BACK_OFFICE, true, 404),
            ecran("/admin/import", Acces.BACK_OFFICE),
            ecran("/admin/export", Acces.BACK_OFFICE),
            new Route("/admin/export/factures.csv", "/admin/export/factures.csv" + PERIODE,
                    Acces.BACK_OFFICE, false, 200),
            new Route("/admin/export/avoirs.csv", "/admin/export/avoirs.csv" + PERIODE,
                    Acces.BACK_OFFICE, false, 200),
            new Route("/admin/export/commandes.csv", "/admin/export/commandes.csv" + PERIODE,
                    Acces.BACK_OFFICE, false, 200),
            new Route("/admin/tableau-de-bord/indicateurs.csv", "/admin/tableau-de-bord/indicateurs.csv",
                    Acces.BACK_OFFICE, false, 200),
            new Route("/admin/tableau-de-bord/chiffre-quotidien.csv", "/admin/tableau-de-bord/chiffre-quotidien.csv",
                    Acces.BACK_OFFICE, false, 200),
            ecran("/admin/retractations", Acces.BACK_OFFICE),
            variable("/admin/retractations/{reference}/refuser", Acces.BACK_OFFICE),
            variable("/admin/retractations/{reference}/virement", Acces.BACK_OFFICE),
            ecran("/admin/messages", Acces.BACK_OFFICE),
            variable("/admin/messages/{reference}", Acces.BACK_OFFICE),
            new Route("/admin/messages/{reference}/messages", "/admin/messages/" + REF + "/messages?apres=0",
                    Acces.BACK_OFFICE, false, 404),
            ecran("/admin/avis", Acces.BACK_OFFICE),
            ecran("/admin/comptes", Acces.BACK_OFFICE),
            variable("/admin/comptes/{reference}", Acces.BACK_OFFICE),
            variable("/admin/comptes/{reference}/modification", Acces.BACK_OFFICE),
            ecran("/admin/commandes", Acces.BACK_OFFICE),
            variable("/admin/commandes/{reference}", Acces.BACK_OFFICE),
            variable("/admin/commandes/{reference}/annuler", Acces.BACK_OFFICE),
            ecran("/admin/paiements-a-rembourser", Acces.BACK_OFFICE),
            variable("/admin/paiements-a-rembourser/{reference}", Acces.BACK_OFFICE),
            ecran("/admin/factures", Acces.BACK_OFFICE),
            ecran("/admin/avoirs", Acces.BACK_OFFICE),
            new Route("/admin/factures/{reference}/pdf", "/admin/factures/" + REF + "/pdf", Acces.BACK_OFFICE, false, 404),
            new Route("/admin/avoirs/{reference}/pdf", "/admin/avoirs/" + REF + "/pdf", Acces.BACK_OFFICE, false, 404),
            ecran("/admin/journal", Acces.BACK_OFFICE),
            ecran("/admin/cles-api", Acces.BACK_OFFICE),
            ecran("/admin/cles-api/nouvelle", Acces.BACK_OFFICE),
            variable("/admin/cles-api/{reference}/revoquer", Acces.BACK_OFFICE),
            ecran("/admin/comptes/administrateurs", Acces.SUPER),
            ecran("/admin/comptes/administrateurs/nouveau", Acces.SUPER));

    /**
     * Routes GET qui ne sont pas des écrans de l'application : API publique et sa
     * documentation, page d'erreur du conteneur. Classées pour que le balayage reste
     * exhaustif. Leur comportement est tenu ailleurs ({@code ApiPubliqueIT},
     * {@code PagesErreurIT}).
     */
    private static final Set<String> HORS_ECRANS_PREFIXES = Set.of("/api/", "/error");

    /**
     * Écrans sans variable atteints depuis une autre page que la page d'arrivée : la
     * route, la page qui porte le lien, et le rôle qui l'ouvre. Le test rend la page et y
     * cherche le lien.
     */
    private static final Map<String, Atteinte> ATTEINTS_DEPUIS = new LinkedHashMap<>();

    record Atteinte(String page, Role role) {
    }

    static {
        // L'en-tête du site ne mène qu'à /catalogue, redirection temporaire sans page à
        // elle, où le test ne peut lire aucun lien. Les prestations sont atteintes depuis
        // l'accueil, les pièces par les onglets des prestations.
        ATTEINTS_DEPUIS.put("/services", new Atteinte("/", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/pieces", new Atteinte("/services", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/recherche", new Atteinte("/services", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/accessoires", new Atteinte("/services", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/entretien", new Atteinte("/services", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/inscription/renvoyer-verification", new Atteinte("/connexion", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/mot-de-passe/oublie", new Atteinte("/connexion", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/cookies", new Atteinte("/", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/cgv", new Atteinte("/", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/mentions-legales", new Atteinte("/", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/confidentialite", new Atteinte("/", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/garantie-legale", new Atteinte("/pieces", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/retractation/formulaire", new Atteinte("/", Role.ANONYME));
        ATTEINTS_DEPUIS.put("/mon-profil/adresse", new Atteinte("/mon-profil", Role.MEMBRE));
        ATTEINTS_DEPUIS.put("/mon-profil/mot-de-passe", new Atteinte("/mon-profil", Role.MEMBRE));
        ATTEINTS_DEPUIS.put("/mon-profil/securite", new Atteinte("/mon-profil", Role.MEMBRE));
        ATTEINTS_DEPUIS.put("/mon-profil/securite/enrolement", new Atteinte("/mon-profil/securite", Role.MEMBRE));
        ATTEINTS_DEPUIS.put("/mes-vehicules/nouveau", new Atteinte("/mes-vehicules", Role.MEMBRE));
        ATTEINTS_DEPUIS.put("/mes-messages/nouveau", new Atteinte("/mes-messages", Role.MEMBRE));
        ATTEINTS_DEPUIS.put("/mes-rendez-vous/abonnement", new Atteinte("/mes-rendez-vous", Role.MEMBRE));
        ATTEINTS_DEPUIS.put("/admin/catalogue/prestations/nouvelle",
                new Atteinte("/admin/catalogue/prestations", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/catalogue/pieces/nouvelle",
                new Atteinte("/admin/catalogue/pieces", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/catalogue/categories/nouvelle",
                new Atteinte("/admin/catalogue/categories", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/planning/plages/nouvelle",
                new Atteinte("/admin/planning/plages", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/planning/postes/nouveau",
                new Atteinte("/admin/planning/postes", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/planning/indisponibilites/nouvelle",
                new Atteinte("/admin/planning/indisponibilites", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/rendez-vous/historique",
                new Atteinte("/admin/rendez-vous", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/avoirs", new Atteinte("/admin/factures", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/paiements-a-rembourser",
                new Atteinte("/admin/commandes", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/cles-api/nouvelle", new Atteinte("/admin/cles-api", Role.ADMINISTRATEUR));
        ATTEINTS_DEPUIS.put("/admin/comptes/administrateurs/nouveau",
                new Atteinte("/admin/comptes/administrateurs", Role.SUPER_ADMINISTRATEUR));
    }

    /** Écrans sans variable qu'aucun clic n'atteint, par construction, avec leur motif. */
    private static final Map<String, String> HORS_NAVIGATION = Map.ofEntries(
            Map.entry("/accueil", "alias de « / »"),
            Map.entry("/compte-supprime", "redirection après la suppression du compte"),
            Map.entry("/inscription/verification", "lien reçu par courriel"),
            Map.entry("/inscription/confirmee", "redirection après l'envoi du formulaire d'inscription"),
            Map.entry("/mot-de-passe/nouveau", "lien reçu par courriel"),
            Map.entry("/changement-adresse/confirmation", "lien reçu par courriel"),
            Map.entry("/compte/definition", "lien reçu par courriel"),
            Map.entry("/connexion/etape", "parcours de connexion"),
            Map.entry("/connexion/etape/second-facteur", "parcours de connexion"),
            Map.entry("/connexion/etape/mot-de-passe", "parcours de connexion"),
            Map.entry("/connexion/etape/enrolement", "parcours de connexion"),
            Map.entry("/mon-profil/securite/codes", "redirection après enrôlement ou régénération"),
            Map.entry("/panier/vider", "bouton du panier, affiché seulement s'il contient une ligne"),
            Map.entry("/commande", "bouton du panier, affiché seulement s'il contient une ligne"));

    /**
     * Les écrans ouverts à tous, tels que classés ici. {@code PremiereVisiteSansSessionIT}
     * les ouvre sur un vrai serveur : la liste n'est écrite qu'à un endroit.
     */
    static List<Route> ecransPublics() {
        return ROUTES.stream().filter(route -> route.ecran() && route.acces() == Acces.PUBLIC).toList();
    }

    /**
     * Les écrans sans variable qu'un rôle ouvre en 200, tels que classés ici.
     * {@code EcransDansLeNavigateurIT} les ouvre dans un navigateur : un écran ajouté à la
     * table est balayé sans rien écrire de plus.
     */
    static List<String> ecransOuvertsA(Role role) {
        return ROUTES.stream()
                .filter(route -> route.ecran() && !route.aVariable() && route.statutAutorise() == 200)
                .filter(route -> autorise(route, role) && attendu(route, role) == 200)
                .map(Route::appel)
                .toList();
    }

    private static Route ecran(String patron, Acces acces) {
        return new Route(patron, patron, acces, true, acces == Acces.ETAPE ? 302 : 200);
    }

    private static Route variable(String patron, Acces acces) {
        return new Route(patron, patron.replaceAll("\\{[^}]+}", REF), acces, true, 404);
    }

    private static final Map<Role, String> PAGES_ARRIVEE = Map.of(
            Role.ANONYME, "/",
            Role.MEMBRE, "/mon-compte",
            Role.ADMINISTRATEUR, "/admin",
            Role.SUPER_ADMINISTRATEUR, "/admin");

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping mapping;
    private final TableFilAriane filAriane = new TableFilAriane();

    private final Map<Role, Utilisateur> comptes = new LinkedHashMap<>();

    @BeforeAll
    void comptes() {
        comptes.put(Role.MEMBRE, creer("balayage-membre@exemple.be", TypeUtilisateur.MEMBRE));
        comptes.put(Role.ADMINISTRATEUR, creer("balayage-admin@exemple.be", TypeUtilisateur.ADMINISTRATEUR));
        comptes.put(Role.SUPER_ADMINISTRATEUR,
                creer("balayage-chef@exemple.be", TypeUtilisateur.SUPER_ADMINISTRATEUR));
    }

    private Utilisateur creer(String email, TypeUtilisateur type) {
        Utilisateur u = new Utilisateur(email, "{noop}inutilise", "Nom", "Prenom", type);
        u.confirmerAdresseEmail();
        u.setStatut(StatutUtilisateur.ACTIF);
        return utilisateurs.saveAndFlush(u);
    }

    private MockHttpServletResponse ouvrir(String adresse, Role role) throws Exception {
        MockHttpServletRequestBuilder requete = get(adresse).locale(Locale.FRENCH);
        if (role != Role.ANONYME) {
            requete = requete.with(user(comptes.get(role).getEmail()).roles(role.name()));
        }
        return mvc.perform(requete).andReturn().getResponse();
    }

    private Set<String> routesGetDuMapping() {
        Set<String> routes = new TreeSet<>();
        for (RequestMappingInfo info : mapping.getHandlerMethods().keySet()) {
            Set<RequestMethod> methodes = info.getMethodsCondition().getMethods();
            if (methodes.isEmpty() || methodes.contains(RequestMethod.GET)) {
                routes.addAll(info.getPatternValues());
            }
        }
        return routes;
    }

    private static boolean horsEcrans(String route) {
        return HORS_ECRANS_PREFIXES.stream().anyMatch(route::startsWith);
    }

    /** Statut attendu pour un rôle. Une redirection est notée 302. */
    private static int attendu(Route route, Role role) {
        boolean anonyme = role == Role.ANONYME;
        return switch (route.acces()) {
            case PUBLIC -> route.statutAutorise();
            case CONNECTE, ETAPE -> anonyme ? 302 : route.statutAutorise();
            case BACK_OFFICE -> anonyme ? 302 : role == Role.MEMBRE ? 403 : route.statutAutorise();
            case SUPER -> anonyme ? 302 : role == Role.SUPER_ADMINISTRATEUR ? route.statutAutorise() : 403;
        };
    }

    private static boolean autorise(Route route, Role role) {
        int statut = attendu(route, role);
        return statut != 403 && !(role == Role.ANONYME && route.acces() != Acces.PUBLIC);
    }

    /** Liens internes d'une page : en-tête, menus et pied, ou la page entière. */
    private static Set<String> liens(String html, boolean pageEntiere) {
        Document page = Jsoup.parse(html);
        String selecteur = pageEntiere
                ? "a[href], form[method=get][action], form:not([method])[action]"
                : "header a[href], nav a[href], footer a[href]";
        Set<String> liens = new TreeSet<>();
        for (Element element : page.select(selecteur)) {
            String cible = element.hasAttr("href") ? element.attr("href") : element.attr("action");
            if (cible.startsWith("/") && !cible.contains("lang=") && !cible.startsWith("/css/")) {
                liens.add(cible.split("[?#]")[0]);
            }
        }
        return liens;
    }

    /**
     * Le fil d'Ariane (Charte graphique §6.1) couvre chaque écran : une route d'écran neuve
     * doit y recevoir un parent et un libellé, ou figurer parmi les écrans sans fil avec
     * son motif. Une entrée sans route casse la build aussi, comme une route sans
     * classement ici.
     */
    @Test
    @DisplayName("chaque écran figure au fil d'Ariane ou parmi les écrans sans fil, et réciproquement")
    void filArianeCouvreLesEcrans() {
        Set<String> ecrans = ROUTES.stream().filter(Route::ecran).map(Route::patron)
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(filAriane.patronsClasses()).as("classement du fil d'Ariane").isEqualTo(ecrans);
    }

    @Nested
    @DisplayName("balayage des routes")
    class Balayage {

        @Test
        @DisplayName("toute route GET est classée, et toute entrée de la table existe")
        void tableExhaustive() {
            Set<String> mapping = routesGetDuMapping();
            Set<String> classees = ROUTES.stream().map(Route::patron).collect(Collectors.toCollection(TreeSet::new));

            assertThat(mapping.stream().filter(r -> !horsEcrans(r) && !classees.contains(r)).toList())
                    .as("routes GET non classées : ajoutez-les à ROUTES avec l'accès attendu")
                    .isEmpty();
            assertThat(classees.stream().filter(r -> !mapping.contains(r)).toList())
                    .as("entrées de ROUTES sans route : retirez-les")
                    .isEmpty();
        }

        @Test
        @DisplayName("chaque route répond, pour chaque rôle, le statut attendu")
        void statutsParRole() throws Exception {
            List<String> ecarts = new ArrayList<>();
            for (Route route : ROUTES) {
                for (Role role : Role.values()) {
                    MockHttpServletResponse reponse;
                    try {
                        reponse = ouvrir(route.appel(), role);
                    } catch (Exception e) {
                        // Hors de MockMvc, le conteneur en ferait un 500.
                        ecarts.add(role + " " + route.appel() + " : exception " + e.getMessage());
                        continue;
                    }
                    int attendu = attendu(route, role);
                    // Une redirection d'anonyme mène à la connexion, sauf sur une route
                    // publique qui redirige elle-même (/catalogue).
                    boolean conforme = reponse.getStatus() == attendu
                            && (attendu != 302 || role != Role.ANONYME || route.acces() == Acces.PUBLIC
                                || String.valueOf(reponse.getRedirectedUrl()).endsWith("/connexion"));
                    if (!conforme) {
                        ecarts.add(role + " " + route.appel() + " : " + reponse.getStatus()
                                + " (attendu " + attendu + "), redirige vers " + reponse.getRedirectedUrl());
                    }
                }
            }
            assertThat(ecarts).as("statuts inattendus").isEmpty();
        }

        /**
         * Garde de la mise en page : chaque écran public, ouvert en anonyme, et chaque écran
         * du membre, ouvert par le membre, rend l'en-tête de la vitrine, page d'erreur
         * comprise. Complète {@code GabaritVitrineTest}, qui lit les gabarits : celui-ci lit
         * ce que le navigateur reçoit.
         */
        @Test
        @DisplayName("chaque écran public ou membre rend l'en-tête de la vitrine")
        void ecransDansLaVitrine() throws Exception {
            List<String> horsVitrine = new ArrayList<>();
            for (Route route : ROUTES) {
                if (!route.ecran() || (route.acces() != Acces.PUBLIC && route.acces() != Acces.CONNECTE)) {
                    continue;
                }
                Role role = route.acces() == Acces.PUBLIC ? Role.ANONYME : Role.MEMBRE;
                MockHttpServletResponse reponse = ouvrir(route.appel(), role);
                String type = String.valueOf(reponse.getContentType());
                if (type.startsWith("text/html")
                        && !reponse.getContentAsString(StandardCharsets.UTF_8).contains("<header class=\"entete-site\">")) {
                    horsVitrine.add(role + " " + route.appel() + " (" + reponse.getStatus() + ")");
                }
            }
            assertThat(horsVitrine).as("écrans sans l'en-tête de la vitrine").isEmpty();
        }
    }

    /**
     * Le refus précède toute recherche : sans quoi la différence entre 403 (la ressource
     * existe) et 404 (elle n'existe pas) dirait au rôle refusé quelles références
     * existent. Vérifié avec une ressource réelle, pour chaque écran à variable du
     * back-office dont la ressource se crée en une ligne.
     */
    @Nested
    @DisplayName("refus sans oracle")
    class RefusSansOracle {

        @Test
        @DisplayName("le membre reçoit 403 sur une fiche du back-office, qu'elle existe ou non")
        void memeRefusQueLaRessourceExisteOuNon() throws Exception {
            String reelle = "/admin/comptes/" + comptes.get(Role.MEMBRE).getReference();
            String inventee = "/admin/comptes/" + UUID.randomUUID();

            assertThat(ouvrir(reelle, Role.ADMINISTRATEUR).getStatus()).as("la fiche existe").isEqualTo(200);
            assertThat(ouvrir(reelle, Role.MEMBRE).getStatus()).isEqualTo(403);
            assertThat(ouvrir(inventee, Role.MEMBRE).getStatus()).isEqualTo(403);
        }

        /** Aucun écran à variable n'est gardé au seul service : le refus est toujours celui de l'URL. */
        @Test
        @DisplayName("les seuls refus posés au service portent sur des écrans sans variable")
        void gardesDeServiceSansVariable() {
            assertThat(ROUTES.stream().filter(r -> r.acces() == Acces.SUPER && r.aVariable()).toList())
                    .as("écran à variable réservé au super-administrateur : ajouter son cas réel ci-dessus")
                    .isEmpty();
        }
    }

    @Nested
    @DisplayName("cohérence des menus")
    class CoherenceDesMenus {

        @Test
        @DisplayName("chaque lien de la page d'arrivée de chaque rôle s'ouvre sans 403, 404 ni 500")
        void liensDesPagesArrivee() throws Exception {
            List<String> ecarts = new ArrayList<>();
            for (Role role : Role.values()) {
                MockHttpServletResponse arrivee = ouvrir(PAGES_ARRIVEE.get(role), role);
                assertThat(arrivee.getStatus()).as("page d'arrivée de " + role).isEqualTo(200);
                for (String lien : liens(arrivee.getContentAsString(), false)) {
                    int statut = ouvrir(lien, role).getStatus();
                    if (statut == 403 || statut == 404 || statut >= 500) {
                        ecarts.add(role + " " + lien + " : " + statut);
                    }
                }
            }
            assertThat(ecarts).as("liens de menu cassés").isEmpty();
        }

        /**
         * Le droit d'accès (art. 15) vaut pour tout titulaire. La suppression, non : un
         * compte du back-office se ferme par le super-administrateur.
         */
        @Test
        @DisplayName("« Mon compte » d'un rôle du back-office : « Mes données » oui, suppression non")
        void mesDonneesSansSuppressionAuBackOffice() throws Exception {
            for (Role role : List.of(Role.ADMINISTRATEUR, Role.SUPER_ADMINISTRATEUR)) {
                Set<String> liens = liens(ouvrir("/mon-compte", role).getContentAsString(), true);
                assertThat(liens).as(role.name()).contains("/mes-donnees").doesNotContain("/supprimer-mon-compte");
            }
            assertThat(liens(ouvrir("/mon-compte", Role.MEMBRE).getContentAsString(), true))
                    .contains("/mes-donnees", "/supprimer-mon-compte");
        }

        /**
         * Le back-office mène à « Mon compte » par sa barre latérale. La liste des
         * interventions ajoutait en bas de page « Retour à mon compte », qui sortait du
         * back-office au milieu d'une tâche.
         */
        @Test
        @DisplayName("back-office : aucun lien vers « Mon compte » dans le contenu des pages")
        void aucunRetourAuCompteDansLeBackOffice() throws Exception {
            for (Role role : List.of(Role.ADMINISTRATEUR, Role.SUPER_ADMINISTRATEUR)) {
                List<String> ecrans = ecransOuvertsA(role).stream().filter(e -> e.startsWith("/admin")).toList();
                assertThat(ecrans).as(role.name()).contains("/admin/interventions");
                for (String ecran : ecrans) {
                    Document page = Jsoup.parse(ouvrir(ecran, role).getContentAsString());
                    assertThat(page.select("main a[href=/mon-compte]")).as(role + ", " + ecran).isEmpty();
                }
            }
        }

        /**
         * L'administrateur ne commande pas (CdC 8.4) et lit ses messages au back-office.
         * Il reçoit en revanche des notifications (avis déposés, messages reçus).
         * Le super-administrateur n'en reçoit aucune, l'exploitant n'étant pas le garage :
         * son en-tête ne porte pas le lien, qui menait à une liste toujours vide.
         */
        @Test
        @DisplayName("en-tête public d'un rôle du back-office : ni panier ni messages du membre, notifications pour l'administrateur seul")
        void enTetePublicDuBackOffice() throws Exception {
            for (Role role : List.of(Role.ADMINISTRATEUR, Role.SUPER_ADMINISTRATEUR)) {
                Set<String> entete = liens(Jsoup.parse(ouvrir("/services", role).getContentAsString())
                        .select("header").outerHtml(), false);
                assertThat(entete).as(role.name()).doesNotContain("/panier", "/mes-messages")
                        .contains("/admin", "/mon-compte");
                assertThat(entete.contains("/mes-notifications")).as(role.name())
                        .isEqualTo(role == Role.ADMINISTRATEUR);
            }
            Set<String> membre = liens(Jsoup.parse(ouvrir("/services", Role.MEMBRE).getContentAsString())
                    .select("header").outerHtml(), false);
            assertThat(membre).contains("/panier", "/mes-messages", "/mes-notifications").doesNotContain("/admin");
        }

        /**
         * Tiroir de Bootstrap sur le site comme au back-office : le bouton désigne le panneau
         * qui porte les liens, et le script est externe. Le rendu replié lui-même relève du
         * navigateur ({@code lot/tests-navigateur}).
         */
        @Test
        @DisplayName("menu repliable : tiroir lié au panneau des liens, script externe")
        void menuRepliable() throws Exception {
            for (Role role : Role.values()) {
                Document page = Jsoup.parse(ouvrir(PAGES_ARRIVEE.get(role), role).getContentAsString());
                Element bouton = page.selectFirst("header button.bouton-menu");
                assertThat(bouton).as(role.name()).isNotNull();
                assertThat(bouton.attr("type")).isEqualTo("button");
                assertThat(bouton.text()).isEqualTo("Menu");
                Element panneau = page.getElementById(bouton.attr("aria-controls"));
                assertThat(panneau).as("panneau désigné par aria-controls").isNotNull();
                assertThat(panneau.select("a[href=/mon-compte], a[href=/connexion]")).as(role.name()).isNotEmpty();
                // Site et back-office : tiroir de Bootstrap, script servi par l'application.
                // Sans script, la feuille déplie le menu et cache le bouton (scripting:
                // none), ce que le passage sans script vérifie dans le navigateur.
                assertThat(bouton.attr("data-bs-toggle")).as(role.name()).isEqualTo("offcanvas");
                assertThat(panneau.hasClass("offcanvas-lg")).as(role.name()).isTrue();
                assertThat(page.select("script[src=/js/bootstrap.bundle.min.js]")).as(role.name()).hasSize(1);
                assertThat(page.select("script[src=/js/menu.js]")).as(role.name()).isEmpty();
                assertThat(page.select("script:not([src])").stream()
                        .filter(s -> !"application/ld+json".equals(s.attr("type")))).as("script en ligne").isEmpty();
            }
        }
    }

    @Nested
    @DisplayName("atteignabilité")
    class Atteignabilite {

        @Test
        @DisplayName("chaque écran sans variable est dans un menu, ou nommé avec la page qui y mène")
        void chaqueEcranEstAtteint() throws Exception {
            Map<Role, Set<String>> menus = new LinkedHashMap<>();
            for (Role role : Role.values()) {
                menus.put(role, liens(ouvrir(PAGES_ARRIVEE.get(role), role).getContentAsString(), false));
            }
            List<String> orphelins = new ArrayList<>();
            for (Route route : ROUTES) {
                if (!route.ecran() || route.aVariable() || HORS_NAVIGATION.containsKey(route.patron())
                        || ATTEINTS_DEPUIS.containsKey(route.patron())) {
                    continue;
                }
                boolean dansUnMenu = menus.entrySet().stream()
                        .anyMatch(e -> autorise(route, e.getKey()) && e.getValue().contains(route.patron()));
                if (!dansUnMenu) {
                    orphelins.add(route.patron());
                }
            }
            assertThat(orphelins).as("écrans atteints par leur seule adresse").isEmpty();
        }

        @Test
        @DisplayName("chaque page nommée porte bien le lien annoncé")
        void pagesNommeesPortentLeLien() throws Exception {
            List<String> ecarts = new ArrayList<>();
            for (Map.Entry<String, Atteinte> entree : ATTEINTS_DEPUIS.entrySet()) {
                Atteinte atteinte = entree.getValue();
                Set<String> liens = liens(ouvrir(atteinte.page(), atteinte.role()).getContentAsString(), true);
                if (!liens.contains(entree.getKey())) {
                    ecarts.add(atteinte.page() + " ne mène pas à " + entree.getKey());
                }
            }
            assertThat(ecarts).isEmpty();
        }

        @Test
        @DisplayName("les listes d'exception ne nomment que des écrans existants, sans variable")
        void listesSansEntreePerimee() {
            Set<String> ecrans = ROUTES.stream().filter(r -> r.ecran() && !r.aVariable())
                    .map(Route::patron).collect(Collectors.toSet());
            assertThat(ATTEINTS_DEPUIS.keySet()).allMatch(ecrans::contains);
            assertThat(HORS_NAVIGATION.keySet()).allMatch(ecrans::contains);
        }
    }
}
