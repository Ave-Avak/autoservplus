package be.autoservplus.demonstration;

import be.autoservplus.common.numerotation.CompteurAnnuel;
import be.autoservplus.common.numerotation.TypeCompteur;
import be.autoservplus.facturation.repository.AvoirRepository;
import be.autoservplus.facturation.repository.FactureRepository;
import be.autoservplus.facturation.service.GenerateurNumeroAvoir;
import be.autoservplus.facturation.service.GenerateurNumeroFacture;
import be.autoservplus.facturation.service.PdfAvoirService;
import be.autoservplus.facturation.service.PdfFactureService;
import be.autoservplus.avis.service.dto.SyntheseAvis;
import be.autoservplus.galerie.service.dto.PhotoVue;
import be.autoservplus.identite.mfa.Base32;
import be.autoservplus.identite.mfa.Totp;
import be.autoservplus.identite.service.SecondFacteurDemonstration;
import be.autoservplus.identite.web.PageArrivee;
import be.autoservplus.intervention.service.GenerateurNumeroIntervention;
import be.autoservplus.reservation.service.GenerateurNumeroRdv;
import be.autoservplus.stockage.service.DimensionsImage;
import be.autoservplus.support.AccesDeDemonstration;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.service.GenerateurNumeroCommande;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * La graine de démonstration, jouée sur une base vierge par l'application elle-même, sous
 * le profil {@code demo}.
 *
 * <p>Les fichiers de {@code db/demo} ne sont chargés que sous ce profil. Sans ce test, une
 * colonne {@code NOT NULL} sans défaut ou un CHECK resserré dans {@code db/migration}
 * casserait la graine sans qu'aucune build ne le dise, et on ne le verrait qu'au démarrage
 * de la démonstration, ou au gel en régénérant le dump. Le contexte démarre ici comme sur
 * un poste de démonstration : Flyway lit les deux dossiers, et les composants propres au
 * profil s'exécutent ({@code SecondFacteurDemonstration}).</p>
 *
 * <p>Le profil est posé par {@code spring.profiles.active} et non par
 * {@code @ActiveProfiles}, qui s'ajouterait au {@code dev} par défaut
 * d'{@code application.yml} : le test tournerait alors sous deux profils, ce que la
 * démonstration ne fait jamais.</p>
 *
 * <p>L'archive des factures et la racine des médias pointent vers un dossier temporaire :
 * les PDF composés ici n'arrivent pas dans le {@code ./data} du dossier de travail. Il est
 * supprimé après la classe.</p>
 *
 * <p>L'ordre des cas est fixé, le compte des lignes en premier. Les cas suivants se
 * connectent, tirent des numéros et composent des PDF : une connexion peut écrire au
 * journal de sécurité, et le compte doit lire la graine seule, quel que soit l'ordre
 * que JUnit choisirait.</p>
 */
@SpringBootTest(properties = "spring.profiles.active=demo")
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Graine de démonstration sur une base vierge, sous le profil demo (intégration)")
class GraineDemonstrationIT extends SocleIntegration {

    private static final Path DOSSIER = dossierTemporaire();

    /** Domaine réservé aux essais (RFC 2606) : aucune adresse de la graine ne peut joindre quelqu'un. */
    private static final String DOMAINE_RESERVE = ".test";

    /**
     * Domaine des comptes anonymisés, réservé lui aussi (RFC 2606), tel que l'écrit
     * {@code SuppressionCompteService}.
     */
    private static final String DOMAINE_ANONYMISE = "@supprime.invalid";

    /**
     * Seule exception au domaine réservé : l'administrateur de V10, suspendu par V45 hors
     * du profil {@code demo} et par V910 sous ce profil.
     */
    private static final String ADMINISTRATEUR_DE_V10 = "admin@autoservplus.be";

    /** Administrateur de la démonstration (V910), dont le README donne l'adresse. */
    private static final String ADMINISTRATEUR_DE_LA_GRAINE = AccesDeDemonstration.ADMINISTRATEUR;

