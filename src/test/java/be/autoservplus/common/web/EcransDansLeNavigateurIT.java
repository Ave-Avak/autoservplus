package be.autoservplus.common.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.common.web.NavigationEcransIT.Role;
import be.autoservplus.devis.service.DevisService;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.mfa.ChiffrementSecretMfa;
import be.autoservplus.identite.mfa.Totp;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.service.InterventionService;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.DisponibiliteService;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import be.autoservplus.reservation.service.dto.CreneauDisponible;
import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.retractation.service.AdminRetractationService;
import be.autoservplus.retractation.service.RetractationService;
import be.autoservplus.rgpd.service.SuppressionCompteService;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.Navigateur;
import be.autoservplus.support.RelevesDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.service.CommandeService;
import be.autoservplus.vente.service.EtatRemboursement;
import be.autoservplus.vente.service.PaiementService;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import be.autoservplus.vente.service.RendezVousCommandeService;
import com.deque.html.axecore.playwright.AxeBuilder;
import com.deque.html.axecore.results.CheckedNode;
import com.deque.html.axecore.results.Rule;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.SelectOption;
import com.microsoft.playwright.options.WaitForSelectorState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.within;

/**
 * Les écrans ouverts dans un vrai navigateur, sur un vrai serveur.
 *
 * <p>Les autres tests lisent le texte d'une page. Aucun ne la met en page, n'exécute ses
 * scripts ni n'applique sa politique de sécurité du contenu : un en-tête qui déborde, un
 * {@code onsubmit} bloqué sans erreur visible ou un menu qui ne se replie plus laissaient
 * la build verte, et seule une recette à la main les montrait. Cinq volets :</p>
 * <ol>
 *   <li>Connexion au clavier, une fois par rôle, second facteur compris. La session
 *       obtenue sert ensuite aux autres volets.</li>
 *   <li>Balayage : chaque écran sans variable de {@link NavigationEcransIT}, plus quelques
 *       écrans à variable sur des données semées, pour chaque rôle et à trois largeurs.
 *       Quatre contrôles par page : aucun débordement horizontal, aucune erreur
 *       JavaScript ni violation de la politique de sécurité, aucun ordre de tabulation
 *       forcé, aucune violation grave des règles d'accessibilité axe-core, aucune région
 *       en double.</li>
 *   <li>Clavier : lien d'évitement, menu repliable, touche Échap.</li>
 *   <li>Scripts : les créneaux chargés par HTMX, la confirmation d'une action
 *       destructive.</li>
 *   <li>Absence à un rendez-vous payé et annulation d'une commande par le garage : la
 *       variante affichée sur la commande, puis le parcours du garage à 320 px.</li>
 * </ol>
 *
 * <p>Les largeurs sont 320, 768 et 1280 px. 320 px est la largeur du critère WCAG 2.1
 * 1.4.10 (redistribution) : le contenu doit s'y lire sans défilement horizontal. Le
 * critère excepte ce qui exige deux dimensions, un tableau de données par exemple : c'est
 * la page qui est mesurée, et un tableau qui défile dans son conteneur passe.</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Écrans dans le navigateur (serveur réel, Chromium)")
class EcransDansLeNavigateurIT extends SocleIntegration {

    /** Largeur du critère WCAG 1.4.10, puis une tablette et un écran de bureau. */
    private static final int ETROIT = 320;
    private static final int MOYEN = 768;
    private static final int LARGE = 1280;

    /** Largeur à laquelle la recette du lot de navigation avait mesuré 916 px de page pour un administrateur. */
    private static final int LARGEUR_DU_DEFAUT_CONSTATE = 657;

    /** Cas de la mesure des heures de l'accueil : Inter refusée, puis texte agrandi. */
    private static final String SANS_INTER = "police de secours";
    private static final String TEXTE_DOUBLE = "texte à 200 %";

    private static final String MOT_DE_PASSE = "phrase de passe des tests du navigateur";
    private static final byte[] SECRET_TOTP = "secret de vingt octs".getBytes(StandardCharsets.US_ASCII);

    /** Une violation de ces niveaux fait échouer la build. Les autres vont au rapport. */
    private static final Set<String> IMPACTS_BLOQUANTS = Set.of("critical", "serious");

    /**
     * Étiquettes des règles axe-core jouées sur chaque écran : WCAG 2.0, 2.1 et 2.2, niveaux A
     * et AA. wcag22aa ajoute la taille des cibles (2.5.8), et wcag21aa la saisie automatique
     * et l'orientation : avec wcag2a et wcag2aa seules, aucune des deux versions n'était
     * contrôlée.
     */
    private static final List<String> ETIQUETTES_WCAG =
            List.of("wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa");

    /**
     * Règles hors des étiquettes WCAG, jouées en plus et bloquantes quel que
     * soit leur niveau. landmark-unique : chaque conteneur défilant est une région nommée,
     * et deux régions de même nom sur une page font deux repères qu'un lecteur d'écran
     * ne distingue pas.
     */
    private static final List<String> REGLES_EN_PLUS = List.of("landmark-unique");

    /**
     * Écrans retirés du balayage, avec leur motif. Un écran n'entre ici que pour un défaut
     * inscrit au registre de la dette, jamais pour faire passer la build.
     */
    private static final Map<String, String> HORS_BALAYAGE = Map.of();

    @LocalServerPort private int port;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PrestationRepository prestations;
    @Autowired private PasswordEncoder encodeur;
    @Autowired private ChiffrementSecretMfa chiffrement;
    @Autowired private Clock horloge;
    @Autowired private TransactionTemplate transactions;
    @Autowired private DisponibiliteService disponibilites;
    @Autowired private RdvService rdvService;
    @Autowired private PanierService panierService;
    @Autowired private DevisService devisService;
    @Autowired private CommandeService commandeService;
    @Autowired private PaiementService paiements;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private RendezVousCommandeService rendezVousCommandes;
    @Autowired private RetractationService retractationsDuMembre;
    @Autowired private AdminRetractationService adminRetractations;
    @Autowired private InterventionService dossiers;
    @Autowired private ApplicationEventPublisher evenements;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MessageSource messages;

    private Navigateur navigateur;
    private final Map<Role, Utilisateur> comptes = new EnumMap<>(Role.class);
    private final Map<Role, String> sessions = new EnumMap<>(Role.class);
    private final Map<Role, List<String>> ecransSemes = new EnumMap<>(Role.class);
    /** Violations d'accessibilité non bloquantes : règle, puis les écrans où elle tombe. */
    private final Map<String, Set<String>> violationsMineures = new TreeMap<>();

    private Prestation prestation;
    private LocalDate jourLibre;
    private Vehicule voitureARetirer;

    /** Véhicule des commandes payées, à part : ses rendez-vous manqués ne touchent pas les autres volets. */
    private Vehicule voitureDesCommandesPayees;
    private UUID commandeUneAbsence;
    private UUID commandeDeuxAbsences;
    /** Deux absences aussi, mais une remise l'a entamée : elle ne s'annule plus en entier. */
    private UUID commandeEntamee;
    /** Payée, un rendez-vous pris, aucune absence : celle que le garage annule dans le navigateur. */
    private UUID commandeAAnnuler;
    private UUID commandePlanifiee;
    private UUID rdvDeLaCommandePlanifiee;
    private UUID commandeSansRendezVous;

    @BeforeAll
    void semerEtLancer() {
        Utilisateur membre = MembresDeTest.membre("navigateur-membre@exemple.be", encodeur.encode(MOT_DE_PASSE),
                "Dupont", "Marie");
        comptes.put(Role.MEMBRE, activer(membre));
        comptes.put(Role.ADMINISTRATEUR, avecSecondFacteur(activer(new Utilisateur("navigateur-admin@exemple.be",
                encodeur.encode(MOT_DE_PASSE), "Martin", "Paul", TypeUtilisateur.ADMINISTRATEUR))));
        comptes.put(Role.SUPER_ADMINISTRATEUR, avecSecondFacteur(activer(new Utilisateur(
                "navigateur-exploitant@exemple.be", encodeur.encode(MOT_DE_PASSE), "Peeters", "Anne",
                TypeUtilisateur.SUPER_ADMINISTRATEUR))));
        semerLesDonnees(comptes.get(Role.MEMBRE));
        navigateur = new Navigateur(port);
    }

    @AfterAll
    void fermerEtRapporter() throws IOException {
        if (navigateur != null) {
            navigateur.close();
        }
        ecrireLeRapportDAccessibilite();
    }

    // --- 1. connexion ------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = "ANONYME", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("connexion au clavier, sans souris, jusqu'à la page d'arrivée")
    void connexionAuClavier(Role role) {
        navigateur.parcourir("apres-connexion-" + role, LARGE, session(role), contexte -> {
            Page page = contexte.newPage();
            Response reponse = page.navigate(role == Role.MEMBRE ? "/mon-compte" : "/admin");
            assertThat(reponse.status()).isEqualTo(200);
            assertThat(page.url()).doesNotContain("/connexion");
        });
    }

    /**
     * La session d'un rôle, ouverte une seule fois, au clavier : adresse, tabulation, mot
     * de passe, Entrée, puis le code du second facteur pour les rôles du back-office. Les
     * champs reçoivent le focus sans clic, ce que le test vérifie avant de frapper.
     */
    private String session(Role role) {
        if (role == Role.ANONYME) {
            return null;
        }
        return sessions.computeIfAbsent(role, r -> {
            String[] etat = new String[1];
            navigateur.parcourir("connexion-" + r, LARGE, null, contexte -> {
                Page page = contexte.newPage();
                page.navigate("/connexion");
                attendreLeFocus(page.locator("#email"), "le champ de l'adresse a le focus à l'ouverture");
                page.keyboard().type(comptes.get(r).getEmail());
                page.keyboard().press("Tab");
                attendreLeFocus(page.locator("#password"), "une tabulation mène au mot de passe");
                page.keyboard().type(MOT_DE_PASSE);
                page.keyboard().press("Enter");
                if (r != Role.MEMBRE) {
                    page.waitForURL("**/connexion/etape/second-facteur");
                    attendreLeFocus(page.locator("#code"), "le champ du code a le focus");
                    page.keyboard().type(Totp.code(SECRET_TOTP, Totp.pasDe(horloge.instant())));
                    page.keyboard().press("Enter");
                }
                page.waitForURL(adresse -> !adresse.contains("/connexion"));
                etat[0] = contexte.storageState();
            });
            return etat[0];
        });
    }

    // --- 2. balayage -------------------------------------------------------------------

    static Stream<Arguments> rolesEtLargeurs() {
        return Stream.of(Role.values()).flatMap(role ->
                Stream.of(ETROIT, MOYEN, LARGE).map(largeur -> Arguments.of(role, largeur)));
    }

    @ParameterizedTest(name = "{0} à {1} px")
    @MethodSource("rolesEtLargeurs")
    @DisplayName("balayage : ni débordement, ni erreur de script, ni violation grave d'accessibilité")
    void balayage(Role role, int largeur) {
        List<String> ecrans = new ArrayList<>(NavigationEcransIT.ecransOuvertsA(role));
        ecrans.addAll(ecransSemes.getOrDefault(role, List.of()));
        ecrans.removeAll(HORS_BALAYAGE.keySet());
        // axe-core coûte près d'une seconde par page. Un écran déjà contrôlé sous un rôle
        // moins privilégié ne l'est pas de nouveau : seul l'en-tête y change, et les écrans
        // propres à chaque rôle le couvrent. Les écrans semés, peu nombreux, le sont toujours.
        Set<String> dejaControles = new TreeSet<>();
        for (Role moindre : Role.values()) {
            if (moindre.ordinal() < role.ordinal()) {
                dejaControles.addAll(NavigationEcransIT.ecransOuvertsA(moindre));
            }
        }
        assertThat(ecrans).as("écrans à balayer pour " + role).isNotEmpty();

        navigateur.parcourir("balayage-" + role + "-" + largeur, largeur, session(role), contexte -> {
            List<String> defauts = new ArrayList<>();
            List<String> journal = new ArrayList<>();
            Page page = contexte.newPage();
            page.onPageError(erreur -> journal.add("erreur JavaScript : " + erreur));
            page.onConsoleMessage(message -> {
                if ("error".equals(message.type())) {
                    journal.add((message.text().contains("Content Security Policy")
                            ? "politique de sécurité du contenu : " : "console : ") + message.text());
                }
            });
            Map<String, Integer> captures = new HashMap<>();
            for (String ecran : ecrans) {
                journal.clear();
                List<String> constats = controler(page, ecran, largeur, role, !dejaControles.contains(ecran));
                if (ecran.startsWith("/admin") && largeur != MOYEN) {
                    Navigateur.garder(page, nomDeCapture(ecran, captures));
                }
                if (!constats.isEmpty()) {
                    Navigateur.capturer(page, "defaut-" + role + "-" + largeur + "-" + ecran);
                    constats.forEach(constat -> defauts.add(ecran + " : " + constat));
                }
                journal.forEach(ligne -> defauts.add(ecran + " : " + ligne));
            }
            assertThat(defauts).as("défauts de " + role + " à " + largeur + " px").isEmpty();
        });
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"ADMINISTRATEUR", "SUPER_ADMINISTRATEUR"})
    @DisplayName("l'en-tête du back-office ne déborde plus à la largeur où la recette l'avait constaté")
    void enTeteDuBackOfficeALaLargeurDuDefaut(Role role) {
        navigateur.parcourir("en-tete-" + role, LARGEUR_DU_DEFAUT_CONSTATE, session(role), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin");
            assertThat(debordement(page)).as("débordement de /admin à 657 px").isNull();
        });
    }

    /** Les défauts d'un écran, hors journal de la console, que l'appelant relève lui-même. */
    /**
     * Nom stable d'une capture du back-office, d'un lancement à l'autre : la référence d'un
     * écran semé change à chaque base, ce qui empêcherait de comparer deux lancements. Elle
     * est remplacée par un mot, et deux écrans de même forme sont numérotés dans l'ordre du
     * balayage, qui ne change pas.
     */
    private static String nomDeCapture(String ecran, Map<String, Integer> dejaNommes) {
        String forme = ecran.replaceAll("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", "reference");
        int rang = dejaNommes.merge(forme, 1, Integer::sum);
        return rang == 1 ? forme : forme + "-" + rang;
    }

    private List<String> controler(Page page, String ecran, int largeur, Role role, boolean accessibilite) {
        Response reponse = page.navigate(ecran);
        if (reponse == null || reponse.status() != 200) {
            return List.of("statut " + (reponse == null ? "absent" : reponse.status()));
        }
        return controlerLaPageAffichee(page, ecran, largeur, role, accessibilite);
    }

    /**
     * Les mêmes contrôles sur la page telle qu'elle est affichée, sans y naviguer : la réponse à
     * l'envoi d'un formulaire ne se retrouve pas par son adresse.
     */
    private List<String> controlerLaPageAffichee(Page page, String ecran, int largeur, Role role,
                                                 boolean accessibilite) {
        List<String> constats = new ArrayList<>();
        String deborde = debordement(page);
        if (deborde != null) {
            constats.add(deborde);
        }
        // WCAG 1.4.10 : aucun élément visible ne passe le bord droit, même quand la page ne
        // défile pas (overflow coupé sur un ancêtre, élément en position fixe).
        Object horsCadre = page.evaluate(ELEMENT_HORS_DU_CADRE);
        if (horsCadre != null) {
            constats.add("élément coupé au bord droit : " + horsCadre);
        }
        // Un tabindex positif sort l'élément de l'ordre du document (WCAG 2.4.3).
        int ordreForce = (int) page.evaluate(
                "() => [...document.querySelectorAll('[tabindex]')].filter(e => e.tabIndex > 0).length");
        if (ordreForce > 0) {
            constats.add(ordreForce + " élément(s) avec un tabindex positif");
        }
        // Sous 40em le menu est replié, au-dessus il est déplié : deux mises en page, donc
        // deux passes d'axe-core. 768 px rend la même que 1280 px.
        if (accessibilite && largeur != MOYEN) {
            List<Rule> violations = new ArrayList<>(
                    new AxeBuilder(page).withTags(ETIQUETTES_WCAG).analyze().getViolations());
            violations.addAll(new AxeBuilder(page).withRules(REGLES_EN_PLUS).analyze().getViolations());
            for (Rule violation : violations) {
                String regle = violation.getId() + " (" + violation.getImpact() + ") : " + violation.getHelp();
                if (IMPACTS_BLOQUANTS.contains(violation.getImpact()) || REGLES_EN_PLUS.contains(violation.getId())) {
                    constats.add("accessibilité, " + regle + " " + cibles(violation));
                } else {
                    violationsMineures.computeIfAbsent(regle, cle -> new TreeSet<>())
                            .add(role + ", " + largeur + " px, " + ecran + " " + cibles(violation));
                }
            }
        }
        return constats;
    }

    /**
     * Largeur du document comparée à celle de la fenêtre, ou {@code null} si la page tient.
     * Un tableau large dans un conteneur défilant n'élargit pas le document.
     */
    private static String debordement(Page page) {
        @SuppressWarnings("unchecked")
        Map<String, Object> mesure = (Map<String, Object>) page.evaluate(MESURE_DU_DEBORDEMENT);
        int largeurPage = ((Number) mesure.get("page")).intValue();
        int largeurFenetre = ((Number) mesure.get("fenetre")).intValue();
        if (largeurPage > largeurFenetre) {
            return "débordement horizontal, page de " + largeurPage + " px pour " + largeurFenetre
                    + " px de fenêtre, élément le plus à droite : " + mesure.get("coupable");
        }
        // Une légende de tableau défilant déborde dans son conteneur, sans élargir la page :
        // la mesure du document ne la voit pas, et son texte sortait de l'écran à 320 px.
        Object legende = page.evaluate(LEGENDE_COUPEE);
        if (legende != null) {
            return "légende de tableau coupée par son conteneur défilant : « " + legende + " »";
        }
        // Un numéro de commande, de dossier ou de facture se lit d'un tenant dans un tableau,
        // comme dans un titre : « CMD-2026- / 0006 » passait à la ligne à 320 px.
        Object numero = page.evaluate(NUMERO_COUPE);
        return numero == null ? null : "numéro coupé sur deux lignes dans un tableau : « " + numero + " »";
    }

    private static final String NUMERO_COUPE = """
            () => {
                for (const numero of document.querySelectorAll('td .identifiant, th .identifiant')) {
                    if (numero.getClientRects().length > 1) {
                        return numero.textContent.trim();
                    }
                }
                return null;
            }""";

    private static final String LEGENDE_COUPEE = """
            () => {
                for (const legende of document.querySelectorAll('.defilement caption')) {
                    const conteneur = legende.closest('.defilement').getBoundingClientRect();
                    const cadre = legende.getBoundingClientRect();
                    if (cadre.width > 0 && (cadre.right > conteneur.right + 0.5 || cadre.left < conteneur.left - 0.5)) {
                        return legende.textContent.trim();
                    }
                }
                return null;
            }""";

    /**
     * La mesure, et l'élément dont le bord droit va le plus loin : un échec doit se lire
     * dans le journal de l'intégration continue, où les polices ne sont pas celles du
     * poste et où personne n'a la page sous les yeux. Un élément logé dans un conteneur
     * qui coupe ou fait défiler son contenu n'élargit pas le document : il est écarté.
     * Un élément fixe, ou logé dans un élément fixe, ne l'élargit pas non plus. Un élément
     * en position absolue n'est coupé que par un conteneur placé au-dessus de son bloc
     * conteneur : sans ancêtre positionné, il échappe au défilement et élargit la page,
     * comme le texte masqué de la colonne des actions du panier à 320 px.
     * Parmi les éléments de même bord droit, le plus profond est le plus précis.
     */
    private static final String MESURE_DU_DEBORDEMENT = """
            () => {
                const racine = document.documentElement;
                const contenu = element => {
                    const style = getComputedStyle(element);
                    if (style.position === 'fixed') {
                        return true;
                    }
                    let absolu = style.position === 'absolute';
                    for (let parent = element.parentElement; parent && parent !== document.body; parent = parent.parentElement) {
                        const cadre = getComputedStyle(parent);
                        if (cadre.position === 'fixed') {
                            return true;
                        }
                        if (absolu) {
                            if (cadre.position === 'static') {
                                continue;
                            }
                            absolu = cadre.position === 'absolute';
                        }
                        if (cadre.overflowX !== 'visible') {
                            return true;
                        }
                    }
                    return false;
                };
                let coupable = null;
                let bord = racine.clientWidth;
                for (const element of document.body.querySelectorAll('*')) {
                    const cadre = element.getBoundingClientRect();
                    if (cadre.width > 0 && cadre.right >= bord + (coupable ? 0 : 0.5) && !contenu(element)) {
                        coupable = element;
                        bord = cadre.right;
                    }
                }
                const nom = element => element.tagName.toLowerCase()
                    + (element.id ? '#' + element.id : '')
                    + [...element.classList].map(classe => '.' + classe).join('');
                return {
                    page: racine.scrollWidth,
                    fenetre: racine.clientWidth,
                    coupable: coupable
                        ? nom(coupable) + ' dans ' + nom(coupable.parentElement)
                            + ', large de ' + Math.round(coupable.getBoundingClientRect().width)
                            + ' px, bord droit à ' + Math.round(bord) + ' px, texte « '
                            + coupable.textContent.trim().replace(/\\s+/g, ' ').slice(0, 40) + ' »'
                        : 'aucun élément ne dépasse, marge ou défilement du document',
                };
            }
            """;

    /**
     * Premier élément visible dont le bord droit passe celui de la fenêtre, ou {@code null}.
     * Un élément logé dans un conteneur qui coupe ou fait défiler son contenu est écarté,
     * comme pour la mesure du débordement : il défile dans son conteneur.
     */
    private static final String ELEMENT_HORS_DU_CADRE = """
            () => {
                const bord = document.documentElement.clientWidth + 0.5;
                const contenu = element => {
                    for (let parent = element.parentElement; parent && parent !== document.body; parent = parent.parentElement) {
                        if (getComputedStyle(parent).overflowX !== 'visible') {
                            return true;
                        }
                    }
                    return false;
                };
                for (const element of document.body.querySelectorAll('*')) {
                    const cadre = element.getBoundingClientRect();
                    // checkVisibility écarte aussi le contenu d'un <details> fermé et d'un
                    // tiroir caché, que getBoundingClientRect mesure quand même.
                    if (cadre.width > 0 && cadre.height > 0 && cadre.right > bord
                            && element.checkVisibility({visibilityProperty: true}) && !contenu(element)) {
                        return element.tagName.toLowerCase() + [...element.classList].map(c => '.' + c).join('')
                            + ', bord droit à ' + Math.round(cadre.right) + ' px pour ' + Math.round(bord) + ' px';
                    }
                }
                return null;
            }
            """;

    private static String cibles(Rule violation) {
        return violation.getNodes().stream().map(CheckedNode::getTarget).map(String::valueOf).limit(3).toList()
                .toString();
    }

    // --- 3. clavier --------------------------------------------------------------------

    @Test
    @DisplayName("la première tabulation montre le lien d'évitement, qui mène au contenu")
    void lienDEvitement() {
        navigateur.parcourir("lien-d-evitement", LARGE, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/services");
            page.keyboard().press("Tab");
            Locator lien = page.locator(".lien-evitement");
            attendreLeFocus(lien, "la première tabulation mène au lien d'évitement");
            assertThat(lien.boundingBox().x).as("le lien entre dans la fenêtre quand il a le focus")
                    .isGreaterThanOrEqualTo(0);
            page.keyboard().press("Enter");
            assertThat(page.url()).endsWith("#contenu");
            page.keyboard().press("Tab");
            attendreLeFocus(page.locator("main :focus"),
                    "la tabulation suivante entre dans le contenu, après l'en-tête");
        });
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"ANONYME", "MEMBRE", "ADMINISTRATEUR"})
    @DisplayName("menu replié sous 40em : Entrée le déplie, Échap le referme et rend le focus au bouton")
    void menuRepliableAuClavier(Role role) {
        navigateur.parcourir("menu-" + role, ETROIT, session(role), contexte -> {
            Page page = contexte.newPage();
            page.navigate(role == Role.ADMINISTRATEUR ? "/admin" : "/services");
            Locator bouton = page.locator(".bouton-menu");
            Locator panneau = page.locator("#" + bouton.getAttribute("aria-controls"));
            // Gabarit du site : tiroir de Bootstrap, une fenêtre modale qui piège le focus.
            // Ancien en-tête (écrans pas encore migrés) : panneau à déplier, aria-expanded.
            boolean tiroir = panneau.getAttribute("class").contains("offcanvas");
            assertThat(bouton.isVisible()).as("le bouton est affiché").isTrue();
            if (!tiroir) {
                assertThat(bouton.getAttribute("aria-expanded")).isEqualTo("false");
            }
            assertThat(panneau.isVisible()).as("panneau replié à l'ouverture").isFalse();

            for (int i = 0; i < 20 && !estActif(bouton); i++) {
                page.keyboard().press("Tab");
            }
            attendreLeFocus(bouton, "le bouton s'atteint à la tabulation");
            page.keyboard().press("Enter");
            panneau.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
            if (tiroir) {
                // Bootstrap n'active le piège du focus qu'à la fin de la transition d'ouverture.
                page.locator("#" + bouton.getAttribute("aria-controls") + ".show:not(.showing)").waitFor();
                assertThat(panneau.getAttribute("role")).isEqualTo("dialog");
                assertThat(panneau.getAttribute("aria-modal")).isEqualTo("true");
            } else {
                assertThat(bouton.getAttribute("aria-expanded")).isEqualTo("true");
            }

            page.keyboard().press("Tab");
            attendreLeFocus(panneau.locator(":focus"), "la tabulation suivante entre dans le panneau");
            page.keyboard().press("Escape");
            panneau.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN));
            if (!tiroir) {
                assertThat(bouton.getAttribute("aria-expanded")).isEqualTo("false");
            }
            attendreLeFocus(bouton, "Échap rend le focus au bouton");
        });
    }

    /**
     * Emplacements du gabarit du site (consigne de I3), mesurés sur la page rendue. À
     * 1280 px : enseigne à gauche de la navigation principale, zone utilitaire centrée dans
     * le tiers droit, ses éléments dans l'ordre langue, recherche, compte, panier. À 320 px :
     * chaque entrée du menu s'atteint dans le tiroir, sans sortir de la fenêtre.
     */
    @ParameterizedTest(name = "{0} sur {1}")
    @MethodSource("rolesEtEcransTemoins")
    @DisplayName("emplacements du gabarit du site à 1280 et 320 px")
    void emplacementsDuGabarit(Role role, String ecran) {
        navigateur.parcourir("emplacements-" + role + "-large", LARGE, session(role), contexte -> {
            Page page = contexte.newPage();
            page.navigate(ecran);
            double enseigne = page.locator(".enseigne").boundingBox().x;
            double navigation = page.locator(".navigation-principale").boundingBox().x;
            assertThat(enseigne).as("enseigne à gauche de la navigation").isLessThan(navigation);

            var zone = page.locator(".zone-utilitaire").boundingBox();
            assertThat(zone.x + zone.width / 2).as("zone utilitaire dans le tiers droit").isGreaterThan(LARGE * 2.0 / 3);

            List<String> ordre = new ArrayList<>(List.of(".choix-langue", ".zone-utilitaire a[href='/recherche']"));
            ordre.add(role == Role.ANONYME ? ".zone-utilitaire a[href='/connexion']" : ".zone-utilitaire .dropdown-toggle");
            if (role == Role.ANONYME) {
                ordre.add(".zone-utilitaire a[href='/inscription']");
            }
            if (role == Role.MEMBRE) {
                ordre.add(".lien-panier");
            }
            double precedent = -1;
            for (String selecteur : ordre) {
                double x = page.locator(selecteur).boundingBox().x;
                assertThat(x).as(selecteur + " après l'élément précédent").isGreaterThan(precedent);
                precedent = x;
            }
        });
        navigateur.parcourir("emplacements-" + role + "-etroit", ETROIT, session(role), contexte -> {
            Page page = contexte.newPage();
            page.navigate(ecran);
            page.locator(".bouton-menu").click();
            Locator panneau = page.locator("#menu-principal");
            // Mesures prises tiroir ouvert, transition terminée : pendant le glissement, les
            // entrées sont encore à droite de la fenêtre.
            page.locator("#menu-principal.show:not(.showing)").waitFor();
            Locator liens = panneau.locator(".navigation-principale a, .zone-utilitaire a:not(.dropdown-item), "
                    + ".zone-utilitaire button:not(.dropdown-item)");
            assertThat(liens.count()).isGreaterThan(3);
            dansLaFenetre(liens);
            // Les entrées de « Mon compte » sont dans une liste repliée : ouverte, elles
            // s'affichent dans le tiroir.
            Locator compte = panneau.locator(".dropdown-toggle");
            if (compte.count() > 0) {
                compte.click();
                dansLaFenetre(panneau.locator(".dropdown-item"));
            }
        });
    }

    private static void dansLaFenetre(Locator entrees) {
        for (int i = 0; i < entrees.count(); i++) {
            var cadre = entrees.nth(i).boundingBox();
            assertThat(cadre).as("entrée " + entrees.nth(i).textContent().strip() + " affichée").isNotNull();
            assertThat(cadre.x + cadre.width).as("entrée dans la fenêtre").isLessThanOrEqualTo(ETROIT);
        }
    }

    static Stream<Arguments> rolesEtEcransTemoins() {
        return Stream.of(Role.ANONYME, Role.MEMBRE)
                .flatMap(role -> Stream.of("/", "/services").map(ecran -> Arguments.of(role, ecran)));
    }

    /**
     * Amélioration progressive : sans script, le tiroir ne s'ouvrirait jamais. La feuille
     * déplie alors le menu à toutes les largeurs (media scripting: none) : chaque entrée est
     * affichée, rien ne déborde.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/", "/services"})
    @DisplayName("sans script, à 320 px, le menu est déplié et la page ne déborde pas")
    void sansScript(String ecran) {
        navigateur.parcourir("sans-script", ETROIT, null, false, contexte -> {
            Page page = contexte.newPage();
            page.navigate(ecran);
            assertThat(page.locator(".bouton-menu").isVisible()).as("bouton sans effet, caché").isFalse();
            assertThat(page.locator(".navigation-principale a[href='/catalogue']").isVisible()).isTrue();
            assertThat(page.locator(".zone-utilitaire a[href='/connexion']").isVisible()).isTrue();
            assertThat(debordement(page)).isNull();
        });
    }

    @Test
    @DisplayName("au-dessus de 40em, le menu est déplié et le bouton n'est pas affiché")
    void menuDeplieSurGrandEcran() {
        navigateur.parcourir("menu-deplie", LARGE, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/services");
            Locator bouton = page.locator(".bouton-menu");
            assertThat(bouton.isVisible()).isFalse();
            assertThat(page.locator("#" + bouton.getAttribute("aria-controls")).isVisible()).isTrue();
        });
    }

    static Stream<Arguments> champsDeMotDePasse() {
        return Stream.of(ETROIT, LARGE).flatMap(largeur -> Stream.of(
                Arguments.of(Role.ANONYME, "/connexion", "password", largeur),
                Arguments.of(Role.ANONYME, "/inscription", "motDePasse", largeur),
                Arguments.of(Role.MEMBRE, "/mon-profil/mot-de-passe", "actuel", largeur)));
    }

    /**
     * Bouton « Afficher » des champs de mot de passe, sur le modèle du GOV.UK Design System :
     * il montre la saisie puis la cache, son libellé et son nom accessible suivent, et le
     * champ repasse en type="password" à l'envoi du formulaire. axe-core ne relève aucune
     * violation, de tout niveau, champ masqué comme affiché.
     */
    @ParameterizedTest(name = "{1} à {3} px")
    @MethodSource("champsDeMotDePasse")
    @DisplayName("mot de passe : afficher, masquer, type remis à l'envoi, aucune violation axe")
    void motDePasseAfficheOuMasque(Role role, String ecran, String champ, int largeur) {
        navigateur.parcourir("mot-de-passe-" + champ + "-" + largeur, largeur, session(role), contexte -> {
            Page page = contexte.newPage();
            page.navigate(ecran);
            Locator saisie = page.locator("#" + champ);
            Locator bouton = page.locator(".bouton-mot-de-passe[aria-controls='" + champ + "']");
            assertThat(bouton.isVisible()).as("bouton révélé par le script").isTrue();
            assertThat(bouton.getAttribute("type")).isEqualTo("button");
            assertThat(saisie.getAttribute("type")).isEqualTo("password");
            assertThat(bouton.textContent().strip()).isEqualTo(texte("mot-de-passe.afficher"));
            assertThat(bouton.getAttribute("aria-label")).isEqualTo(texte("mot-de-passe.afficher.aria"));
            assertThat(violationsAxe(page)).as("champ masqué").isEmpty();
            assertThat(bouton.boundingBox().y).as("bouton sur la ligne du champ")
                    .isLessThan(saisie.boundingBox().y + saisie.boundingBox().height);

            saisie.fill("phrase saisie pour le test");
            bouton.click();
            assertThat(saisie.getAttribute("type")).isEqualTo("text");
            assertThat(saisie.inputValue()).isEqualTo("phrase saisie pour le test");
            assertThat(bouton.textContent().strip()).isEqualTo(texte("mot-de-passe.masquer"));
            assertThat(bouton.getAttribute("aria-label")).isEqualTo(texte("mot-de-passe.masquer.aria"));
            assertThat(violationsAxe(page)).as("champ affiché").isEmpty();
            assertThat(debordement(page)).isNull();
            Navigateur.garder(page, "mot-de-passe-affiche" + ecran.replace('/', '-'));

            bouton.click();
            assertThat(saisie.getAttribute("type")).isEqualTo("password");
            assertThat(bouton.textContent().strip()).isEqualTo(texte("mot-de-passe.afficher"));

            // Envoi sans la validation du navigateur, qui arrêterait le formulaire sur un
            // autre champ vide avant l'événement submit. L'écouteur du test, posé après celui
            // de la page, lit le type du champ puis annule l'envoi.
            bouton.click();
            page.evaluate("""
                    id => { const champ = document.getElementById(id);
                            champ.form.addEventListener('submit', e => { window.typeALEnvoi = champ.type; e.preventDefault(); });
                            champ.form.noValidate = true;
                            champ.form.requestSubmit(); }""", champ);
            assertThat(page.evaluate("() => window.typeALEnvoi")).as("type à l'envoi").isEqualTo("password");
            assertThat(bouton.textContent().strip()).isEqualTo(texte("mot-de-passe.afficher"));
        });
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/connexion", "/inscription"})
    @DisplayName("sans script, le champ de mot de passe reste ordinaire et aucun bouton n'est affiché")
    void motDePasseSansScript(String ecran) {
        navigateur.parcourir("mot-de-passe-sans-script", ETROIT, null, false, contexte -> {
            Page page = contexte.newPage();
            page.navigate(ecran);
            Locator boutons = page.locator(".bouton-mot-de-passe");
            assertThat(boutons.count()).isEqualTo(page.locator("input[type=password]").count()).isPositive();
            for (int i = 0; i < boutons.count(); i++) {
                assertThat(boutons.nth(i).isVisible()).isFalse();
            }
            assertThat(debordement(page)).isNull();
        });
    }

    private static List<String> violationsAxe(Page page) {
        return new AxeBuilder(page).withTags(ETIQUETTES_WCAG).analyze().getViolations().stream()
                .map(violation -> violation.getId() + " " + cibles(violation)).toList();
    }

    /**
     * Heures des prochains créneaux de l'accueil : chacune est un lien souligné, sans
     * apparence de bouton, de 24 px de haut au moins. Un visiteur passe par la connexion et
     * revient au formulaire avec la prestation, le jour et l'heure cochés : il confirme
     * l'heure en envoyant le formulaire, rien n'est réservé par le lien.
     */
    @Test
    @DisplayName("créneaux de l'accueil : chaque heure mène, après connexion, au formulaire prérempli")
    void heuresDeLAccueilVersLeFormulaire() {
        navigateur.parcourir("heures-accueil", LARGE, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/");
            Locator heures = page.locator(".carte-creneaux__heures li a");
            assertThat(heures.count()).as("créneaux semés").isGreaterThan(0);
            Locator heure = heures.first();
            @SuppressWarnings("unchecked")
            Map<String, Object> style = (Map<String, Object>) heure.evaluate("""
                    e => { const s = getComputedStyle(e);
                           return {fond: s.backgroundColor, bordure: s.borderTopWidth, souligne: s.textDecorationLine}; }""");
            assertThat(style.get("fond")).isEqualTo("rgba(0, 0, 0, 0)");
            assertThat(style.get("bordure")).isEqualTo("0px");
            assertThat(style.get("souligne")).isEqualTo("underline");
            assertThat(heure.boundingBox().height).as("hauteur du lien").isGreaterThanOrEqualTo(24.0);
            String texte = heure.textContent().strip();
            assertThat(heure.getAttribute("aria-label")).as("le nom accessible contient l'heure affichée")
                    .contains(texte);
            String adresse = heure.getAttribute("href");
            assertThat(adresse).contains("prestation=").contains("jour=")
                    .containsAnyOf("heure=" + texte, "heure=" + texte.replace(":", "%3A"));

            heure.click();
            page.waitForURL("**/connexion");
            page.locator("#email").fill(comptes.get(Role.MEMBRE).getEmail());
            page.locator("#password").fill(MOT_DE_PASSE);
            page.locator("#password").press("Enter");
            page.waitForURL("**/mes-rendez-vous/nouveau?**");
            assertThat(page.url()).as("retour au formulaire prérempli").contains(adresse.substring(adresse.indexOf('?')));
            Locator cochee = page.locator("input[name=debut]:checked");
            assertThat(cochee.count()).as("heure cochée").isEqualTo(1);
            assertThat(page.locator("label.creneau:has(input[name=debut]:checked) span").textContent())
                    .startsWith(texte);
            assertThat(page.locator("input[name=prestations]:checked").count()).as("prestation cochée").isEqualTo(1);
            String jour = adresse.replaceAll(".*jour=([0-9-]{10}).*", "$1");
            assertThat(page.locator("input[name=date]:checked").getAttribute("value")).isEqualTo(jour);
            assertThat(page.url()).as("rien n'est réservé par le lien").contains("/nouveau");
        });
    }

    /**
     * « Mon compte » ouvre sur ce qui attend le membre : le prochain rendez-vous demandé ou
     * confirmé et son dossier encore ouvert à l'atelier, avant les cartes, chacun vers sa
     * page. Un administrateur, qui n'a ni l'un ni l'autre, n'a pas de bloc vide.
     */
    @Test
    @DisplayName("« Mon compte » : bloc « À venir » en tête, rendez-vous et dossier ouvert, absent sans objet")
    void aVenirDansMonCompte() {
        Vehicule voiture = vehicules.save(new Vehicule(comptes.get(Role.MEMBRE), "1-NAV-011", "Renault", "Clio",
                Motorisation.ESSENCE));
        jdbc.update("INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva) "
                + "VALUES ('INT-NAV-0011', ?, 'PLANIFIEE', 120.00)", voiture.getId());
        UUID prochain = rdvService.rendezVousDuMembre(comptes.get(Role.MEMBRE).getEmail()).aVenir().getFirst()
                .reference();
        for (int largeur : List.of(ETROIT, LARGE)) {
            navigateur.parcourir("a-venir-" + largeur, largeur, session(Role.MEMBRE), contexte -> {
                Page page = contexte.newPage();
                page.navigate("/mon-compte");
                Locator bloc = page.locator("section.a-venir");
                PlaywrightAssertions.assertThat(bloc).isVisible();
                assertThat(page.evaluate("""
                        () => !!(document.querySelector('section.a-venir')
                            .compareDocumentPosition(document.querySelector('.grille-compte'))
                            & Node.DOCUMENT_POSITION_FOLLOWING)""")).as("bloc avant les cartes").isEqualTo(true);
                assertThat(bloc.locator("a").first().getAttribute("href")).isEqualTo("/mes-rendez-vous/" + prochain);
                String dossier = bloc.locator("a[href^='/mes-interventions/']").getAttribute("href")
                        .substring("/mes-interventions/".length());
                assertThat(jdbc.queryForObject("SELECT statut FROM intervention WHERE reference = ?::uuid",
                        String.class, dossier)).isNotIn("TERMINEE", "ANNULEE");
                assertThat(controlerLaPageAffichee(page, "/mon-compte", largeur, Role.MEMBRE, true)).isEmpty();
                Navigateur.garder(page, "mon-compte-a-venir");
            });
        }
        navigateur.parcourir("a-venir-administrateur", LARGE, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/mon-compte");
            assertThat(page.locator("section.a-venir").count()).isZero();
        });
    }

    /** Familles d'états du badge de statut, comme _statut.scss les colore. */
    private static final Map<String, String> FAMILLES_DE_STATUT = Map.ofEntries(
            Map.entry("EN_ATTENTE", "attente"), Map.entry("EN_ATTENTE_PAIEMENT", "attente"),
            Map.entry("ATTENTE", "attente"), Map.entry("ATTENTE_VALIDATION_MEMBRE", "attente"),
            Map.entry("SUSPENDUE", "attente"),
            Map.entry("CONFIRME", "actif"), Map.entry("PLANIFIEE", "actif"), Map.entry("EN_COURS", "actif"),
            Map.entry("PAYEE", "actif"),
            Map.entry("HONORE", "fait"), Map.entry("TERMINEE", "fait"));

    /**
     * Formulaire de rendez-vous envoyé incomplet : le titre commence par « Erreur : » et le
     * résumé des erreurs a le focus, d'où Tab mène à son premier lien.
     */
    @Test
    @DisplayName("formulaire en faute : titre « Erreur : », focus sur le résumé des erreurs")
    void resumeDesErreursAuFocus() {
        navigateur.parcourir("resume-erreurs", ETROIT, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/mes-rendez-vous/nouveau");
            assertThat(page.title()).doesNotStartWith("Erreur");
            page.evaluate("""
                    () => { const f = document.querySelector("form[action$='/mes-rendez-vous/nouveau']");
                            f.noValidate = true; f.requestSubmit(); }""");
            page.waitForLoadState();
            page.locator(".resume-erreurs").waitFor();
            assertThat(page.title()).startsWith(texte("titre.erreur") + " ");
            attendreLeFocus(page.locator(".resume-erreurs"), "le résumé des erreurs a le focus");
            page.keyboard().press("Tab");
            assertThat((boolean) page.evaluate("() => document.activeElement.closest('.resume-erreurs') !== null"))
                    .as("Tab mène au premier lien du résumé").isTrue();
            Navigateur.garder(page, "resume-des-erreurs");
        });
    }

    /**
     * Un seul badge de statut : sur les cartes de « Mes rendez-vous », toujours sous la date,
     * à gauche, et une même couleur par famille d'états, au site comme au back-office
     * (rendez-vous, interventions, commandes).
     */
    @Test
    @DisplayName("badge de statut : sous la date sur les cartes, une couleur par famille au site et au back-office")
    void badgesDeStatut() {
        Map<String, Set<String>> fondsParStatut = new TreeMap<>();
        navigateur.parcourir("badges-membre", ETROIT, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/mes-rendez-vous");
            Locator cartes = page.locator("li.carte-rdv:has(.carte-rdv__quand)");
            assertThat(cartes.count()).as("rendez-vous semés").isPositive();
            for (int i = 0; i < cartes.count(); i++) {
                var date = cartes.nth(i).locator(".carte-rdv__quand").boundingBox();
                var badge = cartes.nth(i).locator(".badge-statut").boundingBox();
                assertThat(badge.y).as("badge sous la date").isGreaterThanOrEqualTo(date.y + date.height - 0.5);
                assertThat(badge.x).as("badge à gauche, sous la date").isCloseTo(date.x, within(1.0));
            }
            releverLesFonds(page, fondsParStatut);
            Navigateur.garder(page, "badges-mes-rendez-vous", ETROIT, LARGE);
        });
        navigateur.parcourir("badges-garage", LARGE, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            // La liste des rendez-vous ne montre que ceux à traiter : selon le jour, elle peut
            // n'en avoir aucun. Les badges sont comptés sur les trois écrans ensemble.
            int badges = 0;
            for (String ecran : List.of("/admin/rendez-vous", "/admin/interventions", "/admin/commandes")) {
                page.navigate(ecran);
                badges += page.locator(".badge-statut").count();
                releverLesFonds(page, fondsParStatut);
                Navigateur.garder(page, "badges" + ecran.replace('/', '-'));
            }
            assertThat(badges).as("badges du back-office").isPositive();
        });
        Map<String, Set<String>> fondsParFamille = new TreeMap<>();
        fondsParStatut.forEach((statut, fonds) -> fondsParFamille
                .computeIfAbsent(FAMILLES_DE_STATUT.getOrDefault(statut, "clos"), famille -> new TreeSet<>())
                .addAll(fonds));
        assertThat(fondsParFamille).as("statuts relevés : " + fondsParStatut).hasSizeGreaterThan(1)
                .allSatisfy((famille, fonds) -> assertThat(fonds).as("fond de la famille " + famille).hasSize(1));
        assertThat(fondsParFamille.values().stream().flatMap(Set::stream).distinct().count())
                .as("une couleur par famille").isEqualTo(fondsParFamille.size());
    }

    private static void releverLesFonds(Page page, Map<String, Set<String>> fondsParStatut) {
        @SuppressWarnings("unchecked")
        List<List<String>> badges = (List<List<String>>) page.evaluate("""
                () => [...document.querySelectorAll('.badge-statut')]
                        .map(b => [b.dataset.statut, getComputedStyle(b).backgroundColor])""");
        badges.forEach(b -> fondsParStatut.computeIfAbsent(b.get(0), statut -> new TreeSet<>()).add(b.get(1)));
    }

    /**
     * « Nos tarifs » de l'accueil, à 768, 992 et 1280 px : la dernière ligne de cartes va
     * jusqu'au bord droit de la grille, aucune case ne reste vide. Les titres h1 et h2 sont
     * équilibrés, et le cercle des étapes du suivi a une bordure gris 500 (#6B7280).
     */
    @Test
    @DisplayName("grille des tarifs sans case vide, titres équilibrés, étapes du suivi en #6B7280")
    void grilleDesTarifsSansCaseVide() {
        for (int largeur : List.of(MOYEN, 992, LARGE)) {
            navigateur.parcourir("grille-tarifs-" + largeur, largeur, null, contexte -> {
                Page page = contexte.newPage();
                page.navigate("/");
                @SuppressWarnings("unchecked")
                Map<String, Object> grille = (Map<String, Object>) page.evaluate("""
                        () => { const g = document.querySelector('.grille-tarifs');
                                const cartes = [...g.children].map(c => c.getBoundingClientRect());
                                const basMax = Math.max(...cartes.map(c => c.top));
                                const derniere = cartes.filter(c => Math.abs(c.top - basMax) < 1);
                                return {nombre: cartes.length,
                                        droite: g.getBoundingClientRect().right,
                                        finDeLigne: Math.max(...derniere.map(c => c.right))}; }""");
                assertThat(((Number) grille.get("nombre")).intValue()).as("prestations montrées").isPositive();
                assertThat(((Number) grille.get("finDeLigne")).doubleValue()).as("dernière ligne à %d px", largeur)
                        .isCloseTo(((Number) grille.get("droite")).doubleValue(), within(1.0));
                assertThat((String) page.evaluate("""
                        () => { const s = getComputedStyle(document.querySelector('h1'));
                                return s.textWrapStyle || s.textWrap; }""")).contains("balance");
                Navigateur.garder(page, "grille-des-tarifs");
            });
        }
        UUID dossier = jdbc.queryForObject("""
                SELECT i.reference FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
                JOIN utilisateur u ON u.id = v.membre_id WHERE u.email = ? LIMIT 1""", UUID.class,
                comptes.get(Role.MEMBRE).getEmail());
        navigateur.parcourir("etapes-suivi", LARGE, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/mes-interventions/" + dossier);
            Object bordure = page.locator(".etapes-suivi__etape").last()
                    .evaluate("e => getComputedStyle(e, '::before').borderTopColor");
            assertThat(bordure).isEqualTo("rgb(107, 114, 128)");
        });
    }

    /**
     * Listes des interventions et des demandes de rendez-vous du back-office en tableau, à 320
     * et 1280 px : une ligne par élément, son lien de détail ou ses actions au bout de la
     * ligne. Le tableau défile dans son conteneur, la page ne déborde pas, axe-core ne relève
     * aucune violation bloquante.
     */
    @Test
    @DisplayName("back-office : interventions et rendez-vous en tableau, une ligne par élément, 320 et 1280 px")
    void listesDuBackOfficeEnTableau() {
        for (int largeur : List.of(ETROIT, LARGE)) {
            navigateur.parcourir("listes-tableau-" + largeur, largeur, session(Role.ADMINISTRATEUR), contexte -> {
                Page page = contexte.newPage();
                page.navigate("/admin/interventions");
                Locator lignes = page.locator("#contenu table tbody tr");
                assertThat(lignes.count()).as("interventions semées").isPositive();
                for (int i = 0; i < lignes.count(); i++) {
                    assertThat(lignes.nth(i).locator("a[href^='/admin/interventions/']").count())
                            .as("numéro et détail de la ligne %d", i).isEqualTo(2);
                    assertThat(lignes.nth(i).locator(".badge-statut").count()).isEqualTo(1);
                }
                assertThat(controlerLaPageAffichee(page, "/admin/interventions", largeur, Role.ADMINISTRATEUR, true))
                        .as("interventions à %d px", largeur).isEmpty();
                Navigateur.garder(page, "liste-interventions");

                page.navigate("/admin/rendez-vous");
                assertThat(page.locator("#contenu .grille-articles").count()).as("plus de cartes").isZero();
                for (Locator ligne : page.locator("#contenu table tbody tr").all()) {
                    assertThat(ligne.locator("a[href^='/admin/rendez-vous/']").count()).as("lien du numéro")
                            .isGreaterThanOrEqualTo(1);
                }
                assertThat(controlerLaPageAffichee(page, "/admin/rendez-vous", largeur, Role.ADMINISTRATEUR, true))
                        .as("rendez-vous à %d px", largeur).isEmpty();
                Navigateur.garder(page, "liste-rendez-vous");
            });
        }
    }

    /**
     * L'engagement de l'accueil sur les travaux ajoutés dit la règle de RM-15 telle qu'elle est :
     * au-delà de 10 % du devis initial, rien sans l'accord du client. En français, en
     * néerlandais et en anglais, à 320 et 1280 px, la carte le dit en entier sans faire
     * déborder la page.
     */
    @ParameterizedTest(name = "{0} à {1} px")
    @MethodSource("languesEtLargeursDeLAccord")
    @DisplayName("accueil : l'engagement sur les travaux ajoutés cite le seuil de 10 %, sans débordement")
    void engagementDeLAccordAuSeuil(String langue, int largeur) {
        navigateur.parcourir("accord-" + langue + "-" + largeur, largeur, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/?lang=" + langue);
            String attendu = messages.getMessage("accueil.garantie.accord.texte", null, Locale.forLanguageTag(langue));
            Locator carte = page.locator(".accueil-garanties__liste li", new Page.LocatorOptions().setHasText(attendu));
            PlaywrightAssertions.assertThat(carte).isVisible();
            assertThat(attendu).contains("10");
            assertThat(page.locator(".accueil-ouverture__accroche").textContent()).contains("10");
            if (!"en".equals(langue)) {
                // Espace insécable : « 10 % » ne se coupe pas en fin de ligne. L'anglais écrit « 10% ».
                assertThat(attendu).contains("10\u00A0%");
                assertThat(page.locator(".accueil-ouverture__accroche").textContent()).contains("10\u00A0%");
            }
            assertThat(debordement(page)).as("accueil en %s à %d px", langue, largeur).isNull();
            Navigateur.garder(page, "accueil-accord-" + langue);
        });
    }

    static Stream<Arguments> languesEtLargeursDeLAccord() {
        return Stream.of("fr", "nl", "en").flatMap(langue ->
                Stream.of(ETROIT, LARGE).map(largeur -> Arguments.of(langue, largeur)));
    }

    /**
     * Les heures d'un jour se rangent en lignes égales : quatre sur une ligne, deux plus
     * deux, ou une par ligne quand deux ne tiennent pas (texte à 200 % à 320 px), jamais
     * trois plus une, et sans sortir de la carte. Sous Linux, Inter arrondie au pixel
     * faisait passer la quatrième heure seule à la ligne à 320 px. La mesure attend les
     * polices, puis se refait sans Inter (police de secours) et avec le texte à 200 %
     * (WCAG 1.4.4).
     */
    @ParameterizedTest(name = "{0} à {1} px")
    @MethodSource("policesEtLargeursDesHeures")
    @DisplayName("créneaux de l'accueil : aucune heure seule sur sa ligne")
    void heuresSansOrphelin(String cas, int largeur) {
        navigateur.parcourir("heures-orphelines-" + cas + "-" + largeur, largeur, null, contexte -> {
            if (SANS_INTER.equals(cas)) {
                contexte.route("**/*.woff2", Route::abort);
            }
            Page page = contexte.newPage();
            page.navigate("/");
            if (TEXTE_DOUBLE.equals(cas)) {
                // Par le CSSOM : la politique de sécurité du site (style-src 'self') refuse une
                // balise de style ajoutée à la page.
                page.evaluate("() => document.documentElement.style.setProperty('font-size', '200%', 'important')");
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> jours = (List<Map<String, Object>>) page.evaluate("""
                    async () => {
                        await document.fonts.ready;
                        return [...document.querySelectorAll('.carte-creneaux__heures')].map(jour => {
                            const hauts = [...jour.children].map(h => Math.round(h.getBoundingClientRect().top));
                            const carte = jour.closest('.carte-creneaux').getBoundingClientRect();
                            const droite = Math.max(...[...jour.children].map(h => h.getBoundingClientRect().right));
                            return {
                                lignes: [...new Set(hauts)].map(haut => hauts.filter(h => h === haut).length),
                                dansLaCarte: droite <= carte.right
                            };
                        });
                    }""");
            assertThat(jours).isNotEmpty().allSatisfy(jour -> {
                List<?> lignes = (List<?>) jour.get("lignes");
                assertThat(lignes.stream().map(n -> ((Number) n).intValue()).distinct().count())
                        .as("heures par ligne %s", lignes).isEqualTo(1);
                assertThat(jour.get("dansLaCarte")).as("heures dans la carte, lignes %s", lignes).isEqualTo(true);
            });
            Navigateur.garder(page, "accueil-heures-" + cas);
        });
    }

    static Stream<Arguments> policesEtLargeursDesHeures() {
        return Stream.of("Inter", SANS_INTER, TEXTE_DOUBLE).flatMap(cas ->
                Stream.of(ETROIT, LARGE).map(largeur -> Arguments.of(cas, largeur)));
    }

    /**
     * Les libellés néerlandais sont plus longs : les écrans du gabarit du site, en
     * néerlandais à 320 px, ne débordent pas (un mot composé dans un titre faisait défiler
     * la page de quatre pixels).
     */
    @Test
    @DisplayName("en néerlandais à 320 px, aucun écran du gabarit du site ne déborde")
    void neerlandaisSurTelephone() {
        navigateur.parcourir("neerlandais-320", ETROIT, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/?lang=nl");
            List<String> defauts = new ArrayList<>();
            for (String ecran : List.of("/", "/services", "/pieces", "/accessoires", "/entretien")) {
                page.navigate(ecran);
                String deborde = debordement(page);
                if (deborde != null) {
                    defauts.add(ecran + " : " + deborde);
                }
            }
            assertThat(defauts).isEmpty();
        });
    }

    /** Pages légales, texte archivé de la version en vigueur et contact. */
    private static final List<String> PAGES_LEGALES = List.of("/cgv", "/documents/cgv/CGV-2026-05",
            "/confidentialite", "/mentions-legales", "/garantie-legale", "/contact");

    static Stream<Arguments> languesEtLargeurs() {
        return Stream.of("fr", "nl", "en").flatMap(langue ->
                Stream.of(ETROIT, LARGE).map(largeur -> Arguments.of(langue, largeur)));
    }

    /**
     * Les pages légales et le contact, dans les trois langues, au téléphone et sur un écran
     * de bureau : aucune ne déborde, et aucun mot d'un titre ne se coupe, identifiant
     * compris. Le texte archivé néerlandais et anglais débordait à 320 px, et son titre
     * coupait « CGV-2026-05 » à son tiret à 1280 px et « verkoopvoorwaarden » avant son
     * « n » à 320 px.
     */
    @ParameterizedTest(name = "{0} à {1} px")
    @MethodSource("languesEtLargeurs")
    @DisplayName("pages légales et contact : ni débordement, ni mot coupé dans un titre")
    void pagesLegalesSansMotCoupe(String langue, int largeur) {
        navigateur.parcourir("pages-legales-" + langue + "-" + largeur, largeur, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/?lang=" + langue);
            List<String> defauts = new ArrayList<>();
            for (String ecran : PAGES_LEGALES) {
                page.navigate(ecran);
                Navigateur.garder(page, "legal-" + langue + ecran);
                String deborde = debordement(page);
                if (deborde != null) {
                    defauts.add(ecran + " : " + deborde);
                }
                Object motCoupe = page.evaluate(MOT_COUPE_DANS_UN_TITRE);
                if (motCoupe != null) {
                    defauts.add(ecran + " : mot coupé dans un titre : « " + motCoupe + " »");
                }
            }
            assertThat(defauts).isEmpty();
        });
    }

    /**
     * Les heures d'ouverture au téléphone, dans les trois langues : une plage « 08:00 -
     * 12:00 » se lit d'un tenant, la ligne ne se coupe qu'entre deux plages. Sur la page de
     * contact, « 13:00 - » restait au bout d'une ligne et « 18:00 » passait à la suivante.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"fr", "nl", "en"})
    @DisplayName("heures d'ouverture à 320 px : aucune plage coupée sur deux lignes")
    void plagesHorairesEntieres(String langue) {
        navigateur.parcourir("plages-horaires-" + langue, ETROIT, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/?lang=" + langue);
            List<String> defauts = new ArrayList<>();
            for (String ecran : List.of("/", "/contact")) {
                page.navigate(ecran);
                Navigateur.garder(page, "horaires-" + langue + ecran);
                Object coupee = page.evaluate(PLAGE_HORAIRE_COUPEE);
                if (coupee != null) {
                    defauts.add(ecran + " : plage coupée sur deux lignes : « " + coupee + " »");
                }
            }
            assertThat(defauts).isEmpty();
        });
    }

    private static final String PLAGE_HORAIRE_COUPEE = """
            () => {
                const parcours = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
                for (let noeud = parcours.nextNode(); noeud; noeud = parcours.nextNode()) {
                    for (const plage of noeud.textContent.matchAll(/\\d\\d:\\d\\d\\s*-\\s*\\d\\d:\\d\\d/g)) {
                        const etendue = document.createRange();
                        etendue.setStart(noeud, plage.index);
                        etendue.setEnd(noeud, plage.index + plage[0].length);
                        const lignes = new Set([...etendue.getClientRects()]
                                .filter(r => r.width > 0).map(r => Math.round(r.top)));
                        if (lignes.size > 1) {
                            return plage[0];
                        }
                    }
                }
                return null;
            }""";

    /**
     * Un mot d'un titre dont le texte occupe plus d'une ligne. Un mot est une suite sans
     * espace : un identifiant coupé à son tiret y compte comme un mot coupé.
     */
    private static final String MOT_COUPE_DANS_UN_TITRE = """
            () => {
                for (const titre of document.querySelectorAll('main h1, main h2, main h3')) {
                    const parcours = document.createTreeWalker(titre, NodeFilter.SHOW_TEXT);
                    for (let noeud = parcours.nextNode(); noeud; noeud = parcours.nextNode()) {
                        for (const mot of noeud.textContent.matchAll(/\\S+/g)) {
                            const plage = document.createRange();
                            plage.setStart(noeud, mot.index);
                            plage.setEnd(noeud, mot.index + mot[0].length);
                            if (plage.getClientRects().length > 1) {
                                return mot[0];
                            }
                        }
                    }
                }
                return null;
            }""";

    /**
     * Bandeau des cookies sur un petit téléphone (320 x 720) : au plus un tiers de l'écran,
     * et les trois choix de même taille, refuser aussi simple qu'accepter (APD, check-list
     * cookies).
     */
    @Test
    @DisplayName("bandeau des cookies à 320 px : un tiers de l'écran au plus, trois boutons égaux")
    void bandeauDesCookiesSurTelephone() {
        navigateur.parcourir("bandeau-cookies", ETROIT, null, contexte -> {
            Page page = contexte.newPage();
            page.setViewportSize(ETROIT, 720);
            page.navigate("/");
            var bandeau = page.locator(".bandeau-cookies").boundingBox();
            assertThat(bandeau.height).as("hauteur du bandeau").isLessThanOrEqualTo(720 / 3.0);
            Locator boutons = page.locator(".bandeau-cookies__actions > button.btn-cookies, .bandeau-cookies__actions summary.btn-cookies");
            assertThat(boutons.count()).isEqualTo(3);
            var premier = boutons.nth(0).boundingBox();
            for (int i = 1; i < 3; i++) {
                var autre = boutons.nth(i).boundingBox();
                assertThat(autre.width).as("même largeur").isCloseTo(premier.width, within(1.0));
                assertThat(autre.height).as("même hauteur").isCloseTo(premier.height, within(1.0));
            }
        });
    }

    /**
     * Panneau « Personnaliser » des cookies ouvert sur un téléphone de 320 x 640 px, la page en
     * haut puis le panneau défilé jusqu'au bout : son bord haut reste sous la mention de
     * démonstration, et rien d'autre n'est dessiné sur sa première ligne. À 60 % de la
     * fenêtre, il montait sous la mention, qui en cachait le premier titre (relevé du 12/12).
     */
    @Test
    @DisplayName("cookies à 320 x 640 px : le panneau ouvert reste sous la mention de démonstration")
    void panneauDesCookiesSousLaMention() {
        navigateur.parcourir("panneau-cookies", ETROIT, null, contexte -> {
            Page page = contexte.newPage();
            page.setViewportSize(ETROIT, 640);
            page.navigate("/contact");
            page.locator(".cookies-personnalisation > summary").click();
            Locator panneau = page.locator(".cookies-personnalisation__panneau");
            panneau.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
            var mention = page.locator(".mention-demonstration").boundingBox();
            for (String etat : List.of("ouvert", "defile")) {
                if (etat.equals("defile")) {
                    panneau.evaluate("p => { p.scrollTop = p.scrollHeight; }");
                }
                var cadre = panneau.boundingBox();
                assertThat(cadre.y).as("bord haut du panneau " + etat + ", sous la mention").isGreaterThanOrEqualTo(mention.y + mention.height);
                Object dessus = page.evaluate("([x, y]) => { const p = document.querySelector('.cookies-personnalisation__panneau');"
                        + " const e = document.elementFromPoint(x, y); return !!e && p.contains(e); }",
                        List.of(ETROIT / 2, cadre.y + 2));
                assertThat(dessus).as("première ligne du panneau " + etat + " visible").isEqualTo(true);
                String dossier = System.getProperty(Navigateur.PROPRIETE_CAPTURES);
                if (dossier != null && !dossier.isBlank()) {
                    page.screenshot(new Page.ScreenshotOptions()
                            .setPath(Path.of(dossier, "point-10-panneau-cookies-" + etat + "-320.png")));
                }
            }
        });
    }

    /**
     * Pied du back-office : sur une page courte, il touche le bas de la fenêtre au lieu de
     * laisser une bande blanche sous lui, la barre latérale descendant jusqu'en bas. Sur une
     * page longue, il suit le contenu, comme avant.
     */
    @ParameterizedTest(name = "{0} px")
    @ValueSource(ints = {ETROIT, LARGE})
    @DisplayName("back-office : pied en bas de la fenêtre sur une page courte, après le contenu sur une page longue")
    void piedDuBackOfficeEnBas(int largeur) {
        navigateur.parcourir("pied-back-office-" + largeur, largeur, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            for (String ecran : List.of("/admin/planning/postes", "/admin/planning/plages",
                    "/admin/planning/parametres", "/admin/planning/indisponibilites", "/admin/interventions")) {
                page.navigate(ecran);
                double fenetre = page.viewportSize().height;
                double documentEntier = ((Number) page.evaluate(
                        "() => document.documentElement.scrollHeight")).doubleValue();
                var pied = page.locator("footer.pied").boundingBox();
                var contenu = page.locator("main").boundingBox();
                assertThat(documentEntier).as("%s : page au moins haute comme la fenêtre", ecran)
                        .isGreaterThanOrEqualTo(fenetre - 1);
                assertThat(pied.y + pied.height).as("%s : pied au bas de la page", ecran)
                        .isCloseTo(documentEntier, within(1.0));
                assertThat(pied.y).as("%s : pied après le contenu", ecran)
                        .isGreaterThanOrEqualTo(contenu.y + contenu.height - 1);
                if (documentEntier > fenetre + 1) {
                    assertThat(pied.y).as("%s : page longue, pied collé au contenu", ecran)
                            .isCloseTo(contenu.y + contenu.height, within(1.0));
                }
                assertThat(contenu.width).as("%s : contenu sur toute sa largeur", ecran)
                        .isGreaterThan(largeur == LARGE ? 900.0 : 300.0);
                assertThat(debordement(page)).as("%s à %d px", ecran, largeur).isNull();
            }
            page.navigate("/admin/planning/postes");
            Navigateur.garder(page, "pied-back-office-postes");
        });
    }

    /**
     * Back-office conforme à la Charte graphique (§6.4) : à 1280 px, barre latérale verticale
     * fixée à gauche, qui reste en place au défilement, le contenu à sa droite, l'entrée
     * active marquée. À 320 px, la barre devient un tiroir de Bootstrap qui s'ouvre par le
     * bouton « Menu » et mène à ses pages. « Comptes du back-office » au seul super-administrateur.
     */
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Role.class, names = {"ADMINISTRATEUR", "SUPER_ADMINISTRATEUR"})
    @DisplayName("back-office : barre latérale à 1280 px, tiroir à 320 px, sections selon le rôle")
    void barreLateraleDuBackOffice(Role role) {
        String comptes = ".menu-back-office a[href='/admin/comptes/administrateurs']";
        navigateur.parcourir("barre-laterale-" + role, LARGE, session(role), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin/interventions");
            Locator barre = page.locator("header.entete-back-office");
            var cadre = barre.boundingBox();
            assertThat(cadre.x).as("barre à gauche").isCloseTo(0.0, within(0.5));
            assertThat(cadre.height).as("barre sur toute la hauteur").isCloseTo(900.0, within(1.0));
            assertThat(cadre.width).as("barre étroite").isLessThan(300.0);
            assertThat(page.locator(".bouton-menu").isVisible()).as("pas de bouton à 1280 px").isFalse();
            var contenu = page.locator("main").boundingBox();
            assertThat(contenu.x).as("contenu à droite de la barre").isGreaterThanOrEqualTo(cadre.x + cadre.width);
            PlaywrightAssertions.assertThat(page.locator(".menu-back-office a[aria-current=page]"))
                    .hasAttribute("href", "/admin/interventions");
            assertThat(page.locator(comptes).count()).as("comptes du back-office, " + role)
                    .isEqualTo(role == Role.SUPER_ADMINISTRATEUR ? 1 : 0);
            page.evaluate("() => window.scrollTo(0, document.body.scrollHeight)");
            assertThat(barre.boundingBox().y).as("barre en place après défilement").isCloseTo(0.0, within(0.5));
            assertThat(controlerLaPageAffichee(page, "/admin/interventions", LARGE, role, true))
                    .as("back-office à 1280 px").isEmpty();
            page.evaluate("() => window.scrollTo(0, 0)");
            Navigateur.garder(page, "point-13-back-office-" + role);

            // La barre défile seule quand la fenêtre est trop basse : son bas reste atteignable,
            // « Comptes du back-office » compris pour le super-administrateur.
            barre.evaluate("b => { b.scrollTop = b.scrollHeight; }");
            PlaywrightAssertions.assertThat(barre.locator(".menu-compte a[href='/mon-compte']")).isInViewport();
            // Le bandeau des cookies, en attente de réponse, ne recouvre pas le dernier lien.
            Locator dernier = barre.locator(".selecteur-langue a").last();
            var cadreDernier = dernier.boundingBox();
            Object atteint = page.evaluate("([x, y]) => { const e = document.elementFromPoint(x, y);"
                    + " return !!e && !!e.closest('header.entete-back-office'); }",
                    List.of(cadreDernier.x + cadreDernier.width / 2, cadreDernier.y + cadreDernier.height / 2));
            assertThat(atteint).as("dernier lien de la barre visible au-dessus du bandeau des cookies").isEqualTo(true);
            if (role == Role.SUPER_ADMINISTRATEUR) {
                PlaywrightAssertions.assertThat(barre.locator(comptes)).isInViewport();
                PlaywrightAssertions.assertThat(barre.locator(comptes)).hasText(texte("admin.nav.administrateurs"));
            }
            String dossier = System.getProperty(Navigateur.PROPRIETE_CAPTURES);
            if (dossier != null && !dossier.isBlank()) {
                page.screenshot(new Page.ScreenshotOptions().setPath(Path.of(dossier,
                        "point-13-barre-defilee-" + Navigateur.nomDeFichier(role.name()) + "-1280.png")));
            }
        });
        navigateur.parcourir("tiroir-back-office-" + role, ETROIT, session(role), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin/interventions");
            Locator tiroir = page.locator("#panneau-back-office");
            assertThat(tiroir.isVisible()).as("tiroir fermé à l'ouverture").isFalse();
            assertThat(controlerLaPageAffichee(page, "/admin/interventions", ETROIT, role, true))
                    .as("back-office à 320 px").isEmpty();
            Navigateur.garder(page, "point-13-back-office-" + role);
            page.locator(".bouton-menu").click();
            page.locator("#panneau-back-office.show:not(.showing)").waitFor();
            assertThat(tiroir.getAttribute("role")).isEqualTo("dialog");
            // Fermeture : le bouton du site public, une croix nommée pour le lecteur d'écran,
            // à droite du titre et sans le toucher.
            Locator fermer = tiroir.locator(".offcanvas-header .btn-close");
            PlaywrightAssertions.assertThat(fermer).hasAttribute("aria-label", texte("nav.menu.fermer"));
            var croix = fermer.boundingBox();
            var titre = tiroir.locator(".offcanvas-title").boundingBox();
            assertThat(croix.x).as("croix à droite du titre, sans le toucher").isGreaterThan(titre.x + titre.width + 16);
            assertThat(croix.width).as("cible de 24 px au moins").isGreaterThanOrEqualTo(24.0);
            dansLaFenetre(tiroir.locator(".menu-back-office a, .menu-compte a"));
            assertThat(tiroir.locator(comptes).count()).isEqualTo(role == Role.SUPER_ADMINISTRATEUR ? 1 : 0);
            String dossier = System.getProperty(Navigateur.PROPRIETE_CAPTURES);
            if (dossier != null && !dossier.isBlank()) {
                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(Path.of(dossier, "point-13-tiroir-ouvert-" + Navigateur.nomDeFichier(role.name()) + "-320.png")));
            }
            fermer.click();
            page.locator("#panneau-back-office:not(.show)").waitFor(
                    new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED));
            PlaywrightAssertions.assertThat(tiroir).isHidden();
            page.locator(".bouton-menu").click();
            page.locator("#panneau-back-office.show:not(.showing)").waitFor();
            tiroir.locator(".menu-back-office a[href='/admin/rendez-vous/agenda']").click();
            page.waitForURL("**/admin/rendez-vous/agenda");
        });
    }

    /** Point de rupture lg de Bootstrap, où la barre latérale remplace le tiroir, puis un écran de bureau. */
    static Stream<Arguments> languesALaLargeurDeLaBarre() {
        return Stream.of("fr", "nl", "en").flatMap(langue ->
                Stream.of(992, LARGE).map(largeur -> Arguments.of(langue, largeur)));
    }

    /**
     * La barre latérale ne défile pas en largeur, dans les trois langues : la ligne des
     * langues débordait, 250 px de contenu pour 241, et « English » était coupé. Le
     * super-administrateur a le plus de liens. Le choix de langue vit dans la session, que
     * les autres volets partagent : il est remis en français à la fin.
     */
    @ParameterizedTest(name = "{0} à {1} px")
    @MethodSource("languesALaLargeurDeLaBarre")
    @DisplayName("barre latérale du back-office : aucun libellé ne déborde, dans les trois langues")
    void barreLateraleSansDefilementHorizontal(String langue, int largeur) {
        navigateur.parcourir("barre-largeur-" + langue + "-" + largeur, largeur,
                session(Role.SUPER_ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            try {
                page.navigate("/admin?lang=" + langue);
                Locator barre = page.locator("header.entete-back-office");
                PlaywrightAssertions.assertThat(barre.locator(".selecteur-langue a[aria-current=true]"))
                        .hasAttribute("lang", langue);
                @SuppressWarnings("unchecked")
                Map<String, Object> mesure = (Map<String, Object>) barre.evaluate("""
                        b => { const droite = b.getBoundingClientRect().right;
                               return { contenu: b.scrollWidth, cadre: b.clientWidth,
                                        coupes: [...b.querySelectorAll('a, button, .offcanvas-title')]
                                            .filter(e => e.getBoundingClientRect().right > droite + 0.5)
                                            .map(e => e.textContent.trim()) }; }""");
                assertThat(((Number) mesure.get("contenu")).intValue()).as("largeur du contenu de la barre, "
                        + mesure.get("coupes")).isLessThanOrEqualTo(((Number) mesure.get("cadre")).intValue());
                assertThat((List<?>) mesure.get("coupes")).as("libellés qui passent le bord de la barre").isEmpty();
                barre.evaluate("b => { b.scrollTop = b.scrollHeight; }");
                Navigateur.garder(page, "barre-laterale-" + langue);
            } finally {
                page.navigate("/admin?lang=fr");
            }
        });
    }

    /**
     * Les champs « Du » et « Au » du tableau de bord ont la largeur d'une date et de son
     * calendrier : ils prenaient toute la colonne, près de 860 px à 1280 px. La date reste
     * entière dans le champ.
     */
    @ParameterizedTest(name = "{0} px")
    @ValueSource(ints = {ETROIT, LARGE})
    @DisplayName("tableau de bord : champs de période à la largeur d'une date")
    void periodeDuTableauDeBord(int largeur) {
        navigateur.parcourir("periode-tableau-de-bord-" + largeur, largeur, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin");
            for (String champ : List.of("#du", "#au")) {
                Locator date = page.locator(".filtre-periode " + champ);
                date.fill(LocalDate.now(horloge).toString());
                double largeurDuChamp = date.boundingBox().width;
                assertThat(largeurDuChamp).as("largeur de %s à %d px", champ, largeur).isLessThanOrEqualTo(11 * 16.0);
                assertThat(largeurDuChamp).as("date entière dans %s", champ).isGreaterThanOrEqualTo(8 * 16.0);
            }
            assertThat(debordement(page)).as("tableau de bord à %d px", largeur).isNull();
            Navigateur.garder(page, "periode-tableau-de-bord");
        });
    }

    /**
     * Fiche d'une intervention en cours, à 1280 et 320 px. La clôture vient après les lignes
     * et les formulaires d'ajout : le garage relit le travail avant de le clore. Les champs
     * des pièces incluses ont 24 px de haut au moins (WCAG 2.5.8, ils en mesuraient 21 et
     * 19), et la quantité ne s'y lit qu'une fois, dans son champ. Le sujet du bloc « Écrire
     * au client » aussi, qui en mesurait 21.
     */
    @Test
    @DisplayName("fiche d'intervention en cours : clôture en fin de page, champs des pièces incluses de 24 px")
    void ficheDInterventionEnCours() {
        Piece incluse = transactions.execute(statut -> {
            Categorie filtres = categories.save(new Categorie("IT-NAV-INC", "Pièces incluses du navigateur",
                    TypeCategorie.PIECE));
            Piece piece = new Piece(filtres, "IT-NAV-INC-1", "Filtre inclus du navigateur", new BigDecimal("9.99"));
            piece.setQuantiteStock(10);
            return pieces.save(piece);
        });
        Prestation forfait = transactions.execute(statut -> {
            Categorie atelier = categories.save(new Categorie("IT-NAV-ATL", "Atelier du navigateur",
                    TypeCategorie.SERVICE));
            Prestation vidange = new Prestation(atelier, "IT-NAV-VID", "Vidange du navigateur",
                    new BigDecimal("89.00"), 30);
            vidange.fixerPrix(new BigDecimal("89.00"), new BigDecimal("49.00"));
            vidange.fixerComposant(incluse, 1);
            return prestations.save(vidange);
        });
        Vehicule voiture = vehicules.save(new Vehicule(comptes.get(Role.MEMBRE), "1-NAV-010", "Peugeot", "308",
                Motorisation.ESSENCE));
        UUID dossier = jdbc.queryForObject("INSERT INTO intervention (numero, vehicule_id, statut, "
                + "montant_devis_htva) VALUES ('INT-NAV-0010', ?, 'PLANIFIEE', 5000.00) RETURNING reference",
                UUID.class, voiture.getId());
        enAdministrateur(() -> dossiers.demarrer(dossier, false));
        enAdministrateur(() -> dossiers.ajouterLigneMainOeuvre(dossier, forfait.getReference(), BigDecimal.ONE,
                ChoixPieces.FOURNIES_PAR_GARAGE));
        // Hors du catalogue public, que d'autres volets parcourent : la ligne reste au dossier.
        jdbc.update("UPDATE service SET actif = false WHERE reference = ?", forfait.getReference());

        for (int largeur : List.of(LARGE, ETROIT)) {
            navigateur.parcourir("fiche-intervention-" + largeur, largeur, session(Role.ADMINISTRATEUR), contexte -> {
                Page page = contexte.newPage();
                page.navigate("/admin/interventions/" + dossier);
                Object ordre = page.evaluate("""
                        () => { const cloture = document.getElementById('titre-admin-cloture');
                                const avant = e => !!e && !!cloture
                                    && !!(e.compareDocumentPosition(cloture) & Node.DOCUMENT_POSITION_FOLLOWING);
                                return avant(document.getElementById('titre-admin-intervention-detail'))
                                    && avant(document.querySelector("form[action$='/lignes/piece']")); }""");
                assertThat(ordre).as("clôture après les lignes et les formulaires d'ajout").isEqualTo(true);
                Locator champs = page.locator(".ligne-incluses input[type=number], .ligne-incluses select");
                assertThat(champs.count()).as("quantité de la pièce incluse, puis pièce et quantité de l'ajout")
                        .isEqualTo(3);
                for (int i = 0; i < champs.count(); i++) {
                    assertThat(champs.nth(i).boundingBox().height).as("hauteur du champ %d à %d px", i, largeur)
                            .isGreaterThanOrEqualTo(24.0);
                }
                assertThat(page.locator("#echange-sujet").boundingBox().height)
                        .as("hauteur du sujet de « Écrire au client » à %d px", largeur).isGreaterThanOrEqualTo(24.0);
                PlaywrightAssertions.assertThat(page.locator(".ligne-incluses li > span").first())
                        .hasText(incluse.getLibelle());
                assertThat(controlerLaPageAffichee(page, "/admin/interventions/" + dossier, largeur,
                        Role.ADMINISTRATEUR, true)).as("fiche d'intervention à %d px", largeur).isEmpty();
                Navigateur.garder(page, "fiche-intervention-en-cours");
            });
        }
    }

    /** Attend que la fenêtre ait cessé de défiler depuis quelques images. */
    private static final String DEFILEMENT_ARRETE = """
            () => new Promise(fin => { let y = -1, n = 0;
                const voir = () => { if (scrollY === y) { if (++n > 5) { return fin(); } } else { n = 0; y = scrollY; }
                                     requestAnimationFrame(voir); };
                voir(); })""";

    /** Élément qui a le focus et que l'en-tête collant recouvre, même en partie, ou {@code null}. */
    private static final String FOCUS_SOUS_L_ENTETE = """
            () => { const e = document.activeElement; const h = document.querySelector('header.entete-site');
                    if (!e || e === document.body || h.contains(e) || e.closest('.bandeau-cookies')) { return null; }
                    const r = e.getBoundingClientRect(); const t = h.getBoundingClientRect();
                    return r.bottom > t.top + 0.5 && r.top < t.bottom - 0.5
                        ? e.tagName.toLowerCase() + " « " + (e.textContent || "").trim().slice(0, 40) + " » de " + r.top
                            + " à " + r.bottom + " px, en-tête de " + t.top + " à " + t.bottom
                        : null; }""";

    /**
     * En-tête collant du site public, à 320 et à 1280 px : seule la barre de navigation reste
     * en haut au défilement, sa hauteur tient dans la réserve de défilement (scroll-padding-top),
     * un élément atteint au clavier en remontant la page ne passe jamais dessous (WCAG 2.4.11),
     * et à 320 px le tiroir du menu s'ouvre au-dessus du voile et mène à sa page.
     */
    @Test
    @DisplayName("en-tête collant : la barre seule reste en haut, focus jamais masqué, tiroir utilisable, 320 et 1280 px")
    void enteteCollant() {
        List<String> mesures = new ArrayList<>();
        for (int largeur : List.of(ETROIT, LARGE)) {
            navigateur.parcourir("entete-collant-" + largeur, largeur, null, contexte -> {
                Page page = contexte.newPage();
                page.navigate("/catalogue");
                page.evaluate("() => window.scrollTo(0, document.body.scrollHeight)");
                var entete = page.locator("header.entete-site").boundingBox();
                assertThat(entete.y).as("en-tête en haut de la fenêtre après défilement").isCloseTo(0.0, within(0.5));
                double reserve = ((Number) page.evaluate(
                        "() => parseFloat(getComputedStyle(document.documentElement).scrollPaddingTop)")).doubleValue();
                assertThat(entete.height).as("hauteur de l'en-tête sous la réserve de défilement").isLessThanOrEqualTo(reserve);
                var bandeau = page.locator(".bandeau-garage").boundingBox();
                assertThat(bandeau.y + bandeau.height).as("bandeau du téléphone défilé hors de la fenêtre").isLessThanOrEqualTo(0.0);
                mesures.add(largeur + " px : en-tête collant de " + entete.height + " px, réserve de " + reserve + " px");

                String dossier = System.getProperty(Navigateur.PROPRIETE_CAPTURES);
                if (dossier != null && !dossier.isBlank()) {
                    page.evaluate("() => window.scrollTo(0, 1200)");
                    page.screenshot(new Page.ScreenshotOptions()
                            .setPath(Path.of(dossier, "point-12-entete-collant-defile-" + largeur + ".png")));
                    page.evaluate("() => window.scrollTo(0, 0)");
                }
                Navigateur.garder(page, "point-12-catalogue");

                // En remontant au clavier depuis le bas de la page, chaque élément atteint est
                // ramené sous l'en-tête, jamais dessous. Le défilement de Bootstrap est animé
                // (scroll-behavior: smooth) : la position se lit une fois le défilement arrêté.
                page.evaluate("() => window.scrollTo(0, document.body.scrollHeight)");
                for (int i = 0; i < 60; i++) {
                    page.keyboard().press("Shift+Tab");
                    page.evaluate(DEFILEMENT_ARRETE);
                    Object masque = page.evaluate(FOCUS_SOUS_L_ENTETE);
                    assertThat(masque).as("focus sous l'en-tête collant, " + largeur + " px").isNull();
                }

                if (largeur == ETROIT) {
                    page.evaluate("() => window.scrollTo(0, 800)");
                    page.locator(".bouton-menu").click();
                    Locator menu = page.locator("#menu-principal");
                    menu.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
                    page.waitForFunction("() => document.querySelector('#menu-principal').classList.contains('show')"
                            + " && !document.querySelector('#menu-principal').classList.contains('showing')");
                    Locator contact = menu.locator(".navigation-principale a[href='/contact']");
                    var lien = contact.boundingBox();
                    Object atteint = page.evaluate("([x, y]) => { const e = document.elementFromPoint(x, y);"
                            + " return !!e && !!e.closest('#menu-principal'); }",
                            List.of(lien.x + lien.width / 2, lien.y + lien.height / 2));
                    assertThat(atteint).as("tiroir au-dessus du voile").isEqualTo(true);
                    if (dossier != null && !dossier.isBlank()) {
                        page.screenshot(new Page.ScreenshotOptions()
                                .setPath(Path.of(dossier, "point-12-tiroir-ouvert-320.png")));
                    }
                    contact.click();
                    page.waitForURL("**/contact");
                }
            });
        }
        String dossier = System.getProperty(Navigateur.PROPRIETE_CAPTURES);
        if (dossier != null && !dossier.isBlank()) {
            try {
                Files.write(Path.of(dossier, "point-12-mesures.txt"), mesures, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /**
     * Anneau de focus visible au clavier sur les composants de Bootstrap, qui le retirent
     * eux-mêmes : le bouton d'action principale et un lien du menu, contour de 3 px au moins.
     */
    @Test
    @DisplayName("au clavier, le bouton principal et les liens du menu portent l'anneau de focus")
    void anneauDeFocusSurLesComposants() {
        navigateur.parcourir("anneau-de-focus", LARGE, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/");
            for (String cible : List.of(".navigation-principale .nav-link", ".btn-action")) {
                for (int i = 0; i < 40 && !(boolean) page.evaluate("s => document.activeElement.matches(s)", cible); i++) {
                    page.keyboard().press("Tab");
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> contour = (Map<String, Object>) page.evaluate("""
                        () => { const style = getComputedStyle(document.activeElement);
                                return {style: style.outlineStyle, largeur: parseFloat(style.outlineWidth)}; }""");
                assertThat(contour.get("style")).as("contour de " + cible).isEqualTo("solid");
                assertThat(((Number) contour.get("largeur")).doubleValue()).as("épaisseur").isGreaterThanOrEqualTo(3.0);
            }
        });
    }

    // --- 4. scripts --------------------------------------------------------------------

    @Test
    @DisplayName("réservation : cocher une prestation charge ses jours réservables et leurs heures, choisir un autre jour charge les siennes (K14)")
    void creneauxChargesParHtmx() {
        navigateur.parcourir("creneaux-htmx", LARGE, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            List<String> erreurs = new ArrayList<>();
            page.onPageError(erreur -> erreurs.add(erreur));
            page.onConsoleMessage(message -> {
                if ("error".equals(message.type())) {
                    erreurs.add(message.text());
                }
            });
            page.navigate("/mes-rendez-vous/nouveau");
            ouvrirLaSectionDe(page, prestation.getReference());
            Response jours = page.waitForResponse(
                    reponse -> reponse.url().contains("/mes-rendez-vous/nouveau/jours"),
                    () -> page.locator("#p-" + prestation.getReference()).check());
            assertThat(jours.status()).isEqualTo(200);
            // Le premier jour réservable est coché et ses heures arrivent avec la liste. Les
            // boutons radio sont masqués par la feuille de style, leur libellé en tient lieu :
            // c'est leur présence dans le document qui est attendue.
            page.locator("#creneaux input[name=debut]").first().waitFor(
                    new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED));
            assertThat(page.locator("#jours input[name=date]:checked").count()).isEqualTo(1);
            assertThat(page.locator("#creneaux input[name=debut]").count()).isPositive();
            Locator autreJour = page.locator("#jours input[name=date]:not(:checked)");
            if (autreJour.count() > 0) {
                Response heures = page.waitForResponse(
                        reponse -> reponse.url().contains("/mes-rendez-vous/nouveau/creneaux"),
                        () -> autreJour.first().locator("xpath=..").click());
                assertThat(heures.status()).isEqualTo(200);
            }
            assertThat(erreurs).as("erreurs de script ou de politique de sécurité").isEmpty();
        });
    }

    /**
     * Attend la fin de l'animation d'une section repliable : pendant qu'elle dure, Bootstrap
     * ignore un nouvel appui sur le bouton.
     */
    private static void finDuMouvement(Locator section) {
        section.evaluate("s => new Promise(fin => { const voir = () => s.classList.contains('collapsing')"
                + " ? requestAnimationFrame(voir) : fin(); voir(); })");
    }

    /** Ouvre, d'un clic sur son bouton, la section repliable qui contient la prestation. */
    private static void ouvrirLaSectionDe(Page page, UUID reference) {
        page.locator(".accordion-item:has(#p-" + reference + ") .accordion-button").click();
        page.locator("#p-" + reference).waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
    }

    /**
     * Sections repliables du formulaire de rendez-vous : la prestation arrivée par son lien est
     * visible et cochée dans la seule section ouverte, une section s'ouvre et se referme au
     * clavier, et cocher une case met à jour le compte du bouton et le résumé, sans script
     * ajouté ni erreur de politique de sécurité.
     */
    @Test
    @DisplayName("réservation : sections repliables ouvertes sur le choix, au clavier, sans violation, à 320 et 1280 px")
    void sectionsRepliablesDuFormulaire() {
        for (int largeur : List.of(ETROIT, LARGE)) {
            navigateur.parcourir("sections-repliables-" + largeur, largeur, session(Role.MEMBRE), contexte -> {
                Page page = contexte.newPage();
                List<String> erreurs = new ArrayList<>();
                page.onPageError(erreur -> erreurs.add(erreur));
                page.onConsoleMessage(message -> {
                    if ("error".equals(message.type())) {
                        erreurs.add(message.text());
                    }
                });
                String adresse = "/mes-rendez-vous/nouveau?prestation=" + prestation.getReference();
                page.navigate(adresse);
                String choisie = "#p-" + prestation.getReference();
                PlaywrightAssertions.assertThat(page.locator(choisie)).isVisible();
                PlaywrightAssertions.assertThat(page.locator(choisie)).isChecked();
                Locator boutonChoisi = page.locator(".accordion-item:has(" + choisie + ") .accordion-button");
                PlaywrightAssertions.assertThat(boutonChoisi).hasAttribute("aria-expanded", "true");
                PlaywrightAssertions.assertThat(boutonChoisi).containsText(texte("rdv.formulaire.categorie.choisies", 1));
                Locator autres = page.locator(".categories-prestations .accordion-item:not(:has(" + choisie + "))");
                assertThat(autres.count()).as("autres catégories").isPositive();
                assertThat(page.locator(".categories-prestations .accordion-collapse.show").count())
                        .as("seule la section de la prestation choisie est ouverte").isEqualTo(1);
                assertThat(controlerLaPageAffichee(page, adresse, largeur, Role.MEMBRE, true))
                        .as("formulaire replié, " + largeur + " px").isEmpty();
                Navigateur.garder(page, "point-2-formulaire-replie");

                // Au clavier : Entrée ouvre la section, Espace la referme puis la rouvre.
                Locator bouton = autres.first().locator(".accordion-button");
                Locator section = page.locator("#" + bouton.getAttribute("aria-controls"));
                bouton.focus();
                page.keyboard().press("Enter");
                finDuMouvement(section);
                PlaywrightAssertions.assertThat(bouton).hasAttribute("aria-expanded", "true");
                PlaywrightAssertions.assertThat(section).isVisible();
                page.keyboard().press("Space");
                finDuMouvement(section);
                PlaywrightAssertions.assertThat(bouton).hasAttribute("aria-expanded", "false");
                PlaywrightAssertions.assertThat(section).isHidden();
                page.keyboard().press("Space");
                finDuMouvement(section);
                PlaywrightAssertions.assertThat(bouton).hasAttribute("aria-expanded", "true");
                PlaywrightAssertions.assertThat(section).isVisible();
                assertThat(page.evaluate("() => document.activeElement.getAttribute('aria-controls')"))
                        .as("le focus reste sur le bouton").isEqualTo(bouton.getAttribute("aria-controls"));

                // Cocher une case de la section ouverte : son compte et le résumé suivent.
                Locator autreCase = section.locator("input[name=prestations]").first();
                page.waitForResponse(reponse -> reponse.url().contains("/mes-rendez-vous/nouveau/jours"),
                        autreCase::check);
                PlaywrightAssertions.assertThat(bouton).containsText(texte("rdv.formulaire.categorie.choisies", 1));
                PlaywrightAssertions.assertThat(page.locator(".resume-choix li")).hasCount(2);
                // Le choix des pièces n'apparaît qu'avec la prestation cochée.
                assertThat(page.locator(".prestation-rdv:has(> .form-check > input:not(:checked)) > .choix-pieces:visible").count())
                        .as("choix des pièces d'une prestation non cochée").isZero();
                assertThat(controlerLaPageAffichee(page, adresse, largeur, Role.MEMBRE, true))
                        .as("deux sections ouvertes, " + largeur + " px").isEmpty();
                Navigateur.garder(page, "point-2-deux-sections-ouvertes");
                assertThat(erreurs).as("erreurs de script ou de politique de sécurité").isEmpty();
            });
        }
    }

    @Test
    @DisplayName("retirer un véhicule : la confirmation porte le message de la page, un refus ne retire rien")
    void confirmationAvantRetrait() {
        navigateur.parcourir("confirmation-retrait", LARGE, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/mes-vehicules");
            // La Golf du membre a un rendez-vous à venir : sa raison remplace le bouton Retirer.
            PlaywrightAssertions.assertThat(page.locator("#contenu"))
                    .containsText(texte("vehicule.retrait-impossible.rendez-vous"));
            assertThat(debordement(page)).as("liste des véhicules, retrait impossible dit").isNull();
            Navigateur.garder(page, "vehicules-retrait-impossible", ETROIT, LARGE);
            Locator formulaire = page.locator(
                    "form.formulaire-suppression[action*='" + voitureARetirer.getReference() + "']");
            String attendu = formulaire.getAttribute("data-message");
            assertThat(attendu).isNotBlank();

            List<String> messages = new ArrayList<>();
            page.onceDialog(boite -> {
                messages.add(boite.message());
                boite.dismiss();
            });
            formulaire.locator("button").click();
            assertThat(messages).as("la boîte s'ouvre, avec le message rédigé par le gabarit")
                    .containsExactly(attendu);
            assertThat(page.url()).endsWith("/mes-vehicules");
            assertThat(formulaire.count()).as("refus : le véhicule reste").isEqualTo(1);

            page.onceDialog(boite -> boite.accept());
            formulaire.locator("button").click();
            // Accord : le véhicule est retiré. L'assertion de Playwright attend le
            // rechargement qui suit l'envoi, là où waitForNavigation est déprécié.
            PlaywrightAssertions.assertThat(formulaire).hasCount(0);
        });
    }

    // --- 5. absences à un rendez-vous payé, annulation par le garage --------------------

    /**
     * Le balayage mesure ces trois pages sans lire leur contenu. Ce test dit laquelle des
     * variantes chacune affiche, pour que la mesure porte sur l'état voulu : une absence laisse
     * le choix de la date et rappelle la rétractation, deux absences le retirent, et le
     * remboursement n'est évoqué que si la commande peut encore être annulée en entier.
     */
    @ParameterizedTest(name = "à {0} px")
    @ValueSource(ints = {ETROIT, LARGE})
    @DisplayName("rendez-vous manqués d'une prestation payée : chaque commande affiche la variante de son état")
    void absencesSurLaCommande(int largeur) {
        String vehicule = voitureDesCommandesPayees.designation();
        // Le début de la phrase, avant la date qu'elle porte.
        String rappelDeLaRetractation = texte("commande.planification.retractation", "|").split("\\|")[0].strip();
        navigateur.parcourir("absences-commande-" + largeur, largeur, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();

            Locator choisir = ouvrirLaCommande(page, commandeUneAbsence);
            PlaywrightAssertions.assertThat(page.getByText(texte("commande.planification.absence.une", vehicule)))
                    .isVisible();
            PlaywrightAssertions.assertThat(choisir).isVisible();
            PlaywrightAssertions.assertThat(page.getByText(rappelDeLaRetractation)).isVisible();
            assertThat(debordement(page)).as("une absence, à " + largeur + " px").isNull();
            Navigateur.garder(page, "commande-une-absence");

            choisir = ouvrirLaCommande(page, commandeDeuxAbsences);
            PlaywrightAssertions.assertThat(page.getByText(texte("commande.planification.absence.deux", vehicule)))
                    .isVisible();
            PlaywrightAssertions.assertThat(choisir).hasCount(0);
            assertThat(debordement(page)).as("deux absences, à " + largeur + " px").isNull();
            Navigateur.garder(page, "commande-deux-absences");

            choisir = ouvrirLaCommande(page, commandeEntamee);
            PlaywrightAssertions.assertThat(page.getByText(
                    texte("commande.planification.absence.deux-sans-remboursement", vehicule))).isVisible();
            PlaywrightAssertions.assertThat(choisir).hasCount(0);
            PlaywrightAssertions.assertThat(page.getByText(rappelDeLaRetractation)).hasCount(0);
            assertThat(debordement(page)).as("deux absences sur une commande entamée, à " + largeur + " px")
                    .isNull();
            Navigateur.garder(page, "commande-deux-absences-entamee");
        });
    }

    /** Ouvre le détail d'une commande du membre et rend le lien « Choisir mon rendez-vous ». */
    private static Locator ouvrirLaCommande(Page page, UUID commande) {
        Response reponse = page.navigate("/commandes/" + commande);
        assertThat(reponse.status()).isEqualTo(200);
        return page.locator("a[href$='/commandes/" + commande + "/rendez-vous']");
    }

    /**
     * Le parcours du garage à 320 px, de bout en bout : le refus d'une commande entamée, la
     * page de confirmation, le motif exigé, le remboursement refusé par le prestataire, puis la
     * commande remboursée, côté garage et côté membre. Chaque état est mesuré là où il s'affiche, le message d'une redirection
     * disparaissant à la visite suivante.
     */
    @Test
    @DisplayName("annulation par le garage à 320 px : refus d'une commande entamée, motif exigé, refus du prestataire, commande remboursée")
    void annulationParLeGarage() {
        String numero = jdbc.queryForObject("SELECT numero FROM commande WHERE reference = ?", String.class,
                commandeAAnnuler);
        navigateur.parcourir("annulation-garage", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            List<String> erreurs = new ArrayList<>();
            page.onPageError(erreur -> erreurs.add(erreur));
            page.onConsoleMessage(message -> {
                if ("error".equals(message.type())) {
                    erreurs.add(message.text());
                }
            });

            // Commande entamée : la page de confirmation ne s'ouvre pas, le détail dit pourquoi.
            page.navigate("/admin/commandes/" + commandeEntamee + "/annuler");
            assertThat(page.url()).endsWith("/admin/commandes/" + commandeEntamee);
            PlaywrightAssertions.assertThat(page.locator("#contenu .message-erreur[role=alert]"))
                    .containsText(texte("admin.commande.annulation.refus.entamee"));
            assertThat(debordement(page)).as("refus de l'annulation").isNull();
            Navigateur.garder(page, "annulation-refus-commande-entamee", ETROIT, LARGE);

            // Commande intacte : le lien du détail mène à la confirmation.
            page.navigate("/admin/commandes/" + commandeAAnnuler);
            Locator lien = page.locator("#contenu a[href$='/admin/commandes/" + commandeAAnnuler + "/annuler']");
            Navigateur.garder(page, "annulation-detail-avant", ETROIT, LARGE);
            lien.click();
            page.waitForURL("**/admin/commandes/" + commandeAAnnuler + "/annuler");
            PlaywrightAssertions.assertThat(page.locator("#contenu")).containsText(numero);
            PlaywrightAssertions.assertThat(page.locator("#aide-motif"))
                    .hasText(texte("admin.commande.annulation.champ.motif-aide"));
            Navigateur.garder(page, "annulation-confirmation", ETROIT, LARGE);

            // Sans motif, rien n'est annulé : la page revient avec l'erreur sous le champ.
            Locator envoyer = page.locator("#contenu form[action$='/annuler'] button[type=submit]");
            envoyer.click();
            PlaywrightAssertions.assertThat(page.locator("#contenu .texte-erreur[role=alert]"))
                    .hasText(texte("admin.commande.annulation.validation.motif"));
            assertThat(debordement(page)).as("confirmation avec l'erreur du motif").isNull();
            Navigateur.garder(page, "annulation-motif-exige", ETROIT, LARGE);
            assertThat(statutDe(commandeAAnnuler)).isEqualTo("PAYEE");

            // Remboursement refusé par le prestataire : la page revient avec le message et le motif
            // saisi, rien n'est annulé.
            String motif = "Pont élévateur hors service jusqu'à la fin du mois";
            String chezLePrestataire = jdbc.queryForObject("""
                    SELECT p.reference_mollie FROM paiement p JOIN commande c ON c.id = p.commande_id
                    WHERE c.reference = ?
                    """, String.class, commandeAAnnuler);
            prestataireFictif.programmerPanne(chezLePrestataire, true);
            page.locator("#motif").fill(motif);
            envoyer.click();
            PlaywrightAssertions.assertThat(page.locator("#contenu .message-erreur[role=alert]"))
                    .hasText(texte("admin.commande.annulation.erreur.prestataire"));
            PlaywrightAssertions.assertThat(page.locator("#motif")).hasValue(motif);
            assertThat(controlerLaPageAffichee(page, "/admin/commandes/{commande}/annuler après le refus du prestataire",
                    ETROIT, Role.ADMINISTRATEUR, true))
                    .as("confirmation après le refus du prestataire").isEmpty();
            assertThat(statutDe(commandeAAnnuler)).isEqualTo("PAYEE");
            Navigateur.garder(page, "annulation-refus-prestataire", ETROIT, LARGE);

            // Mollie répond et refuse : l'écran dit où lire la raison et le virement, rien n'est annulé.
            prestataireFictif.programmerPanne(chezLePrestataire, false);
            prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, true);
            envoyer.click();
            PlaywrightAssertions.assertThat(page.locator("#contenu .message-erreur[role=alert]"))
                    .hasText(texte("admin.commande.annulation.erreur.prestataire-refus"));
            PlaywrightAssertions.assertThat(page.locator("#motif")).hasValue(motif);
            assertThat(debordement(page)).as("confirmation après le refus de Mollie").isNull();
            assertThat(statutDe(commandeAAnnuler)).isEqualTo("PAYEE");
            Navigateur.garder(page, "annulation-refus-mollie", ETROIT, LARGE);

            // Le refus levé, le motif resté dans le champ suffit.
            prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, false);
            envoyer.click();
            page.waitForURL(adresse -> adresse.endsWith("/admin/commandes/" + commandeAAnnuler));
            PlaywrightAssertions.assertThat(page.locator("#contenu .message-succes")).containsText(numero);
            PlaywrightAssertions.assertThat(lien).hasCount(0);
            assertThat(debordement(page)).as("détail après l'annulation").isNull();
            assertThat(statutDe(commandeAAnnuler)).isEqualTo("REMBOURSEE");
            assertThat(erreurs).as("erreurs de script ou de politique de sécurité").isEmpty();
            // Avant le contrôle qui suit : il recharge la page, et le message de succès n'y est plus.
            Navigateur.garder(page, "annulation-commande-remboursee-garage", ETROIT, LARGE);

            assertThat(controler(page, "/admin/commandes/" + commandeAAnnuler, ETROIT, Role.ADMINISTRATEUR, true))
                    .as("détail de la commande annulée, au back-office").isEmpty();
        });
        navigateur.parcourir("annulation-garage-membre", ETROIT, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            assertThat(controler(page, "/commandes/" + commandeAAnnuler, ETROIT, Role.MEMBRE, true))
                    .as("commande annulée par le garage, vue par le membre").isEmpty();
            PlaywrightAssertions.assertThat(ouvrirLaCommande(page, commandeAAnnuler)).hasCount(0);
            Navigateur.garder(page, "annulation-commande-remboursee-membre", ETROIT, LARGE);
        });
    }

    private String statutDe(UUID commande) {
        return jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande);
    }

    // --- outillage ---------------------------------------------------------------------

    /**
     * Le focus s'attend, il ne se lit pas une seule fois : après une navigation, le
     * navigateur applique {@code autofocus} un instant après la fin du chargement, et une
     * lecture immédiate de l'élément actif trouve encore le corps de la page.
     */
    private static void attendreLeFocus(Locator element, String constat) {
        assertThatCode(() -> PlaywrightAssertions.assertThat(element).isFocused())
                .as(constat).doesNotThrowAnyException();
    }

    private static boolean estActif(Locator element) {
        return Boolean.TRUE.equals(element.evaluate("e => e === document.activeElement"));
    }

    private Utilisateur activer(Utilisateur compte) {
        compte.confirmerAdresseEmail();
        compte.setStatut(StatutUtilisateur.ACTIF);
        return utilisateurs.saveAndFlush(compte);
    }

    /** Le back-office exige le second facteur : secret semé, déjà enrôlé. */
    private Utilisateur avecSecondFacteur(Utilisateur compte) {
        ChiffrementSecretMfa.SecretChiffre chiffre = chiffrement.chiffrer(SECRET_TOTP, compte.getId());
        compte.commencerEnrolement(chiffre.donnees(), chiffre.version());
        compte.confirmerEnrolement(horloge.instant(), Totp.pasDe(horloge.instant()) - 10);
        return utilisateurs.saveAndFlush(compte);
    }

    /**
     * De quoi ouvrir des écrans à variable : une pièce, deux véhicules, un rendez-vous et
     * une commande. Puis un panier rempli et un devis, pour que le panier montre le choix du
     * véhicule et que la liste des devis ait une ligne. Les prestations, les postes et les
     * plages viennent des migrations. Les commandes payées du cinquième volet sont semées
     * avant, par {@link #semerLesCommandesPayees}, le panier devant être vide pour chacune.
     */
    private void semerLesDonnees(Utilisateur membre) {
        Piece piece = transactions.execute(statut -> {
            Categorie categorie = categories.save(new Categorie("IT-NAV", "Filtration du navigateur",
                    TypeCategorie.PIECE));
            Piece nouvelle = new Piece(categorie, "IT-NAV-1", "Filtre du navigateur", new BigDecimal("19.99"));
            nouvelle.setQuantiteStock(50);
            return pieces.save(nouvelle);
        });
        Vehicule voiture = vehicules.save(new Vehicule(membre, "1-NAV-001", "VW", "Golf", Motorisation.DIESEL));
        voitureARetirer = vehicules.save(new Vehicule(membre, "1-NAV-002", "Renault", "Clio", Motorisation.ESSENCE));
        prestation = prestations.findByActifTrueOrderByLibelleAsc().get(0);

        CreneauDisponible creneau = null;
        for (int jours = 2; jours < 30 && creneau == null; jours++) {
            LocalDate jour = LocalDate.now(horloge).plusDays(jours);
            List<CreneauDisponible> libres = disponibilites.creneauxDuJour(jour, prestation.getDureeMinutes());
            if (libres.size() > 1) {
                creneau = libres.get(0);
                jourLibre = jour;
            }
        }
        assertThat(creneau).as("un jour ouvert dans le mois, pour semer un rendez-vous").isNotNull();
        Rdv rdv = rdvService.reserver(membre.getEmail(), voiture.getReference(), List.of(prestation.getReference()),
                creneau.debut(), null);

        UUID commande;
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                membre.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"))));
        try {
            semerLesCommandesPayees(membre);
            panierService.ajouterPiece(membre.getEmail(), piece.getReference(), 2);
            commande = commandeService.passerCommande(membre.getEmail(), true, false, null).reference();
            panierService.ajouterPiece(membre.getEmail(), piece.getReference(), 1);
            devisService.emettre(membre.getEmail(), voiture.getReference());
        } finally {
            SecurityContextHolder.clearContext();
        }

        List<String> publics = List.of("/pieces/" + piece.getReference(), "/services/" + prestation.getReference());
        List<String> duMembre = new ArrayList<>(publics);
        duMembre.addAll(List.of(
                "/commandes/" + commande,
                "/commande/" + commande + "/confirmation",
                "/commandes/" + commandeUneAbsence,
                "/commandes/" + commandeDeuxAbsences,
                "/commandes/" + commandeEntamee,
                "/mes-rendez-vous/" + rdv.getReference(),
                "/mes-rendez-vous/" + rdv.getReference() + "/modifier",
                "/mes-vehicules/" + voiture.getReference() + "/modifier"));
        // La confirmation de l'annulation s'ouvre sur une commande payée intacte. Sur la commande
        // entamée, la même adresse renvoie au détail avec le refus : c'est cette page qui est mesurée.
        List<String> duBackOffice = List.of(
                "/admin/commandes/" + commande,
                "/admin/commandes/" + commandeDeuxAbsences,
                "/admin/commandes/" + commandeDeuxAbsences + "/annuler",
                "/admin/commandes/" + commandeEntamee + "/annuler",
                "/admin/rendez-vous/" + rdv.getReference(),
                "/admin/rendez-vous/" + rdv.getReference() + "/modifier",
                "/admin/comptes/" + membre.getReference());
        ecransSemes.put(Role.ANONYME, publics);
        ecransSemes.put(Role.MEMBRE, duMembre);
        ecransSemes.put(Role.ADMINISTRATEUR, duBackOffice);
        ecransSemes.put(Role.SUPER_ADMINISTRATEUR, duBackOffice);
    }

    /**
     * Quatre commandes d'une prestation payée, pour les écrans de l'absence à un rendez-vous
     * payé et de l'annulation par le garage. Le membre a plusieurs véhicules : celui de ces
     * commandes ne sert qu'à elles. La prestation est créée ici, à durée connue, pour que
     * ses créneaux ne dépendent pas du catalogue des migrations.
     */
    private void semerLesCommandesPayees(Utilisateur membre) {
        voitureDesCommandesPayees = vehicules.save(
                new Vehicule(membre, "1-NAV-003", "Peugeot", "208", Motorisation.ESSENCE));
        Prestation payee = transactions.execute(statut -> {
            Categorie atelier = categories.save(new Categorie("IT-NAV-ATE", "Entretien du navigateur",
                    TypeCategorie.SERVICE));
            return prestations.save(new Prestation(atelier, "IT-NAV-P1", "Vidange du navigateur",
                    new BigDecimal("49.00"), 30));
        });
        commandeUneAbsence = commandePayee(membre, payee, 1, false);
        commandeDeuxAbsences = commandePayee(membre, payee, 2, false);
        commandeEntamee = commandePayee(membre, payee, 2, true);
        commandeAAnnuler = commandePayee(membre, payee, 0, false);
        planifier(commandeAAnnuler, membre.getEmail());
        commandePlanifiee = commandePayee(membre, payee, 0, false);
        rdvDeLaCommandePlanifiee = planifier(commandePlanifiee, membre.getEmail());
        commandeSansRendezVous = commandePayee(membre, payee, 0, false);
    }

    /**
     * Une commande payée jusqu'à la notification du prestataire, puis autant de rendez-vous
     * manqués que demandé. Les services sont appelés dans l'ordre d'un vrai parcours : la page
     * ouverte ensuite lit l'état que le membre et le garage auraient laissé.
     *
     * @param entamee une pièce remise, qui ferme l'annulation en entier et la rétractation
     */
    private UUID commandePayee(Utilisateur membre, Prestation payee, int absences, boolean entamee) {
        String email = membre.getEmail();
        Long ligne = panierService.ajouterService(email, payee.getReference(), 1).lignes().get(0).id();
        // Plusieurs véhicules au parc : la commande exige le choix sur la ligne.
        panierService.choisirVehicule(email, ligne, voitureDesCommandesPayees.getReference());
        UUID commande = commandeService.passerCommande(email, true, true, null).reference();

        String pageDePaiement = paiements.initierPaiement(commande, email).urlRedirection();
        String chezLePrestataire = pageDePaiement.substring(pageDePaiement.lastIndexOf('/') + 1);
        prestataireFictif.programmerStatut(chezLePrestataire, StatutPaiement.REUSSI);
        paiements.traiterNotification(chezLePrestataire);
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .as("commande payée avant d'être planifiée").isEqualTo("PAYEE");

        if (entamee) {
            jdbc.update("UPDATE commande SET date_remise = CURRENT_DATE WHERE reference = ?", commande);
        }
        for (int absence = 0; absence < absences; absence++) {
            UUID rdv = planifier(commande, email);
            // En SQL : le domaine ne marque absent qu'un rendez-vous dont l'heure est passée, et
            // celui-ci est à venir. L'événement est celui que publie le marquage au back-office.
            assertThat(jdbc.update("UPDATE rdv SET statut = 'ABSENT' WHERE reference = ?", rdv)).isEqualTo(1);
            transactions.executeWithoutResult(statut -> evenements.publishEvent(new RdvStatutModifieEvent(rdv)));
        }
        return commande;
    }

    /** Le premier créneau proposé au membre pour la commande, réservé. Rend la référence du rendez-vous. */
    private UUID planifier(UUID commande, String email) {
        UUID vehicule = voitureDesCommandesPayees.getReference();
        var vue = rendezVousCommandes.aPlanifier(commande, email);
        for (LocalDate jour = vue.premierJour(); !jour.isAfter(vue.dernierJour()); jour = jour.plusDays(1)) {
            List<CreneauVue> creneaux = rendezVousCommandes.creneaux(commande, email, jour, vehicule);
            if (!creneaux.isEmpty()) {
                return rendezVousCommandes.planifier(commande, email, vehicule,
                        Instant.parse(creneaux.get(0).valeur()), null).getReference();
            }
        }
        throw new AssertionError("Aucun créneau proposé pour la commande " + commande);
    }

    /**
     * Le parcours du garage sur une commande payée, à 320 et 1280 px : la commande sans
     * rendez-vous et son ouverture au comptoir, la commande dont le rendez-vous est fixé avec
     * son dossier ouvert, le dossier, puis le rendez-vous honoré à la clôture du dossier avant
     * sa date, côté garage et côté membre.
     */
    @Test
    @DisplayName("refonte du garage : dossier ouvert au rendez-vous fixé, ouverture sans rendez-vous, rendez-vous honoré à la clôture")
    void refonteDuGarage() {
        UUID dossier = jdbc.queryForObject("SELECT i.reference FROM intervention i JOIN rdv r ON r.id = i.rdv_id "
                + "WHERE r.reference = ?", UUID.class, rdvDeLaCommandePlanifiee);
        navigateur.parcourir("refonte-garage", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();

            // Par défaut, ce qui reste à planifier. La commande déjà planifiée ne se lit que sous
            // « Toutes les commandes payées » (K36).
            page.navigate("/admin/commandes-a-planifier");
            assertThat(debordement(page)).as("liste des prestations à planifier").isNull();
            Navigateur.garder(page, "planification-liste", ETROIT, LARGE);
            page.navigate("/admin/commandes-a-planifier?toutes=true");
            PlaywrightAssertions.assertThat(page.locator("#contenu a[href$='/admin/interventions/" + dossier + "']"))
                    .isVisible();
            assertThat(debordement(page)).as("toutes les commandes payées").isNull();
            Navigateur.garder(page, "planification-liste-toutes", ETROIT, LARGE);

            // Une fermeture de l'atelier le jour d'un rendez-vous : avant d'écrire, le garage voit
            // ce qu'elle touche et doit confirmer. Rien n'est validé ici.
            LocalDate jourDuRdv = jdbc.queryForObject("SELECT debut FROM rdv WHERE reference = ?", Timestamp.class,
                    rdvDeLaCommandePlanifiee).toInstant().atZone(ZoneId.of("Europe/Brussels")).toLocalDate();
            page.navigate("/admin/planning/indisponibilites/nouvelle");
            page.locator("#debut").fill(jourDuRdv + "T07:00");
            page.locator("#fin").fill(jourDuRdv + "T19:00");
            page.locator("#motif").fill("Coupure d'électricité annoncée");
            page.locator("form.formulaire button[type=submit]").click();
            PlaywrightAssertions.assertThat(page.locator("#titre-impact")).isVisible();
            PlaywrightAssertions.assertThat(page.locator("#confirme-impact")).isVisible();
            assertThat(debordement(page)).as("avertissement avant une fermeture").isNull();
            Navigateur.garder(page, "planning-avertissement-fermeture", ETROIT, LARGE);

            page.navigate("/admin/commandes-a-planifier/" + commandeSansRendezVous);
            PlaywrightAssertions.assertThat(page.locator("#titre-sans-rdv")).isVisible();
            assertThat(debordement(page)).as("commande sans rendez-vous").isNull();
            Navigateur.garder(page, "planification-sans-rendez-vous", ETROIT, LARGE);

            page.navigate("/admin/commandes-a-planifier/" + commandePlanifiee);
            Locator versLeDossier = page.locator("#contenu a[href$='/admin/interventions/" + dossier + "']");
            PlaywrightAssertions.assertThat(versLeDossier).isVisible();
            PlaywrightAssertions.assertThat(page.locator("#contenu a[href$='/admin/rendez-vous/"
                    + rdvDeLaCommandePlanifiee + "']")).isVisible();
            assertThat(debordement(page)).as("commande au rendez-vous fixé").isNull();
            Navigateur.garder(page, "planification-rendez-vous-et-dossier", ETROIT, LARGE);

            versLeDossier.click();
            page.waitForURL("**/admin/interventions/" + dossier);
            assertThat(debordement(page)).as("dossier ouvert au rendez-vous").isNull();
            Navigateur.garder(page, "dossier-ouvert-au-rendez-vous", ETROIT, LARGE);
        });

        // Clôture au navigateur, avec un numéro de châssis qui diffère de celui du véhicule : la
        // confirmation demandée, puis l'ancien numéro gardé au dossier.
        enAdministrateur(() -> dossiers.demarrer(dossier, true));
        jdbc.update("UPDATE vehicule SET numero_chassis = 'VF30A9HP0EJ123456' "
                + "WHERE id = (SELECT vehicule_id FROM intervention WHERE reference = ?)", dossier);
        navigateur.parcourir("refonte-garage-cloture-chassis", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            // La clôture se confirme : la boîte dit ce qu'elle déclenche, le garage accepte.
            List<String> confirmations = new ArrayList<>();
            page.onDialog(boite -> {
                confirmations.add(boite.message());
                boite.accept();
            });
            page.navigate("/admin/interventions/" + dossier);
            String numeroDuDossier = jdbc.queryForObject("SELECT numero FROM intervention WHERE reference = ?",
                    String.class, dossier);
            page.locator("#kilometrage-releve").fill(String.valueOf(RelevesDeTest.KILOMETRAGE));
            page.locator("#numero-chassis-releve").fill(RelevesDeTest.CHASSIS);
            page.locator("form[action$='/terminer'] button[type=submit]").click();
            PlaywrightAssertions.assertThat(page.locator("#confirme-chassis-remplace")).isVisible();
            PlaywrightAssertions.assertThat(page.locator("#numero-chassis-releve")).hasValue(RelevesDeTest.CHASSIS);
            assertThat(debordement(page)).as("châssis à confirmer à la clôture").isNull();
            Navigateur.garder(page, "cloture-chassis-a-confirmer", ETROIT, LARGE);

            page.locator("#confirme-chassis-remplace").check();
            page.locator("form[action$='/terminer'] button[type=submit]").click();
            PlaywrightAssertions.assertThat(page.locator("#contenu"))
                    .containsText(texte("admin.intervention.releve.chassis-remplace.valeur", "VF30A9HP0EJ123456"));
            PlaywrightAssertions.assertThat(page.locator("#contenu dd:text-is('" + RelevesDeTest.CHASSIS + "')")).isVisible();
            assertThat(confirmations).as("une confirmation par envoi de la clôture")
                    .containsOnly(texte("admin.intervention.cloture.confirmation", numeroDuDossier)).hasSize(2);
            assertThat(debordement(page)).as("châssis remplacé au dossier").isNull();
            for (int largeur : List.of(ETROIT, LARGE)) {
                page.setViewportSize(largeur, page.viewportSize().height);
                for (String identifiant : List.of(RelevesDeTest.CHASSIS, "VF30A9HP0EJ123456", voitureDesCommandesPayees.getPlaque())) {
                    assertThat(identifiantSurUneLigne(page, identifiant)).as("%s entier à %d px", identifiant, largeur).isTrue();
                }
                assertThat(identifiantsEntiers(page)).as("numéro du dossier dans le titre à %d px", largeur).isTrue();
            }
            page.setViewportSize(ETROIT, page.viewportSize().height);
            Navigateur.garder(page, "cloture-chassis-remplace", ETROIT, LARGE);
        });
        navigateur.parcourir("refonte-garage-cloture", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin/rendez-vous/" + rdvDeLaCommandePlanifiee);
            PlaywrightAssertions.assertThat(page.locator("#contenu")).containsText(texte("rdv.statut.HONORE"));
            assertThat(debordement(page)).as("rendez-vous honoré à la clôture").isNull();
            Navigateur.garder(page, "rendez-vous-honore-a-la-cloture-garage", ETROIT, LARGE);
        });
        navigateur.parcourir("refonte-garage-membre", ETROIT, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/commandes/" + commandePlanifiee);
            assertThat(debordement(page)).as("commande du membre après la clôture").isNull();
            Navigateur.garder(page, "commande-apres-cloture-membre", ETROIT, LARGE);
            page.navigate("/mes-rendez-vous");
            assertThat(debordement(page)).as("rendez-vous du membre après la clôture").isNull();
            Navigateur.garder(page, "mes-rendez-vous-apres-cloture", ETROIT, LARGE);
        });
    }

    /**
     * Un échange par rendez-vous, à 320 et 1280 px : le lien de la page du rendez-vous, le
     * sujet prérempli, le fil ouvert, puis le même fil vu depuis le dossier au back-office.
     */
    @Test
    @DisplayName("échange par rendez-vous : lien du rendez-vous, sujet prérempli, fil, même fil depuis le dossier")
    void echangeParRendezVous() {
        UUID dossier = jdbc.queryForObject("SELECT i.reference FROM intervention i JOIN rdv r ON r.id = i.rdv_id "
                + "WHERE r.reference = ?", UUID.class, rdvDeLaCommandePlanifiee);
        navigateur.parcourir("echange-rendez-vous", ETROIT, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/mes-rendez-vous/" + rdvDeLaCommandePlanifiee);
            Locator ecrire = page.locator("#contenu a[href*='rendezVous=" + rdvDeLaCommandePlanifiee + "']");
            PlaywrightAssertions.assertThat(ecrire).isVisible();
            Navigateur.garder(page, "echange-lien-du-rendez-vous", ETROIT, LARGE);
            ecrire.click();
            page.waitForURL("**/mes-messages/**");
            if (page.url().contains("/nouveau")) {
                PlaywrightAssertions.assertThat(page.locator("#sujet")).hasValue(Pattern.compile("^Rendez-vous RDV-.*"));
                assertThat(debordement(page)).as("sujet prérempli").isNull();
                Navigateur.garder(page, "echange-sujet-prerempli", ETROIT, LARGE);
                page.locator("#corps").fill("Puis-je déposer la voiture la veille ?");
                page.locator("#contenu form button[type=submit]").first().click();
                page.waitForURL(Pattern.compile(".*/mes-messages/[0-9a-f-]{36}$"));
            }
            assertThat(debordement(page)).as("fil du rendez-vous").isNull();
            Navigateur.garder(page, "echange-fil-du-rendez-vous", ETROIT, LARGE);
        });
        navigateur.parcourir("echange-dossier", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin/interventions/" + dossier);
            PlaywrightAssertions.assertThat(page.locator("#titre-echange")).isVisible();
            PlaywrightAssertions.assertThat(page.locator("#contenu a[href*='/admin/messages/']")).isVisible();
            assertThat(debordement(page)).as("échange depuis le dossier").isNull();
            Navigateur.garder(page, "echange-depuis-le-dossier", ETROIT, LARGE);
        });
    }

    /**
     * Suppression du compte vue de deux navigateurs connectés au même compte, à 320 et 1280 px :
     * le premier supprime, le second est renvoyé à la connexion à sa page suivante (CdC 5.2.3).
     * Le garage lit ensuite à l'agenda le rendez-vous à venir du compte, annulé avec sa cause
     * (V1002). Un compte propre au cas : la suppression est définitive.
     */
    @Test
    @DisplayName("suppression du compte : le second navigateur est déconnecté, l'agenda dit la cause de l'annulation")
    void suppressionDuCompteDeconnecteLesAutresNavigateurs() {
        String email = "navigateur-suppression@exemple.be";
        Utilisateur julie = activer(MembresDeTest.membre(email, encodeur.encode(MOT_DE_PASSE), "Lambert", "Julie"));
        Vehicule clio = vehicules.save(new Vehicule(julie, "1-NAV-009", "Renault", "Clio", Motorisation.ESSENCE));
        Prestation vidange = prestations.findByActifTrueOrderByLibelleAsc().get(0);
        CreneauDisponible creneau = null;
        LocalDate jour = null;
        for (int jours = 3; jours < 40 && creneau == null; jours++) {
            jour = LocalDate.now(horloge).plusDays(jours);
            List<CreneauDisponible> libres = disponibilites.creneauxDuJour(jour, vidange.getDureeMinutes());
            creneau = libres.isEmpty() ? null : libres.getLast();
        }
        assertThat(creneau).as("un créneau libre pour le rendez-vous du compte supprimé").isNotNull();
        String numero = rdvService.reserver(email, clio.getReference(), List.of(vidange.getReference()),
                creneau.debut(), null).getNumero();
        LocalDate jourDuRendezVous = jour;
        String premier = connexionDuMembre(email);
        String second = connexionDuMembre(email);

        navigateur.parcourir("suppression-premier-navigateur", ETROIT, premier, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/supprimer-mon-compte");
            assertThat(debordement(page)).as("page de suppression du compte").isNull();
            Navigateur.garder(page, "suppression-du-compte", ETROIT, LARGE);
            page.locator("#motDePasse").fill(MOT_DE_PASSE);
            page.locator("#confirmation").fill(SuppressionCompteService.motDeConfirmation(Locale.FRENCH));
            page.locator("#contenu form button[type=submit]").click();
            page.waitForURL("**/compte-supprime");
            assertThat(debordement(page)).as("compte supprimé").isNull();
            Navigateur.garder(page, "compte-supprime", ETROIT, LARGE);
        });
        navigateur.parcourir("suppression-second-navigateur", ETROIT, second, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/mon-compte");
            assertThat(page.url()).as("le second navigateur est renvoyé à la connexion")
                    .contains("/connexion?session-fermee");
            PlaywrightAssertions.assertThat(page.locator("#contenu [role=status]"))
                    .hasText(texte("connexion.session-fermee"));
            assertThat(debordement(page)).as("second navigateur après la suppression").isNull();
            Navigateur.garder(page, "second-navigateur-apres-suppression", ETROIT, LARGE);
        });
        navigateur.parcourir("suppression-agenda-du-garage", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin/rendez-vous/agenda?du=" + jourDuRendezVous + "&au=" + jourDuRendezVous);
            PlaywrightAssertions.assertThat(page.locator("tr", new Page.LocatorOptions().setHasText(numero)))
                    .containsText(texte("rdv.annulation.SUPPRESSION_COMPTE"));
            assertThat(debordement(page)).as("agenda après la suppression d'un compte").isNull();
            Navigateur.garder(page, "agenda-annulation-compte-supprime", ETROIT, LARGE);
        });
    }

    /**
     * Suppression du compte suspendue, à 320 et 1280 px : le membre du balayage a des dossiers
     * ouverts au garage. L'écran dit pourquoi, mène aux dossiers, et ne montre pas le formulaire.
     */
    @Test
    @DisplayName("suppression du compte suspendue par un dossier ouvert : la raison, sans formulaire")
    void suppressionSuspendueParUnDossierOuvert() {
        navigateur.parcourir("suppression-suspendue", ETROIT, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/supprimer-mon-compte");
            PlaywrightAssertions.assertThat(page.locator("#contenu"))
                    .containsText("ni terminée ni annulée");
            PlaywrightAssertions.assertThat(page.locator("#motDePasse")).hasCount(0);
            assertThat(debordement(page)).as("suppression suspendue").isNull();
            Navigateur.garder(page, "suppression-suspendue", ETROIT, LARGE);
        });
    }

    /**
     * Remboursement par virement, à 320 et 1280 px (V1003). Mollie refuse le remboursement d'une
     * rétractation : la validation mène à la page du virement, que le garage remplit. Un
     * remboursement accepté échoue ensuite : le client le lit sur sa commande et ne peut pas
     * supprimer son compte, le garage le retrouve depuis la commande et note le virement, puis
     * le client lit le virement. Un compte propre au cas.
     */
    @Test
    @DisplayName("remboursement par virement : refus à la rétractation, remboursement non abouti, garage et client")
    void remboursementParVirement() {
        String email = "navigateur-virement@exemple.be";
        activer(MembresDeTest.membre(email, encodeur.encode(MOT_DE_PASSE), "Martin", "Louise"));
        String administrateur = comptes.get(Role.ADMINISTRATEUR).getEmail();
        UUID piece = jdbc.queryForObject("SELECT reference FROM piece WHERE reference_fabricant = 'IT-NAV-1'", UUID.class);
        UUID aRetracter = commandeDePiecePayee(email, piece);
        UUID nonAboutie = commandeDePiecePayee(email, piece);
        String mollieRetractation = referenceMollie(aRetracter);
        String mollieNonAboutie = referenceMollie(nonAboutie);

        UUID demande;
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                email, null, List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"))));
        try {
            demande = retractationsDuMembre.demander(email, aRetracter, null).getReference();
        } finally {
            SecurityContextHolder.clearContext();
        }
        // Le garage annule l'autre commande, Mollie accepte, puis le remboursement échoue.
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                administrateur, null, List.of(new SimpleGrantedAuthority("ROLE_ADMINISTRATEUR"))));
        try {
            adminRetractations.annulerParLeGarage(nonAboutie, "Pièce en rupture chez le fournisseur", administrateur);
        } finally {
            SecurityContextHolder.clearContext();
        }
        prestataireFictif.programmerStatutDuRemboursement(mollieNonAboutie, EtatRemboursement.Statut.ECHOUE);
        paiements.traiterNotification(mollieNonAboutie);
        String client = connexionDuMembre(email);
        String jour = LocalDate.ofInstant(horloge.instant(), ZoneId.of("Europe/Brussels")).toString();

        navigateur.parcourir("virement-client-non-abouti", ETROIT, client, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/commandes/" + nonAboutie);
            PlaywrightAssertions.assertThat(page.locator("#contenu")).containsText(
                    texte("commande.detail.remboursement-non-abouti", montantDe(nonAboutie)));
            assertThat(debordement(page)).as("commande au remboursement non abouti").isNull();
            Navigateur.garder(page, "commande-remboursement-non-abouti", ETROIT, LARGE);
            page.navigate("/supprimer-mon-compte");
            PlaywrightAssertions.assertThat(page.locator("#contenu"))
                    .containsText(texte("suppression.remboursement-du.explication"));
            PlaywrightAssertions.assertThat(page.locator("#motDePasse")).hasCount(0);
            assertThat(debordement(page)).as("suppression suspendue par un remboursement dû").isNull();
            Navigateur.garder(page, "suppression-remboursement-du", ETROIT, LARGE);
        });

        prestataireFictif.programmerRefusDuRemboursement(mollieRetractation, true);
        try {
            navigateur.parcourir("virement-retractation", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
                Page page = contexte.newPage();
                page.onDialog(boite -> boite.accept());
                page.navigate("/admin/retractations");
                PlaywrightAssertions.assertThat(page.locator("#contenu")).containsText(texte("admin.retractations.echeance-pieces"));
                assertThat(debordement(page)).as("rétractations en attente, échéance du remboursement").isNull();
                Navigateur.garder(page, "retractations-echeance", ETROIT, LARGE);
                page.locator("form[action$='/" + demande + "/valider'] button[type=submit]").click();
                page.waitForURL("**/admin/retractations/" + demande + "/virement");
                PlaywrightAssertions.assertThat(page.locator("#contenu .message-erreur[role=alert]"))
                        .hasText(texte("admin.retractations.prestataire-refus"));
                assertThat(debordement(page)).as("page du virement d'une rétractation").isNull();
                Navigateur.garder(page, "virement-retractation-refus", ETROIT, LARGE);
                noterLeVirement(page, "VIR-NAV-0001", jour);
                page.waitForURL(adresse -> adresse.endsWith("/admin/retractations"));
                PlaywrightAssertions.assertThat(page.locator("#contenu .message-succes")).isVisible();
                Navigateur.garder(page, "virement-retractation-note", ETROIT, LARGE);
            });
        } finally {
            prestataireFictif.programmerRefusDuRemboursement(mollieRetractation, false);
        }

        UUID paiementNonAbouti = jdbc.queryForObject("SELECT reference FROM paiement WHERE reference_mollie = ?",
                UUID.class, mollieNonAboutie);
        navigateur.parcourir("virement-non-abouti-garage", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin/commandes/" + nonAboutie);
            Locator versLePaiement = page.locator("#contenu a[href='/admin/paiements-a-rembourser/" + paiementNonAbouti + "']");
            PlaywrightAssertions.assertThat(versLePaiement).isVisible();
            assertThat(debordement(page)).as("commande au remboursement non abouti, garage").isNull();
            Navigateur.garder(page, "commande-remboursement-non-abouti-garage", ETROIT, LARGE);
            page.navigate("/admin/paiements-a-rembourser");
            assertThat(debordement(page)).as("paiements à rembourser, non abouti").isNull();
            Navigateur.garder(page, "paiements-a-rembourser-non-abouti", ETROIT, LARGE);
            page.navigate("/admin/paiements-a-rembourser/" + paiementNonAbouti);
            PlaywrightAssertions.assertThat(page.locator("#contenu form[action$='/rembourser']")).hasCount(0);
            assertThat(debordement(page)).as("paiement non abouti, virement").isNull();
            Navigateur.garder(page, "paiement-non-abouti-virement", ETROIT, LARGE);
            noterLeVirement(page, "VIR-NAV-0002", jour);
            page.waitForURL(adresse -> adresse.endsWith("/admin/paiements-a-rembourser"));
            PlaywrightAssertions.assertThat(page.locator("#contenu")).containsText("VIR-NAV-0002");
            Navigateur.garder(page, "paiements-a-rembourser-virement-note", ETROIT, LARGE);
        });

        navigateur.parcourir("virement-client-rembourse", ETROIT, client, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/commandes/" + nonAboutie);
            PlaywrightAssertions.assertThat(page.locator("#contenu .alert-info").filter(
                    new Locator.FilterOptions().setHasText(montantDe(nonAboutie)))).not().hasCount(0);
            PlaywrightAssertions.assertThat(page.locator("#contenu")).not().containsText(
                    texte("commande.detail.remboursement-non-abouti", montantDe(nonAboutie)));
            assertThat(debordement(page)).as("commande remboursée par virement").isNull();
            Navigateur.garder(page, "commande-remboursee-par-virement", ETROIT, LARGE);
            page.navigate("/commandes/" + aRetracter);
            assertThat(debordement(page)).as("rétractation remboursée par virement").isNull();
            Navigateur.garder(page, "retractation-remboursee-par-virement", ETROIT, LARGE);
            page.navigate("/supprimer-mon-compte");
            PlaywrightAssertions.assertThat(page.locator("#motDePasse")).hasCount(1);
        });
    }

    private static void noterLeVirement(Page page, String reference, String jour) {
        page.locator("#virement-date").fill(jour);
        page.locator("#virement-reference").fill(reference);
        page.locator("#virement-accord").check();
        page.locator("#virement-date-accord").fill(jour);
        page.locator("form[action$='/virement'] button[type=submit]").click();
    }

    /** Une commande d'une pièce, payée jusqu'à la notification du prestataire. */
    private UUID commandeDePiecePayee(String email, UUID piece) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                email, null, List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"))));
        try {
            panierService.ajouterPiece(email, piece, 1);
            UUID commande = commandeService.passerCommande(email, true, false, null).reference();
            String page = paiements.initierPaiement(commande, email).urlRedirection();
            String chezLePrestataire = page.substring(page.lastIndexOf('/') + 1);
            prestataireFictif.programmerStatut(chezLePrestataire, StatutPaiement.REUSSI);
            paiements.traiterNotification(chezLePrestataire);
            return commande;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String referenceMollie(UUID commande) {
        return jdbc.queryForObject("SELECT p.reference_mollie FROM paiement p JOIN commande c ON c.id = p.commande_id "
                + "WHERE c.reference = ? AND p.statut <> 'ECHOUE'", String.class, commande);
    }

    /** Le montant TVA comprise de la commande, écrit comme sur les écrans. */
    private String montantDe(UUID commande) {
        return FormatageRdv.eurosEcran(jdbc.queryForObject("SELECT montant_tvac FROM commande WHERE reference = ?",
                BigDecimal.class, commande));
    }

    /** Une session de membre ouverte par le formulaire, une par appel : deux appels, deux navigateurs. */
    private String connexionDuMembre(String email) {
        String[] etat = new String[1];
        navigateur.parcourir("connexion-" + email, LARGE, null, contexte -> {
            Page page = contexte.newPage();
            page.navigate("/connexion");
            page.locator("#email").fill(email);
            page.locator("#password").fill(MOT_DE_PASSE);
            page.locator("#password").press("Enter");
            page.waitForURL(adresse -> !adresse.contains("/connexion"));
            etat[0] = contexte.storageState();
        });
        return etat[0];
    }

    /**
     * Travaux ajoutés en attente de l'accord du client (RM-15), à 320 et 1280 px : le garage
     * enregistre la réponse donnée par téléphone, le dossier reprend, et le client lit la trace
     * de sa réponse dans ses notifications.
     */
    @Test
    @DisplayName("réponse du client enregistrée par le garage : formulaire, dossier repris, notification du client")
    void reponseDuClientHorsLigne() {
        Long vehicule = jdbc.queryForObject("INSERT INTO vehicule (reference, membre_id, plaque, marque, modele, "
                + "motorisation) SELECT gen_random_uuid(), id, '1-NAV-REP', 'Peugeot', '308', 'ESSENCE' "
                + "FROM utilisateur WHERE email = 'navigateur-membre@exemple.be' RETURNING id", Long.class);
        UUID dossier = jdbc.queryForObject("INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva) "
                + "VALUES ('INT-NAV-REP', ?, 'PLANIFIEE', 0) RETURNING reference", UUID.class, vehicule);
        UUID piece = jdbc.queryForObject("SELECT reference FROM piece WHERE reference_fabricant = 'IT-NAV-1'", UUID.class);
        enAdministrateur(() -> {
            dossiers.demarrer(dossier, false);
            dossiers.ajouterLignePiece(dossier, piece, 1);
        });

        navigateur.parcourir("reponse-du-client", ETROIT, session(Role.ADMINISTRATEUR), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/admin/interventions/" + dossier);
            PlaywrightAssertions.assertThat(page.locator("#titre-reponse-du-client")).isVisible();
            assertThat(debordement(page)).as("dossier en attente de la réponse du client").isNull();
            Navigateur.garder(page, "dossier-attente-reponse-du-client", ETROIT, LARGE);

            page.locator("#reponse-accord").check();
            page.locator("#moyen-reponse").selectOption("TELEPHONE");
            page.locator("form[action$='/reponse-du-client'] button[type=submit]").click();
            page.waitForURL("**/admin/interventions/" + dossier);
            PlaywrightAssertions.assertThat(page.locator("#contenu"))
                    .containsText(texte("admin.intervention.message.accord-enregistre", "INT-NAV-REP",
                            texte("admin.intervention.reponse.moyen-phrase.TELEPHONE")));
            PlaywrightAssertions.assertThat(page.locator("#titre-reponse-du-client")).hasCount(0);
            assertThat(debordement(page)).as("réponse du client enregistrée").isNull();
            Navigateur.garder(page, "reponse-du-client-enregistree", ETROIT, LARGE);
        });
        navigateur.parcourir("reponse-du-client-membre", ETROIT, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/mes-notifications");
            PlaywrightAssertions.assertThat(page.locator("#contenu"))
                    .containsText(texte("notification.type.DEPASSEMENT_ACCEPTE_PAR_TELEPHONE.corps", "INT-NAV-REP"));
            assertThat(debordement(page)).as("trace de la réponse chez le client").isNull();
            Navigateur.garder(page, "notification-accord-enregistre-membre", ETROIT, LARGE);
        });
    }

    /**
     * Une commande annulée faute de paiement (K23), à 320 et 1280 px : la page dit quand et
     * pourquoi, et ne propose ni rétractation ni garantie pour une commande jamais payée.
     */
    @Test
    @DisplayName("commande annulée faute de paiement : la raison dite, sans rétractation ni garantie (K23)")
    void commandeAnnuleeFauteDePaiement() {
        String email = "navigateur-membre@exemple.be";
        UUID filtre = jdbc.queryForObject("SELECT reference FROM piece WHERE reference_fabricant = 'IT-NAV-1'", UUID.class);
        jdbc.update("DELETE FROM ligne_panier WHERE commande_id IS NULL AND panier_id IN (SELECT p.id FROM panier p "
                + "JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ?)", email);
        UUID[] commande = new UUID[1];
        enTantQue(email, "ROLE_MEMBRE", () -> {
            panierService.ajouterPiece(email, filtre, 1);
            commande[0] = commandeService.passerCommande(email, true, false, null).reference();
        });
        jdbc.update("UPDATE commande SET statut = 'ANNULEE', motif_annulation = 'TIMEOUT_PAIEMENT', "
                + "date_annulation = now() WHERE reference = ?", commande[0]);
        navigateur.parcourir("commande-annulee-faute-de-paiement", LARGE, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/commandes/" + commande[0]);
            PlaywrightAssertions.assertThat(page.locator("main")).containsText("Cette commande a été annulée le");
            PlaywrightAssertions.assertThat(page.locator("main a[href='/retractation/formulaire']")).hasCount(0);
            PlaywrightAssertions.assertThat(page.locator("main a[href='/garantie-legale']")).hasCount(0);
            assertThat(debordement(page)).as("commande annulée faute de paiement").isNull();
            Navigateur.garder(page, "commande-annulee-faute-de-paiement", ETROIT, LARGE);
        });
    }

    /**
     * Les jours réservables aux trois endroits où le client choisit une date (K14), à 320 et
     * 1280 px : réservation ordinaire, récapitulatif d'une commande de prestation (case VI.53
     * avant les jours, puis cochée), choix du rendez-vous après le paiement.
     */
    @Test
    @DisplayName("jours réservables : réservation, récapitulatif avec la case VI.53 avant eux, choix après paiement (K14)")
    void joursReservablesAuxTroisEndroits() {
        String email = "navigateur-membre@exemple.be";
        UUID vidange = jdbc.queryForObject("SELECT reference FROM service WHERE code = 'IT-NAV-P1'", UUID.class);
        jdbc.update("DELETE FROM ligne_panier WHERE commande_id IS NULL AND panier_id IN (SELECT p.id FROM panier p "
                + "JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ?)", email);
        enTantQue(email, "ROLE_MEMBRE", () -> {
            Long ligne = panierService.ajouterService(email, vidange, 1).lignes().get(0).id();
            panierService.choisirVehicule(email, ligne, voitureDesCommandesPayees.getReference());
        });
        try {
            for (int largeur : List.of(ETROIT, LARGE)) {
                navigateur.parcourir("jours-reservables-" + largeur, largeur, session(Role.MEMBRE), contexte -> {
                    Page page = contexte.newPage();

                    page.navigate("/mes-rendez-vous/nouveau");
                    ouvrirLaSectionDe(page, prestation.getReference());
                    page.waitForResponse(reponse -> reponse.url().contains("/mes-rendez-vous/nouveau/jours"),
                            () -> page.locator("#p-" + prestation.getReference()).check());
                    page.locator("#creneaux input[name=debut]").first().waitFor(
                            new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED));
                    PlaywrightAssertions.assertThat(page.locator("#jours")).not().containsText("Prochaine disponibilité");
                    assertThat(debordement(page)).as("jours de la réservation").isNull();
                    assertThat(surUneLigne(page, HEURES)).as("heures de la réservation").isTrue();
                    assertThat(surUneLigne(page, JOURS)).as("jours de la réservation sur une ligne").isTrue();
                    Navigateur.garder(page, "jours-reservation");

                    String voiture = voitureDesCommandesPayees.getReference().toString();
                    page.waitForResponse(reponse -> reponse.url().contains("/commande/creneaux"),
                            () -> page.navigate("/commande"));
                    // La case VI.53 précède les jours : elle fixe le premier jour proposé.
                    assertThat((Boolean) page.evaluate("() => !!(document.querySelector('#renonciationVi53')"
                            + ".compareDocumentPosition(document.querySelector('.jours-reservables')) & 4)")).isTrue();
                    assertThat(debordement(page)).as("jours du récapitulatif").isNull();
                    assertThat(surUneLigne(page, JOURS)).as("jours du récapitulatif sur une ligne").isTrue();
                    assertThat(identifiantsEntiers(page)).as("plaque de la légende entière").isTrue();
                    PlaywrightAssertions.assertThat(page.locator(".jours-reservables").first())
                            .not().containsText("Prochaine disponibilité");
                    Navigateur.garder(page, "jours-recapitulatif");
                    page.waitForResponse(reponse -> reponse.url().contains("/commande/creneaux"),
                            () -> page.locator("#renonciationVi53").check());
                    PlaywrightAssertions.assertThat(page.locator("#jours-" + voiture + " input:checked")).hasCount(1);
                    assertThat(surUneLigne(page, JOURS)).as("jours avec la case VI.53 sur une ligne").isTrue();
                    Navigateur.garder(page, "jours-recapitulatif-vi53");

                    page.navigate("/commandes/" + commandeUneAbsence + "/rendez-vous");
                    page.locator("#creneaux input[name=debut]").first().waitFor(
                            new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED));
                    PlaywrightAssertions.assertThat(page.locator("#jours input[name=date]:checked")).hasCount(1);
                    PlaywrightAssertions.assertThat(page.locator("#jours")).not().containsText("Prochaine disponibilité");
                    assertThat(debordement(page)).as("jours du choix après paiement").isNull();
                    assertThat(surUneLigne(page, HEURES)).as("heures du choix après paiement").isTrue();
                    assertThat(surUneLigne(page, JOURS)).as("jours du choix après paiement sur une ligne").isTrue();
                    assertThat(identifiantsEntiers(page)).as("numéro de commande du titre entier").isTrue();
                    // Le titre se coupait en « com-mande » à 1280 px : aucun titre n'a de césure automatique.
                    assertThat((Boolean) page.evaluate("() => [...document.querySelectorAll('h1, h2, h3')]"
                            + ".every(t => getComputedStyle(t).hyphens !== 'auto')")).as("titres sans césure").isTrue();
                    Navigateur.garder(page, "jours-apres-paiement");
                });
            }
        } finally {
            jdbc.update("DELETE FROM ligne_panier WHERE commande_id IS NULL AND panier_id IN (SELECT p.id FROM panier p "
                    + "JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ?)", email);
        }
    }

    /**
     * L'identifiant, numéro de châssis ou plaque, se lit d'un seul tenant dans chaque valeur du
     * dossier qui le porte : la portion de texte qu'il occupe ne fait qu'un rectangle, donc
     * qu'une ligne.
     */
    private static boolean identifiantSurUneLigne(Page page, String identifiant) {
        return (Boolean) page.evaluate("""
                identifiant => {
                  const textes = [];
                  document.querySelectorAll('#contenu dd').forEach(dd => {
                    const parcours = document.createTreeWalker(dd, NodeFilter.SHOW_TEXT);
                    for (let n = parcours.nextNode(); n; n = parcours.nextNode()) {
                      if (n.textContent.includes(identifiant)) {
                        textes.push(n);
                      }
                    }
                  });
                  return textes.length > 0 && textes.every(texte => {
                    const debut = texte.textContent.indexOf(identifiant);
                    const portion = document.createRange();
                    portion.setStart(texte, debut);
                    portion.setEnd(texte, debut + identifiant.length);
                    return portion.getClientRects().length === 1;
                  });
                }""", identifiant);
    }

    /**
     * Chaque identifiant posé par {@code IdentifiantsInsecables} dans un titre ou une légende
     * tient sur une ligne : « CMD- » et « 2026-0001 » se coupaient à 320 px. Il y en a au moins un.
     */
    private static boolean identifiantsEntiers(Page page) {
        return (Boolean) page.evaluate("""
                () => {
                  const identifiants = [...document.querySelectorAll('h1 .identifiant, h2 .identifiant, legend .identifiant')]
                    .filter(i => i.getClientRects().length > 0);
                  return identifiants.length > 0 && identifiants.every(i => i.getClientRects().length === 1);
                }""");
    }

    private static final String HEURES = "#creneaux .creneau .chiffres";
    private static final String JOURS = ".jour-reservable > span";

    /**
     * Chaque libellé visible tient sur une ligne, dans sa case : « 09:00 - 09:30 » coupé après
     * le tiret se lisait comme deux heures, et « mar. 22 / déc. » passait à la ligne à 1280 px.
     * Les jours d'une semaine repliée, sans dimension, ne comptent pas.
     */
    private static boolean surUneLigne(Page page, String libelles) {
        return (Boolean) page.evaluate("""
                selecteur => {
                  const visibles = [...document.querySelectorAll(selecteur)].filter(l => l.getClientRects().length > 0);
                  return visibles.length > 0 && visibles.every(l => {
                    const taille = parseFloat(getComputedStyle(l).fontSize);
                    const libelle = l.getBoundingClientRect();
                    const caseEntiere = l.parentElement.getBoundingClientRect();
                    return libelle.height < 2 * taille && libelle.left >= caseEntiere.left && libelle.right <= caseEntiere.right;
                  });
                }""", libelles);
    }

    /**
     * Le récapitulatif d'un panier dont le prix a changé au catalogue depuis l'ajout, à 320 et
     * 1280 px : le message qui dit l'ancien et le nouveau prix, au-dessus du total au prix du jour.
     */
    @Test
    @DisplayName("récapitulatif : un prix changé au catalogue depuis l'ajout est dit avant la validation")
    void prixRevuAuRecapitulatif() {
        String email = "navigateur-membre@exemple.be";
        jdbc.update("DELETE FROM ligne_panier WHERE panier_id IN (SELECT p.id FROM panier p JOIN utilisateur u "
                + "ON u.id = p.membre_id WHERE u.email = ?)", email);
        UUID filtre = jdbc.queryForObject("SELECT reference FROM piece WHERE reference_fabricant = 'IT-NAV-1'", UUID.class);
        enTantQue(email, "ROLE_MEMBRE", () -> panierService.ajouterPiece(email, filtre, 1));
        jdbc.update("UPDATE piece SET prix_htva = prix_htva + 5 WHERE reference_fabricant = 'IT-NAV-1'");
        try {
            navigateur.parcourir("prix-revu", ETROIT, session(Role.MEMBRE), contexte -> {
                Page page = contexte.newPage();
                page.navigate("/commande");
                PlaywrightAssertions.assertThat(page.locator("#contenu")).containsText("Le prix de Filtre du navigateur est passé de");
                assertThat(debordement(page)).as("prix revu au récapitulatif").isNull();
                Navigateur.garder(page, "recapitulatif-prix-revu", ETROIT, LARGE);
            });
        } finally {
            jdbc.update("UPDATE piece SET prix_htva = prix_htva - 5 WHERE reference_fabricant = 'IT-NAV-1'");
            jdbc.update("DELETE FROM ligne_panier WHERE panier_id IN (SELECT p.id FROM panier p JOIN utilisateur u "
                    + "ON u.id = p.membre_id WHERE u.email = ?)", email);
        }
    }

    /**
     * La rétractation d'une prestation dont le client a demandé l'exécution pendant le délai,
     * à 320 et 1280 px : la page dit la part due après le début des travaux et la fin du droit.
     */
    @Test
    @DisplayName("rétractation après une demande d'exécution : la limite du droit est dite, articles cités")
    void retractationAvecDemandeDExecution() {
        navigateur.parcourir("retractation-execution-demandee", ETROIT, session(Role.MEMBRE), contexte -> {
            Page page = contexte.newPage();
            page.navigate("/commandes/" + commandeSansRendezVous + "/annulation");
            PlaywrightAssertions.assertThat(page.locator("#contenu")).containsText("CDE, art. VI.51, § 3");
            assertThat(debordement(page)).as("rétractation avec demande d'exécution").isNull();
            Navigateur.garder(page, "retractation-execution-demandee", ETROIT, LARGE);
        });
    }

    /**
     * Le véhicule d'une prestation du panier s'enregistre au changement du menu, sans bouton,
     * à 320 et 1280 px. Sans script, le bouton « Choisir » envoie le formulaire.
     */
    @Test
    @DisplayName("panier : le véhicule d'une prestation s'enregistre au changement du menu, le bouton reste sans script")
    void vehiculeDuPanierAuChangement() {
        String email = "navigateur-membre@exemple.be";
        String videLePanier = "DELETE FROM ligne_panier WHERE panier_id IN (SELECT p.id FROM panier p "
                + "JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ?)";
        jdbc.update(videLePanier, email);
        enTantQue(email, "ROLE_MEMBRE", () -> panierService.ajouterService(email, prestation.getReference(), 1));
        String plaque = voitureDesCommandesPayees.getPlaque();
        try {
            navigateur.parcourir("vehicule-du-panier", ETROIT, session(Role.MEMBRE), contexte -> {
                Page page = contexte.newPage();
                page.navigate("/panier");
                PlaywrightAssertions.assertThat(page.locator("#contenu form button:has-text('Choisir')")).hasCount(0);
                page.locator("#contenu select[name=vehicule]").first().selectOption(
                        new SelectOption().setLabel(voitureDesCommandesPayees.designation()));
                PlaywrightAssertions.assertThat(page.locator("#contenu")).containsText(texte("panier.message.vehicule"));
                assertThat(jdbc.queryForObject("SELECT v.plaque FROM ligne_panier l JOIN vehicule v ON v.id = l.vehicule_id "
                        + "JOIN panier p ON p.id = l.panier_id JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ?",
                        String.class, email)).isEqualTo(plaque);
                assertThat(debordement(page)).as("véhicule choisi au panier").isNull();
                Navigateur.garder(page, "panier-vehicule-enregistre", ETROIT, LARGE);
            });
            navigateur.parcourir("vehicule-du-panier-sans-script", ETROIT, session(Role.MEMBRE), false, contexte -> {
                Page page = contexte.newPage();
                page.navigate("/panier");
                PlaywrightAssertions.assertThat(page.locator("#contenu form button:has-text('Choisir')").first()).isVisible();
                Navigateur.garder(page, "panier-vehicule-sans-script", ETROIT, LARGE);
            });
        } finally {
            jdbc.update(videLePanier, email);
        }
    }

    /** Déroule une action du service sous l'identité de l'administrateur, dans une transaction. */
    private void enAdministrateur(Runnable action) {
        enTantQue("navigateur-admin@exemple.be", "ROLE_ADMINISTRATEUR", action);
    }

    /** Déroule une action du service sous une identité, dans une transaction. */
    private void enTantQue(String email, String role, Runnable action) {
        var precedent = SecurityContextHolder.getContext();
        var contexte = SecurityContextHolder.createEmptyContext();
        var roles = List.of(new SimpleGrantedAuthority(role));
        contexte.setAuthentication(new UsernamePasswordAuthenticationToken(
                new User(email, "n/a", roles), "n/a", roles));
        SecurityContextHolder.setContext(contexte);
        try {
            transactions.executeWithoutResult(statut -> action.run());
        } finally {
            SecurityContextHolder.setContext(precedent);
        }
    }

    /** Le texte d'une clé, en français comme le navigateur des tests. */
    private String texte(String cle, Object... arguments) {
        return messages.getMessage(cle, arguments, Locale.FRENCH);
    }

    /**
     * Les violations qui ne font pas échouer la build, dans un fichier que le rapport du
     * lot reprend. Vide de violations, le fichier le dit : son absence signifierait que
     * le balayage n'a pas tourné.
     */
    private void ecrireLeRapportDAccessibilite() throws IOException {
        StringBuilder rapport = new StringBuilder("# Violations axe-core non bloquantes\n\n")
                .append("Règles " + String.join(", ", ETIQUETTES_WCAG) + ". Les violations critical et serious font échouer la build ")
                .append("et ne figurent pas ici.\n\n");
        if (violationsMineures.isEmpty()) {
            rapport.append("Aucune.\n");
        }
        violationsMineures.forEach((regle, ecrans) -> {
            rapport.append("## ").append(regle).append("\n\n");
            ecrans.forEach(ecran -> rapport.append("- ").append(ecran).append('\n'));
            rapport.append('\n');
        });
        Files.createDirectories(Navigateur.SORTIE);
        Files.writeString(Navigateur.SORTIE.resolve("accessibilite-axe.md"), rapport, StandardCharsets.UTF_8);
    }
}