    private static final Pattern LIGNE_DE_COMPTE = Pattern.compile("^\\| [^|]+ \\| `([^`]+)` \\|$");
    private static final Pattern EMPREINTE_COUT_12 = Pattern.compile("^\\$2[aby]\\$12\\$.{53}$");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mvc;
    @Autowired private Clock horloge;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private FactureRepository factures;
    @Autowired private AvoirRepository avoirs;
    @Autowired private PdfFactureService pdfFactures;
    @Autowired private PdfAvoirService pdfAvoirs;
    @Autowired private GenerateurNumeroCommande numerosCommande;
    @Autowired private GenerateurNumeroIntervention numerosIntervention;
    @Autowired private GenerateurNumeroRdv numerosRdv;
    @Autowired private GenerateurNumeroFacture numerosFacture;
    @Autowired private GenerateurNumeroAvoir numerosAvoir;
    @Autowired private CompteurAnnuel compteurs;

    /** Règles SQL de la graine, partagées avec le jeu à heure décalée. */
    private ReglesDeLaGraine regles() {
        return new ReglesDeLaGraine(jdbc);
    }

    @AfterAll
    static void supprimerLeDossierTemporaire() throws IOException {
        FileSystemUtils.deleteRecursively(DOSSIER);
    }

    @DynamicPropertySource
    static void dossiersTemporaires(DynamicPropertyRegistry registre) {
        registre.add("autoservplus.facturation.archive", () -> DOSSIER.resolve("factures").toString());
        registre.add("autoservplus.stockage.racine", () -> DOSSIER.resolve("medias").toString());
    }

    @Test
    @Order(2)
    @DisplayName("chaque fichier de db/migration et de db/demo est appliqué, sans échec")
    void toutesLesMigrationsSontAppliquees() throws IOException {
        regles().toutesLesMigrationsSontAppliquees();
    }

    @Test
    @Order(1)
    @DisplayName("chaque table porte le nombre de lignes attendu, et aucune table n'est oubliée")
    void lignesParTable() {
        regles().lignesParTable();
    }

    /**
     * Règle des prix de la démonstration : les pièces de la composition achetées au catalogue
     * plus la pose seule coûtent plus que le forfait, qui coûte plus que la pose seule. La pose
     * seule n'est proposée que lorsque les pièces de la composition dépassent 20,00 €. Prix
     * comparés TVA comprise, tels que le site les affiche.
     */
    @Test
    @Order(8)
    @DisplayName("pièces plus pose seule, puis forfait, puis pose seule : ordre strict sur chaque prestation")
    void ordreDesPrixDesForfaits() {
        List<Map<String, Object>> forfaits = jdbc.queryForList("""
                SELECT s.code,
                       round(s.prix_htva * (1 + s.taux_tva / 100), 2) AS forfait,
                       round(s.prix_pose_seule_htva * (1 + s.taux_tva / 100), 2) AS pose_seule,
                       coalesce(sum(cp.quantite * round(p.prix_htva * (1 + p.taux_tva / 100), 2)), 0) AS pieces
                FROM service s
                LEFT JOIN composition_prestation cp ON cp.service_id = s.id
                LEFT JOIN piece p ON p.id = cp.piece_id
                WHERE s.actif AND s.unite = 'FORFAIT'
                GROUP BY s.code, s.prix_htva, s.prix_pose_seule_htva, s.taux_tva
                """);
        assertThat(forfaits).isNotEmpty();
        List<String> ecarts = new ArrayList<>();
        for (Map<String, Object> ligne : forfaits) {
            BigDecimal forfait = (BigDecimal) ligne.get("forfait");
            BigDecimal poseSeule = (BigDecimal) ligne.get("pose_seule");
            BigDecimal pieces = (BigDecimal) ligne.get("pieces");
            boolean proposable = pieces.compareTo(new BigDecimal("20.00")) > 0;
            if ((poseSeule != null) != proposable) {
                ecarts.add(ligne.get("code") + " : pose seule " + poseSeule + " pour " + pieces + " € de pièces");
            } else if (poseSeule != null && !(pieces.add(poseSeule).compareTo(forfait) > 0
                    && forfait.compareTo(poseSeule) > 0)) {
                ecarts.add(ligne.get("code") + " : pièces " + pieces + ", pose seule " + poseSeule
                        + ", forfait " + forfait);
            }
        }
        assertThat(ecarts).isEmpty();
    }

    @Test
    @Order(5)
    @DisplayName("le prochain numéro de chaque document est libre après la graine")
    void numerosLibresApresLaGraine() {
        Map<String, String> prochains = new LinkedHashMap<>();
        // Facture, note de crédit, devis et fil passent par un compteur qui exige une
        // transaction. Elle est annulée : le compteur garde sa valeur, et le compte des
        // lignes reste celui de la graine pour les autres cas de la classe.
        TransactionTemplate annulee = new TransactionTemplate(transactions);
        annulee.executeWithoutResult(etat -> {
            prochains.put("commande", numerosCommande.prochain());
            prochains.put("intervention", numerosIntervention.prochain());
            prochains.put("rdv", numerosRdv.prochain());
            prochains.put("facture", numerosFacture.prochain().valeur());
            prochains.put("avoir", numerosAvoir.prochain().valeur());
            prochains.put("devis", compteurs.prochainNumero(TypeCompteur.DEVIS));
            prochains.put("conversation", compteurs.prochainNumero(TypeCompteur.FIL));
            etat.setRollbackOnly();
        });

        prochains.forEach((table, numero) -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM " + table + " WHERE numero = ?", Long.class, numero))
                .as("numéro %s déjà porté par la graine dans %s", numero, table)
                .isZero());
    }

    @Test
    @Order(6)
    @DisplayName("chaque facture et chaque note de crédit de la graine se compose en PDF")
    void documentsDeLaGraineEnPdf() {
        List<String> composes = new ArrayList<>();
        // Une transaction par document, comme la requête qui le sert : la composition
        // lit la commande ou l'intervention par des associations paresseuses.
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        transaction.execute(etat -> factures.findAll()).forEach(lue -> transaction.executeWithoutResult(etat -> {
            var facture = factures.findById(lue.getId()).orElseThrow();
            assertThat(new String(pdfFactures.pdfDe(facture), 0, 5, StandardCharsets.US_ASCII))
                    .as("PDF de la facture %s", facture.getNumero()).isEqualTo("%PDF-");
            composes.add(facture.getNumero());
        }));
        transaction.execute(etat -> avoirs.findAll()).forEach(lu -> transaction.executeWithoutResult(etat -> {
            var avoir = avoirs.findById(lu.getId()).orElseThrow();
            assertThat(new String(pdfAvoirs.pdfDe(avoir), 0, 5, StandardCharsets.US_ASCII))
                    .as("PDF de la note de crédit %s", avoir.getNumero()).isEqualTo("%PDF-");
            composes.add(avoir.getNumero());
        }));

        assertThat(composes).hasSize(Math.toIntExact(
                regles().lignesAttendues().get("facture") + regles().lignesAttendues().get("avoir")));
    }

    @Test
    @Order(7)
    @DisplayName("chaque compte nommé au README se connecte, second facteur compris")
    void comptesDuReadmeSeConnectent() throws Exception {
        List<String> adresses = adressesDuReadme(Files.readAllLines(Path.of("README.md"), StandardCharsets.UTF_8));
        // Le README ne donne que les adresses : les accès sont communiqués sur demande.
        Map<String, String> motsDePasse = AccesDeDemonstration.motsDePasseParAdresse();
        byte[] secret = Base32.decoder(SecondFacteurDemonstration.SECRET_PUBLIE);
        assertThat(adresses).as("comptes du README, ceux de la graine et eux seuls")
                .containsExactlyInAnyOrderElementsOf(motsDePasse.keySet());
        assertThat(jdbc.queryForObject("SELECT statut FROM utilisateur WHERE email = ?", String.class,
                ADMINISTRATEUR_DE_V10)).as("administrateur de V10 suspendu sous la graine").isEqualTo("SUSPENDU");

        for (String adresse : adresses) {
            MvcResult motDePasse = mvc.perform(post("/connexion").with(csrf())
                            .param("email", adresse).param("password", motsDePasse.get(adresse)))
                    .andExpect(status().is3xxRedirection())
                    .andReturn();
            MockHttpSession session = (MockHttpSession) motDePasse.getRequest().getSession(false);
            String destination = motDePasse.getResponse().getRedirectedUrl();

            if ("/connexion/etape/second-facteur".equals(destination)) {
                destination = mvc.perform(post("/connexion/etape/second-facteur").session(session).with(csrf())
                                .param("code", Totp.code(secret, Totp.pasDe(horloge.instant()))))
                        .andExpect(status().is3xxRedirection())
                        .andReturn().getResponse().getRedirectedUrl();
            }

            assertThat(destination).as("arrivée de %s", adresse)
                    .isIn(PageArrivee.MEMBRE, PageArrivee.BACK_OFFICE);
            mvc.perform(get(destination).session(session)).andExpect(status().isOk());
        }
    }

    @Test
    @Order(4)
    @DisplayName("chaque photo de la graine a ses deux fichiers, aux dimensions déclarées, et ses trois textes")
    void photosAvecLeurFichier() {
        Path racine = DOSSIER.resolve("medias");
        List<Map<String, Object>> photos = jdbc.queryForList("""
                SELECT chemin, chemin_vignette, largeur, hauteur, texte_alt_nl, texte_alt_en FROM photo
                """);

        assertThat(photos).hasSize(Math.toIntExact(regles().lignesAttendues().get("photo")));
        assertThat(photos).allSatisfy(photo -> {
            Path original = racine.resolve((String) photo.get("chemin"));
            Path vignette = racine.resolve((String) photo.get("chemin_vignette"));
            assertThat(original).isRegularFile();
            assertThat(vignette).isRegularFile();
            assertThat(DimensionsImage.lire(Files.readAllBytes(original)))
                    .as("dimensions déclarées de %s", original.getFileName())
                    .contains(new DimensionsImage((Integer) photo.get("largeur"), (Integer) photo.get("hauteur")));
            assertThat(DimensionsImage.lire(Files.readAllBytes(vignette)))
                    .contains(new DimensionsImage(PhotoVue.LARGEUR_VIGNETTE, 360));
            assertThat((String) photo.get("texte_alt_nl")).isNotBlank();
            assertThat((String) photo.get("texte_alt_en")).isNotBlank();
        });
    }

    @Test
    @Order(9)
    @DisplayName("une pièce sans photo propre montre le visuel de sa catégorie, servi avec sa vignette")
    void visuelDeCategorieSurLaFiche() throws Exception {
        String piece = jdbc.queryForObject("""
                SELECT p.reference::text FROM piece p JOIN categorie c ON c.id = p.categorie_id
                 WHERE p.reference_fabricant = 'BB-P020' AND c.code = 'P_BATTERIE'
                """, String.class);
        String visuel = jdbc.queryForObject("""
                SELECT ph.reference::text FROM photo ph JOIN categorie c ON c.id = ph.categorie_id
                 WHERE c.code = 'P_BATTERIE'
                """, String.class);

        String fiche = mvc.perform(get("/pieces/{r}", piece)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(fiche).contains("/images/galerie/" + visuel + "/vignette 480w");
        mvc.perform(get("/images/galerie/{p}", visuel)).andExpect(status().isOk());
        mvc.perform(get("/images/galerie/{p}/vignette", visuel)).andExpect(status().isOk());

        // Dans la liste, rien ne se répète de carte en carte : chaque photo affichée est la
        // photo propre d'un article, et une carte sans photo n'a aucun visuel, sa catégorie
        // en texte au-dessus du nom.
        String liste = mvc.perform(get("/pieces")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(liste).doesNotContain("/images/galerie/" + visuel);
        Document cartes = Jsoup.parse(liste);
        List<String> sources = cartes.select(".carte-article__image").eachAttr("src");
        assertThat(sources).doesNotHaveDuplicates();
        List<Element> sansPhoto = cartes.select(".carte-article:not(:has(.carte-article__image))");
        assertThat(sansPhoto).isNotEmpty().allSatisfy(carte -> {
            assertThat(carte.select("svg, img")).isEmpty();
            Element corps = carte.selectFirst(".carte-article__corps");
            assertThat(corps).isNotNull();
            assertThat(corps.child(0).hasClass("carte-article__categorie")).isTrue();
            assertThat(corps.child(1).hasClass("carte-article__nom")).isTrue();
        });
    }

    @Test
    @Order(14)
    @DisplayName("liste des prestations : première vignette en priorité, les autres différées, 480 px au téléphone")
    void vignettesDeLaListe() throws Exception {
        String liste = mvc.perform(get("/services")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Element> images = Jsoup.parse(liste).select(".carte-article__image");
        assertThat(images).hasSizeGreaterThan(3);
        assertThat(images.get(0).attr("fetchpriority")).isEqualTo("high");
        assertThat(images.get(0).hasAttr("loading")).isFalse();
        assertThat(images.subList(1, images.size())).allSatisfy(image ->
                assertThat(image.attr("loading")).isEqualTo("lazy"));
        assertThat(images).allSatisfy(image -> {
            assertThat(image.attr("sizes")).endsWith(" 274px");
            assertThat(image.hasAttr("width") && image.hasAttr("height")).isTrue();
        });
    }

    @Test
    @Order(13)
    @DisplayName("articles rangés : joint et bouchon de vidange au moteur, chaînes à neige à l'hiver")
    void articlesRanges() {
        assertThat(jdbc.queryForList("""
                SELECT c.code FROM piece p JOIN categorie c ON c.id = p.categorie_id
                WHERE p.reference_fabricant IN ('BB-P005', 'BB-P006') ORDER BY p.reference_fabricant""", String.class))
                .containsExactly("P_MOTEUR", "P_MOTEUR");
        assertThat(jdbc.queryForObject("""
                SELECT c.code FROM piece p JOIN categorie c ON c.id = p.categorie_id
                WHERE p.reference_fabricant = 'BB-A025'""", String.class)).isEqualTo("A_HIVER");
    }

    @Test
    @Order(13)
    @DisplayName("avis de la graine : note sur les cartes à partir de trois avis, moyenne de 4,2 à l'accueil")
    void avisDeLaGraine() throws Exception {
        // Le nombre d'avis par prestation dépend de l'heure où la graine est jouée, pas leur
        // total. V924 range les rendez-vous de V923 par leur début avant now(), et V923 les pose
        // à heure fixe d'un jour relatif au déploiement : jouée à 2 h ou à 15 h, la graine compte
        // un rendez-vous du jour de plus ou de moins parmi les passés, et tous les rangs glissent.
        // V929 retient les dossiers par rang, donc pas les mêmes, ni les mêmes prestations. Leur
        // nombre, la note et la publication suivent le rang de dépôt et ne changent pas : 164
        // avis publiés, 4,2 de moyenne. Le test vérifie ce que les cartes tirent des avis de la
        // base, et non une répartition figée, trouvée fausse un dimanche à 2 h.
        Map<String, Long> avisParPrestation = jdbc.queryForList("""
                SELECT s.libelle, count(*) AS nombre FROM avis a JOIN service s
                    ON EXISTS (SELECT 1 FROM ligne_intervention l WHERE l.intervention_id = a.intervention_id
                               AND l.service_id = s.id)
                WHERE a.publie GROUP BY s.libelle""").stream()
                .collect(Collectors.toMap(l -> (String) l.get("libelle"), l -> (Long) l.get("nombre")));
        // Chaque avis porte sur une intervention terminée de son auteur, règle de dépôt du module.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM avis a
                JOIN intervention i ON i.id = a.intervention_id
                JOIN vehicule v ON v.id = i.vehicule_id
                WHERE i.statut <> 'TERMINEE' OR v.membre_id <> a.membre_id""", Long.class)).isZero();

        Document liste = Jsoup.parse(mvc.perform(get("/services").header("Accept-Language", "fr")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        Map<String, String> notes = new HashMap<>();
        for (Element carte : liste.select(".carte-article")) {
            Element note = carte.selectFirst(".carte-article__note");
            if (note != null) {
                notes.put(carte.selectFirst(".carte-article__nom").text(), note.text());
            }
        }
        // Une carte montre la note de sa prestation à partir de trois avis publiés, avec leur
        // nombre, et seulement alors. La graine en volume en porte sur presque toutes.
        for (Element carte : liste.select(".carte-article")) {
            String nom = carte.selectFirst(".carte-article__nom").text();
            long nombre = avisParPrestation.getOrDefault(nom, 0L);
            if (nombre >= SyntheseAvis.SEUIL_DE_LA_NOTE) {
                assertThat(notes.get(nom)).as(nom).matches("\\d(,\\d)? sur 5 \\(" + nombre + " avis\\)");
            } else {
                assertThat(notes).as(nom).doesNotContainKey(nom);
            }
        }
        assertThat(notes).hasSizeGreaterThanOrEqualTo(20);

        String accueil = mvc.perform(get("/").header("Accept-Language", "fr")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(accueil).contains("4,2 sur 5").contains("164 avis publiés.");

        // V1008 : chaque avis de la graine prend la langue préférée de son auteur, et l'accueil
        // en français pose lang sur l'avis d'un auteur d'une autre langue (WCAG 3.1.2).
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM avis a JOIN utilisateur u ON u.id = a.membre_id
                WHERE a.langue IS DISTINCT FROM u.langue""", Long.class)).isZero();
        Document page = Jsoup.parse(accueil);
        for (Element texte : page.select(".avis-client__texte")) {
            assertThat(texte.attr("lang")).as("lang d'un avis de l'accueil").isIn("", "nl", "en");
        }
    }

    @Test
    @Order(12)
    @DisplayName("tarifs de l'accueil : six forfaits rangés de 1 à 6, la vidange en premier")
    void prestationsDeLAccueil() {
        assertThat(jdbc.queryForList(
                "SELECT code FROM service WHERE ordre_vitrine IS NOT NULL ORDER BY ordre_vitrine", String.class))
                .containsExactly("VIDANGE_STD", "REVISION_ANNUELLE", "PLAQUETTES_AV", "RECHARGE_CLIM",
                        "MONTAGE_PNEU", "DIAG_ELEC");
    }

    @Test
    @Order(11)
    @DisplayName("le plan du quartier est livré en WebP, en deux tailles")
    void planDuQuartier() throws IOException {
        Map<String, DimensionsImage> attendus = Map.of(
                "plan-quartier.webp", new DimensionsImage(1024, 768),
                "plan-quartier-480.webp", new DimensionsImage(PhotoVue.LARGEUR_VIGNETTE, 360));
        for (Map.Entry<String, DimensionsImage> attendu : attendus.entrySet()) {
            Resource fichier = new PathMatchingResourcePatternResolver()
                    .getResource("classpath:demonstration/plan/" + attendu.getKey());
            assertThat(fichier.exists()).as(attendu.getKey()).isTrue();
            assertThat(DimensionsImage.lire(fichier.getContentAsByteArray())).contains(attendu.getValue());
        }
    }

    @Test
    @Order(10)
    @DisplayName("sous le profil demo, les mentions légales disent d'où viennent les photos")
    void mentionDesPhotos() throws Exception {
        String page = mvc.perform(get("/mentions-legales").locale(Locale.FRENCH)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(page).contains("licence Unsplash").contains("docs/credits-photos.md");
    }

    @Test
    @Order(10)
    @DisplayName("sous le profil demo, la page de contact montre le plan fictif, servi par l'application")
    void planDeLaPageDeContact() throws Exception {
        String page = mvc.perform(get("/contact").locale(Locale.FRENCH)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(page).contains("src=\"/images/plan/plan-quartier.webp\"").contains("Plan fictif")
                .contains("contributeurs d&#39;OpenStreetMap");

        mvc.perform(get("/images/plan/plan-quartier-480.webp")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("factures et notes de crédit : une suite continue par exercice, dans l'ordre des dates (V990, V992)")
    void numerosDansLOrdreDesDates() {
        regles().numerosDansLOrdreDesDates();
    }

    @Test
    @DisplayName("chaque compteur annuel a une ligne par année émise, au dernier numéro émis")
    void compteursSurLesDocuments() {
        regles().compteursSurLesDocuments();
    }

    @Test
    @DisplayName("sous demo, aucune réponse ne s'indexe : page, refus de la sécurité et PDF portent X-Robots-Tag")
    void aucuneReponseIndexee() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"));
        mvc.perform(get("/admin").with(user("membre-de-passage@exemple.be").roles("MEMBRE")))
                .andExpect(status().isForbidden())
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"));
        mvc.perform(get("/retractation/formulaire/pdf"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"));
    }

    @Test
    @DisplayName("rétractations en attente : demandées de un à cinq jours avant le déploiement, dans les quatorze jours de la remise (V999_1)")
    void retractationsEnAttenteRecentes() {
        // Une demande en attente depuis trois semaines montrerait au jury un garage en retard sur
        // le remboursement dû sous quatorze jours.
        List<Map<String, Object>> enAttente = jdbc.queryForList("""
                SELECT (now() AT TIME ZONE 'Europe/Brussels')::date - (d.date_demande AT TIME ZONE 'Europe/Brussels')::date AS age,
                       (d.date_demande AT TIME ZONE 'Europe/Brussels')::date - c.date_remise AS depuis_la_remise
                  FROM demande_annulation d JOIN commande c ON c.id = d.commande_id
                 WHERE d.statut = 'EN_ATTENTE'""");
        assertThat(enAttente).isNotEmpty().allSatisfy(demande -> {
            assertThat(((Number) demande.get("age")).intValue()).isBetween(1, 5);
            assertThat(((Number) demande.get("depuis_la_remise")).intValue()).isBetween(0, 14);
        });
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN commande c ON c.numero = n.corps
                  JOIN demande_annulation d ON d.commande_id = c.id AND d.statut = 'EN_ATTENTE'
                 WHERE n.type = 'RETRACTATION_DEMANDEE' AND n.date_envoi <> d.date_demande""", Long.class))
                .as("notification de la demande au jour de la demande").isZero();
    }

    @Test
    @DisplayName("aucune commande payée sans facture : la reprise des factures n'a rien à émettre sur la démonstration")
    void aucuneCommandePayeeSansFacture() {
        // La reprise lit la même requête : une commande de la graine qu'elle trouverait recevrait
        // une facture au premier passage après la bascule, numérotée au jour de la bascule.
        Instant maintenant = jdbc.queryForObject("SELECT now()", Timestamp.class).toInstant();
        assertThat(factures.commandesPayeesSansFacture(maintenant.plusSeconds(1)))
                .as("commandes payées de la graine sans facture").isEmpty();
    }

    @Test
    @DisplayName("gestes du garage dans ses heures d'ouverture, gestes du client entre 7 h et 22 h (V992)")
    void heuresDesGestes() {
        regles().heuresDesGestes();
    }

    @Test
    @DisplayName("aucun horodatage dans le futur, toutes tables confondues, hors début, fin et échéances (V999)")
    void aucunHorodatageDansLeFutur() {
        regles().aucunHorodatageDansLeFutur();
    }

    @Test
    @DisplayName("champs d'audit à la date métier, un dossier ouvert par véhicule, créneau fermé pendant le paiement (V994, V996)")
    void auditEtDossiersCredibles() throws Exception {
        regles().auditEtCreneauPerdu();
        String aPlanifier = mvc.perform(get("/admin/commandes-a-planifier")
                        .with(user(ADMINISTRATEUR_DE_LA_GRAINE).roles("ADMINISTRATEUR")).header("Accept-Language", "fr"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(aPlanifier).contains("Créneau choisi perdu")
                .contains(jdbc.queryForObject("SELECT numero FROM commande WHERE created_by = 'demo-v994'", String.class));
    }

    @Test
    @DisplayName("l'activité de la graine court jusqu'au jour du déploiement : factures, notes de crédit, nouveaux clients")
    void activiteJusquAuDeploiement() {
        regles().activiteJusquAuDeploiement();
    }

    @Test
    @DisplayName("les notifications de la graine mènent à leur objet, sauf le message de V900 dont le fil ne se retrouve pas (V918, V931)")
    void notificationsDeLaGraineAvecLeurObjet() {
        regles().notificationsAvecLeurObjet();
    }

    @Test
    @DisplayName("un rendez-vous absent ou honoré de la graine est dans le passé, quel que soit le jour du déploiement")
    void rendezVousPassesDansLePasse() {
        regles().rendezVousPassesDansLePasse();
    }

    @Test
    @Order(3)
    @DisplayName("comptes de la graine : adresses dans un domaine réservé, empreintes BCrypt de coût 12")
    void comptesSansAdresseReelle() {
        Map<String, String> empreintes = new HashMap<>();
        Set<String> anonymisees = new TreeSet<>();
        jdbc.query("SELECT id, email, mot_de_passe_hache, anonymise_le FROM utilisateur", ligne -> {
            empreintes.put(ligne.getString(2), ligne.getString(3));
            if (ligne.getTimestamp(4) != null) {
                anonymisees.add(ligne.getString(2));
                assertThat(ligne.getString(2)).isEqualTo("anonyme-" + ligne.getLong(1) + DOMAINE_ANONYMISE);
            }
        });

        assertThat(anonymisees).hasSize(5);
        assertThat(empreintes.keySet()).allSatisfy(adresse -> assertThat(
                adresse.endsWith(DOMAINE_RESERVE) || adresse.equals(ADMINISTRATEUR_DE_V10)
                        || anonymisees.contains(adresse))
                .as("adresse %s hors du domaine réservé", adresse).isTrue());
        assertThat(empreintes.values()).allSatisfy(empreinte -> assertThat(empreinte).matches(EMPREINTE_COUT_12));
    }

    @Test
    @Order(3)
    @DisplayName("comptes en volume : statuts, journaux dans la vie du compte, preuves sur la version en vigueur")
    void comptesEnVolume() {
        regles().comptesEnVolume();
    }

    private static List<String> adressesDuReadme(List<String> readme) {
        List<String> adresses = new ArrayList<>();
        boolean dansLeTableau = false;
        for (String ligne : readme) {
            if (ligne.startsWith("| Rôle | Adresse |")) {
                dansLeTableau = true;
                continue;
            }
            if (dansLeTableau && !ligne.startsWith("|")) {
                break;
            }
            Matcher compte = LIGNE_DE_COMPTE.matcher(ligne);
            if (dansLeTableau && compte.matches()) {
                adresses.add(compte.group(1));
            }
        }
        assertThat(adresses).as("comptes de démonstration lus dans le README").isNotEmpty();
        return adresses;
    }

    private static Path dossierTemporaire() {
        try {
            return Files.createTempDirectory("graine-demonstration");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
