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
import be.autoservplus.identite.web.PageArrivee;
import be.autoservplus.intervention.service.GenerateurNumeroIntervention;
import be.autoservplus.reservation.service.GenerateurNumeroRdv;
import be.autoservplus.stockage.service.DimensionsImage;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.DelaiRetractation;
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

import java.sql.Timestamp;
import java.time.ZoneId;
import java.time.LocalDate;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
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

    /**
     * Lignes attendues dans chaque table une fois la graine jouée. Toute table du schéma
     * doit y figurer : une table ajoutée sans être comptée fait échouer le test, pour
     * qu'un lot qui touche le schéma ou la graine décide de ce que la démonstration y
     * porte. Les lots de la graine mettent ces valeurs à jour.
     */
    private static final Map<String, Long> LIGNES_ATTENDUES = lignesAttendues();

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

    /** Administrateur de la démonstration (V910), publié au README. */
    private static final String ADMINISTRATEUR_DE_LA_GRAINE = "admin@bielle-bleue.test";

    private static final Pattern LIGNE_DE_COMPTE =
            Pattern.compile("^\\| [^|]+ \\| `([^`]+)` \\| `([^`]+)` \\|$");
    private static final Pattern CLE_TOTP = Pattern.compile("^\\| `([A-Z2-7 ]+)` \\| SHA-1");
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
        Set<String> fichiers = new TreeSet<>();
        fichiers.addAll(versionsDu("db/migration"));
        fichiers.addAll(versionsDu("db/demo"));

        Set<String> appliquees = new TreeSet<>(jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL", String.class));

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE NOT success", Long.class)).isZero();
        assertThat(appliquees).isEqualTo(fichiers);
    }

    @Test
    @Order(1)
    @DisplayName("chaque table porte le nombre de lignes attendu, et aucune table n'est oubliée")
    void lignesParTable() {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                ORDER BY table_name
                """, String.class);
        Map<String, Long> lues = new LinkedHashMap<>();
        tables.forEach(table -> lues.put(table,
                jdbc.queryForObject("SELECT count(*) FROM \"" + table + "\"", Long.class)));

        // Les notifications de V928 suivent des événements que V923 pose à heure fixe d'un jour
        // relatif au déploiement (08:00, 13:00) : selon l'heure où la graine est jouée, un
        // événement de la journée est passé ou à venir, et sa notification déposée ou non. Leur
        // nombre varie d'une ou deux selon l'heure, et se compare à cette marge près. Les autres
        // tables ne dépendent pas de l'heure.
        long notifications = lues.remove("notification");
        Map<String, Long> attendues = new LinkedHashMap<>(LIGNES_ATTENDUES);
        long notificationsAttendues = attendues.remove("notification");
        assertThat(lues).isEqualTo(attendues);
        assertThat(notifications).isBetween(notificationsAttendues - 2, notificationsAttendues + 2);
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
                LIGNES_ATTENDUES.get("facture") + LIGNES_ATTENDUES.get("avoir")));
    }

    @Test
    @Order(7)
    @DisplayName("chaque compte publié au README se connecte, second facteur compris")
    void comptesDuReadmeSeConnectent() throws Exception {
        List<String> readme = Files.readAllLines(Path.of("README.md"), StandardCharsets.UTF_8);
        Map<String, String> comptes = comptesPublies(readme);
        byte[] secret = Base32.decoder(clePubliee(readme).replace(" ", ""));
        assertThat(comptes).containsKey(ADMINISTRATEUR_DE_LA_GRAINE).doesNotContainKey(ADMINISTRATEUR_DE_V10);
        assertThat(jdbc.queryForObject("SELECT statut FROM utilisateur WHERE email = ?", String.class,
                ADMINISTRATEUR_DE_V10)).as("administrateur de V10 suspendu sous la graine").isEqualTo("SUSPENDU");

        for (Map.Entry<String, String> compte : comptes.entrySet()) {
            MvcResult motDePasse = mvc.perform(post("/connexion").with(csrf())
                            .param("email", compte.getKey()).param("password", compte.getValue()))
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

            assertThat(destination).as("arrivée de %s", compte.getKey())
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

        assertThat(photos).hasSize(Math.toIntExact(LIGNES_ATTENDUES.get("photo")));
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
        // Une facture émise après une autre ne porte jamais un numéro plus petit dans son exercice.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT date_emission, lag(date_emission) OVER
                    (PARTITION BY exercice ORDER BY sequence_annuelle) AS precedente FROM facture) f
                WHERE f.precedente > f.date_emission""", Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT exercice, count(*) AS n, min(sequence_annuelle) AS premier,
                       max(sequence_annuelle) AS dernier FROM facture GROUP BY exercice) s
                WHERE s.premier <> 1 OR s.dernier <> s.n""", Long.class)).as("factures sans trou").isZero();
        // Même règle pour les notes de crédit, numérotées AV-AAAA-NNNN.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT date_emission, lag(date_emission) OVER
                    (PARTITION BY substring(numero FROM 4 FOR 4) ORDER BY substring(numero FROM 9)::int) AS precedente
                    FROM avoir) a
                WHERE a.precedente > a.date_emission""", Long.class)).as("notes de crédit dans l'ordre").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT count(*) AS n, min(substring(numero FROM 9)::int) AS premier,
                       max(substring(numero FROM 9)::int) AS dernier FROM avoir GROUP BY substring(numero FROM 4 FOR 4)) s
                WHERE s.premier <> 1 OR s.dernier <> s.n""", Long.class)).as("notes de crédit sans trou").isZero();
        // Et pour les commandes, CMD-AAAA-NNNN, que V998 peut faire reculer.
        assertThat(jdbc.queryForList("""
                SELECT c.numero FROM (SELECT numero, date_commande, lag(date_commande) OVER
                    (PARTITION BY substring(numero FROM 5 FOR 4) ORDER BY substring(numero FROM 10)::int) AS precedente
                    FROM commande) c
                WHERE c.precedente > c.date_commande""", String.class)).as("commandes dans l'ordre").isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT count(*) AS n, min(substring(numero FROM 10)::int) AS premier,
                       max(substring(numero FROM 10)::int) AS dernier FROM commande GROUP BY substring(numero FROM 5 FOR 4)) s
                WHERE s.premier <> 1 OR s.dernier <> s.n""", Long.class)).as("commandes sans trou").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n WHERE n.type = 'AVOIR_EMIS'
                AND NOT EXISTS (SELECT 1 FROM avoir a WHERE a.numero = n.corps)""", Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n WHERE n.type = 'RETRACTATION_ACCEPTEE'
                AND NOT EXISTS (SELECT 1 FROM avoir a WHERE a.numero = n.valeur_2)""", Long.class)).isZero();
        // Les notifications citent les numéros renumérotés.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n WHERE n.type IN ('COMMANDE_PAYEE', 'RETRACTATION_ACCEPTEE')
                AND NOT EXISTS (SELECT 1 FROM commande c WHERE c.numero = n.corps)""", Long.class)).isZero();
    }

    /**
     * Le moment {@code colonne} tombe dans une plage d'ouverture du garage, à Bruxelles. La
     * colonne se qualifie par son alias : {@code plage_ouverture} porte aussi un {@code created_at}.
     */
    private static String ouvert(String colonne) {
        return " " + """
                EXISTS (SELECT 1 FROM plage_ouverture p WHERE p.actif AND p.deleted_at IS NULL
                  AND p.jour_semaine = EXTRACT(ISODOW FROM %1$s AT TIME ZONE 'Europe/Brussels')
                  AND (%1$s AT TIME ZONE 'Europe/Brussels')::time >= p.heure_debut
                  AND (%1$s AT TIME ZONE 'Europe/Brussels')::time < p.heure_fin)""".formatted(colonne);
    }

    /** Le moment {@code colonne} tombe entre 7 h et 22 h, à Bruxelles. */
    private static String heureDuClient(String colonne) {
        return " (%1$s AT TIME ZONE 'Europe/Brussels')::time BETWEEN time '07:00' AND time '22:00'".formatted(colonne);
    }

    @Test
    @DisplayName("gestes du garage dans ses heures d'ouverture, gestes du client entre 7 h et 22 h (V992)")
    void heuresDesGestes() {
        // Le garage confirme, répond, clôt et émet dans ses heures. Le client paie et écrit
        // aussi le soir et le dimanche, jamais la nuit : la notification d'un paiement et
        // l'échéance d'une demande suivent la même règle.
        assertThat(jdbc.queryForList("""
                SELECT type || ' ' || corps FROM notification
                WHERE type NOT IN ('COMMANDE_PAYEE', 'COMMANDE_EXPIREE', 'RDV_EXPIRE', 'CRENEAU_CHOISI_PRIS',
                               'CRENEAU_PRIS_AVEC_RETRACTATION')
                  AND NOT """ + ouvert("date_envoi"),
                String.class)).as("notifications d'un geste du garage hors des heures d'ouverture").isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT type || ' ' || corps FROM notification
                WHERE type IN ('COMMANDE_PAYEE', 'COMMANDE_EXPIREE', 'RDV_EXPIRE', 'CRENEAU_CHOISI_PRIS',
                               'CRENEAU_PRIS_AVEC_RETRACTATION')
                  AND NOT """ + heureDuClient("date_envoi"),
                String.class)).as("notifications d'un geste du client la nuit").isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM message WHERE role_expediteur = 'ADMINISTRATEUR' AND NOT """ + ouvert("date_envoi"),
                Long.class)).as("messages du garage hors des heures d'ouverture").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM message WHERE role_expediteur = 'MEMBRE' AND NOT """ + heureDuClient("date_envoi"),
                Long.class)).as("messages du client la nuit").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM paiement WHERE NOT (""" + heureDuClient("created_at") + ") OR NOT ("
                + heureDuClient("coalesce(date_finalisation, created_at)") + ")",
                Long.class)).as("paiements la nuit").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT conversation_id, date_envoi, lag(date_envoi) OVER
                    (PARTITION BY conversation_id ORDER BY date_envoi, id) AS precedent FROM message) m
                WHERE m.precedent = m.date_envoi""", Long.class)).as("deux messages d'un fil à la même minute").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN rdv r ON r.numero = n.corps
                WHERE n.type IN ('RDV_CONFIRME', 'RDV_REFUSE') AND n.date_envoi < r.created_at""", Long.class))
                .as("rendez-vous confirmé avant d'être demandé").isZero();
        // Historique des dossiers (V994) : ouverture, changements d'état et clôture par le garage
        // dans ses heures d'ouverture, accord ou refus du client entre 7 h et 22 h.
        assertThat(jdbc.queryForList("""
                SELECT i.numero || ' ' || x.statut_apres FROM historique_statut_intervention x
                JOIN intervention i ON i.id = x.intervention_id JOIN utilisateur u ON u.id = x.auteur_id
                WHERE u.type_utilisateur = 'ADMINISTRATEUR' AND NOT """ + ouvert("x.horodatage"), String.class))
                .as("gestes du garage hors des heures d'ouverture dans l'historique des dossiers").isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM historique_statut_intervention x JOIN utilisateur u ON u.id = x.auteur_id
                WHERE u.type_utilisateur = 'MEMBRE' AND NOT """ + heureDuClient("x.horodatage"), Long.class))
                .as("accords du client la nuit").isZero();
        assertThat(jdbc.queryForList(
                "SELECT i.numero FROM intervention i WHERE NOT " + ouvert("i.created_at"), String.class))
                .as("dossiers ouverts hors des heures d'ouverture").isEmpty();
        // Une fermeture se pose au back-office, pendant les heures du garage (V998, V999).
        assertThat(jdbc.queryForList("SELECT i.motif || ' ' || i.created_at FROM indisponibilite i "
                + "WHERE i.deleted_at IS NULL AND NOT " + ouvert("i.created_at"), String.class))
                .as("fermetures posées hors des heures d'ouverture").isEmpty();
    }

    /**
     * Colonnes qui disent un moment à venir par nature : début et fin d'un rendez-vous, d'une
     * fermeture ou d'un créneau retenu, échéance d'un jeton, d'un verrou ou de la réponse du garage
     * à une demande, créneau choisi à la commande, entrée en vigueur d'une version de document
     * annoncée à l'avance.
     */
    private static final Set<String> HORODATAGES_A_VENIR = Set.of("debut", "fin", "debut_prevu", "fin_prevue",
            "creneau_choisi", "expire_le", "date_expiration", "verrouille_jusqu_a", "jeton_expiration",
            "jeton_reinitialisation_expiration", "jeton_definition_expiration", "jeton_changement_expiration",
            "echeance_reponse", "date_effet");

    @Test
    @DisplayName("aucun horodatage dans le futur, toutes tables confondues, hors début, fin et échéances (V999)")
    void aucunHorodatageDansLeFutur() {
        // Un déploiement un dimanche a montré une fermeture créée le lundi suivant (V923). Toute
        // colonne horodatée du schéma est lue, une colonne ajoutée plus tard comprise.
        List<Map<String, Object>> colonnes = jdbc.queryForList("""
                SELECT table_name, column_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND data_type LIKE 'timestamp%'
                  AND table_name <> 'flyway_schema_history'
                ORDER BY table_name, column_name""");
        List<String> futurs = new ArrayList<>();
        for (Map<String, Object> c : colonnes) {
            String table = (String) c.get("table_name");
            String colonne = (String) c.get("column_name");
            if (HORODATAGES_A_VENIR.contains(colonne)) {
                continue;
            }
            Long n = jdbc.queryForObject("SELECT count(*) FROM \"%s\" WHERE \"%s\" > now()".formatted(table, colonne),
                    Long.class);
            if (n != null && n > 0) {
                futurs.add(table + "." + colonne + " (" + n + ")");
            }
        }
        assertThat(colonnes).as("colonnes horodatées lues").hasSizeGreaterThan(100);
        assertThat(futurs).as("horodatages dans le futur").isEmpty();
    }

    @Test
    @DisplayName("champs d'audit à la date métier, un dossier ouvert par véhicule, créneau fermé pendant le paiement (V994, V996)")
    void auditEtDossiersCredibles() throws Exception {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM historique_statut_intervention WHERE created_at <> horodatage", Long.class))
                .as("lignes d'historique créées à un autre instant que celui qu'elles décrivent").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM intervention i WHERE i.created_at <> (SELECT min(x.horodatage)
                    FROM historique_statut_intervention x WHERE x.intervention_id = i.id)""", Long.class))
                .as("dossiers créés à un autre instant que leur ouverture").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification WHERE created_at <> date_envoi""", Long.class)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT v.plaque FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
                WHERE i.statut NOT IN ('TERMINEE', 'ANNULEE') AND NOT (i.commande_id IS NOT NULL AND i.rdv_id IS NULL)
                GROUP BY v.plaque HAVING count(*) > 1""", String.class))
                .as("véhicules avec deux dossiers ouverts").isEmpty();
        // Créneau choisi fermé par le garage pendant le paiement (V996, à la place du cas de
        // V994 que la limite haute de 95 minutes rend impossible) : paiement reçu dans le délai,
        // retenue rendue au paiement faute de pouvoir poser le rendez-vous, fermeture posée entre
        // la commande et le paiement, aucun autre client sur ce créneau. La prestation reste à
        // planifier, la cliente est prévenue. Rien n'est entamé et le délai court : la
        // notification propose aussi la rétractation jusqu'à son dernier jour (V995).
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM commande c
                JOIN retenue_creneau r ON r.commande_id = c.id AND r.motif_liberation = 'ECHOUEE'
                                      AND r.liberee_le = c.date_paiement
                JOIN ligne_panier l ON l.commande_id = c.id AND l.creneau_choisi = r.debut
                WHERE c.statut = 'PAYEE' AND c.date_paiement <= c.date_commande + interval '30 minutes'
                  AND NOT EXISTS (SELECT 1 FROM rdv_service rs WHERE rs.ligne_panier_id = l.id)
                  AND NOT EXISTS (SELECT 1 FROM intervention i WHERE i.commande_id = c.id)
                  AND EXISTS (SELECT 1 FROM indisponibilite i WHERE i.poste_id IS NULL AND i.deleted_at IS NULL
                              AND i.debut <= r.debut AND i.fin >= r.fin
                              AND i.created_at > c.date_commande AND i.created_at < c.date_paiement)
                  AND NOT EXISTS (SELECT 1 FROM rdv x WHERE x.deleted_at IS NULL AND x.debut < r.fin
                                  AND x.fin > r.debut AND x.statut IN ('EN_ATTENTE', 'CONFIRME'))
                  AND EXISTS (SELECT 1 FROM notification n WHERE n.type = 'CRENEAU_PRIS_AVEC_RETRACTATION'
                              AND n.corps = c.numero)
                """, Long.class)).isEqualTo(1);
        String aPlanifier = mvc.perform(get("/admin/commandes-a-planifier")
                        .with(user(ADMINISTRATEUR_DE_LA_GRAINE).roles("ADMINISTRATEUR")).header("Accept-Language", "fr"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(aPlanifier).contains("Créneau choisi perdu")
                .contains(jdbc.queryForObject("SELECT numero FROM commande WHERE created_by = 'demo-v994'", String.class));
        Map<String, Object> creneauPerdu = jdbc.queryForMap("""
                SELECT n.valeur_3, c.date_commande FROM notification n JOIN commande c ON c.numero = n.corps
                WHERE n.type = 'CRENEAU_PRIS_AVEC_RETRACTATION'""");
        LocalDate commandee = ((Timestamp) creneauPerdu.get("date_commande")).toInstant()
                .atZone(ZoneId.of("Europe/Brussels")).toLocalDate();
        assertThat(creneauPerdu.get("valeur_3")).isEqualTo(DelaiRetractation.dernierJour(commandee).toString());
    }

    @Test
    @DisplayName("l'activité de la graine court jusqu'au jour du déploiement : factures, notes de crédit, nouveaux clients")
    void activiteJusquAuDeploiement() {
        // Le tableau de bord lit les trente derniers jours. Une graine dont l'historique s'arrête
        // deux semaines avant le déploiement montre une courbe à plat le jour de la démonstration.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM facture WHERE date_emission > now()""", Long.class))
                .as("aucune facture émise après le déploiement").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT now() - max(date_emission) <= interval '3 days' FROM facture""", Boolean.class))
                .as("dernière facture émise au plus trois jours avant le déploiement").isTrue();
        assertThat(jdbc.queryForList("""
                SELECT s FROM generate_series(0, 3) AS s
                WHERE NOT EXISTS (SELECT 1 FROM facture f
                                  WHERE f.date_emission >= now() - make_interval(days => 7 * (s + 1))
                                    AND f.date_emission < now() - make_interval(days => 7 * s))""", Integer.class))
                .as("chacune des quatre semaines qui précèdent le déploiement porte du chiffre d'affaires").isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM avoir WHERE date_emission >= now() - interval '30 days'
                AND date_emission <= now()""", Long.class))
                .as("au moins une note de crédit dans les trente derniers jours").isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM utilisateur WHERE type_utilisateur = 'MEMBRE'
                AND coalesce(email_verifie_le, created_at) >= now() - interval '30 days'""", Long.class))
                .as("au moins un nouveau client dans les trente derniers jours").isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM commande WHERE date_paiement < created_at""", Long.class))
                .as("aucune commande payée avant d'être passée").isZero();
        // Atelier du jour : trois à cinq dossiers ouverts, dont un en attente de pièce. Les
        // dossiers nés d'une commande et sans rendez-vous attendent d'être planifiés, ailleurs.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM intervention WHERE statut NOT IN ('TERMINEE', 'ANNULEE')
                AND NOT (commande_id IS NOT NULL AND rdv_id IS NULL)""", Long.class))
                .as("dossiers ouverts à l'atelier").isBetween(3L, 5L);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM intervention WHERE statut = 'SUSPENDUE'""", Long.class))
                .as("au moins un dossier en attente de pièce").isPositive();
        // Une facture d'atelier se règle le jour de son émission et l'application n'a pas de
        // relance : aucune n'est laissée impayée.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM facture f WHERE f.intervention_id IS NOT NULL
                AND NOT EXISTS (SELECT 1 FROM encaissement e WHERE e.facture_id = f.id AND e.annule_le IS NULL)
                AND NOT EXISTS (SELECT 1 FROM avoir a WHERE a.facture_id = f.id)""", Long.class))
                .as("factures d'atelier impayées").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM intervention i JOIN rdv r ON r.id = i.rdv_id
                WHERE i.statut = 'TERMINEE' AND i.fin_reelle < r.fin - interval '10 minutes'""", Long.class))
                .as("dossier clôturé avant la fin de son rendez-vous").isZero();
        // Une commande payée n'attend son rendez-vous ou son dossier que quelques jours.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM commande c JOIN ligne_panier l ON l.commande_id = c.id AND l.service_id IS NOT NULL
                WHERE c.statut = 'PAYEE' AND c.date_paiement < now() - interval '7 days'
                  AND NOT EXISTS (SELECT 1 FROM rdv_service rs JOIN rdv r ON r.id = rs.rdv_id
                                  WHERE rs.ligne_panier_id = l.id AND r.statut IN ('EN_ATTENTE', 'CONFIRME', 'HONORE'))
                  AND NOT EXISTS (SELECT 1 FROM intervention i WHERE i.commande_id = c.id AND i.statut <> 'PLANIFIEE')""",
                Long.class)).as("commande payée qui attend depuis plus d'une semaine").isZero();
    }

    @Test
    @DisplayName("les notifications de la graine mènent à leur objet, sauf le message de V900 dont le fil ne se retrouve pas (V918, V931)")
    void notificationsDeLaGraineAvecLeurObjet() {
        assertThat(jdbc.queryForList("SELECT type FROM notification WHERE cible_type IS NULL", String.class))
                .containsExactly("MESSAGE_RECU");
        // Un texte par événement : une rétractation acceptée ne se lit pas « note de crédit émise ».
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN avoir a ON a.numero = n.corps
                JOIN demande_annulation d ON d.avoir_id = a.id WHERE n.type = 'AVOIR_EMIS'""", Long.class)).isZero();
    }

    @Test
    @DisplayName("un rendez-vous absent ou honoré de la graine est dans le passé, quel que soit le jour du déploiement")
    void rendezVousPassesDansLePasse() {
        // L'absence se constate après le créneau : la graine ne montre pas un client absent
        // à un rendez-vous qui n'a pas encore eu lieu (V917).
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv WHERE statut IN ('ABSENT', 'HONORE') "
                + "AND fin > now()", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv WHERE statut = 'ABSENT'", Integer.class))
                .as("la graine garde son rendez-vous absent").isPositive();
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
        assertThat(jdbc.queryForList("SELECT statut, count(*) FROM utilisateur WHERE created_by = ? GROUP BY statut",
                ComptesDeLaGraine.MARQUE).stream()
                .collect(Collectors.toMap(l -> (String) l.get("statut"), l -> (Long) l.get("count"))))
                .isEqualTo(ComptesDeLaGraine.statuts());

        // Inscriptions étalées sur quinze mois, la dernière au moins deux mois avant le lancement.
        Map<String, Object> bornes = jdbc.queryForMap("""
                SELECT min(created_at) < now() - interval '14 months' AS ancienne,
                       max(created_at) < now() - interval '2 months' AS recente
                FROM utilisateur WHERE created_by = ?""", ComptesDeLaGraine.MARQUE);
        assertThat(bornes).containsEntry("ancienne", true).containsEntry("recente", true);

        // Chaque preuve porte la version en vigueur à sa date : aucune version du même
        // document n'a pris effet entre la version acceptée et l'acceptation.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM consentement c
                JOIN version_document v ON v.version = c.version_acceptee AND v.langue = 'fr'
                WHERE c.utilisateur_id IN (SELECT id FROM utilisateur WHERE created_by = ?)
                  AND (v.date_effet > c.date_consentement
                       OR EXISTS (SELECT 1 FROM version_document w
                                  WHERE w.type_document = v.type_document AND w.langue = 'fr'
                                    AND w.date_effet > v.date_effet AND w.date_effet <= c.date_consentement))
                """, Long.class, ComptesDeLaGraine.MARQUE)).as("preuve sur une version qui n'était pas en vigueur").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM consentement c
                LEFT JOIN version_document v ON v.version = c.version_acceptee AND v.langue = 'fr'
                WHERE v.id IS NULL""", Long.class)).as("preuve sans texte").isZero();

        // Aucune ligne de journal avant l'inscription ni après l'anonymisation.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM utilisateur u
                JOIN (SELECT utilisateur_id, horodatage FROM historique_statut_utilisateur
                      UNION ALL SELECT utilisateur_id, horodatage FROM historique_modification_compte
                      UNION ALL SELECT utilisateur_id, horodatage FROM evenement_securite_compte
                      UNION ALL SELECT utilisateur_id, date_consentement FROM consentement) j
                  ON j.utilisateur_id = u.id
                WHERE u.created_by = ? AND (j.horodatage < u.created_at OR j.horodatage > coalesce(u.anonymise_le, now()))
                """, Long.class, ComptesDeLaGraine.MARQUE)).isZero();

        // Un compte suspendu ne se connecte pas : aucun événement entre une suspension et la
        // réactivation qui la suit, ni après la suspension en cours.
        assertThat(jdbc.queryForObject("""
                WITH suspensions AS (
                    SELECT s.utilisateur_id, s.horodatage AS debut,
                           coalesce((SELECT min(a.horodatage) FROM historique_statut_utilisateur a
                                     WHERE a.utilisateur_id = s.utilisateur_id AND a.statut_avant = 'SUSPENDU'
                                       AND a.horodatage > s.horodatage), 'infinity') AS fin
                    FROM historique_statut_utilisateur s WHERE s.statut_apres = 'SUSPENDU')
                SELECT count(*) FROM evenement_securite_compte e
                JOIN suspensions s ON s.utilisateur_id = e.utilisateur_id
                WHERE e.horodatage BETWEEN s.debut AND s.fin
                """, Long.class)).isZero();

        // La dernière valeur écrite de chaque champ est celle que porte le compte. Un compte
        // anonymisé ne garde aucune valeur, seulement le marqueur à la place du motif.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM utilisateur u
                JOIN LATERAL (SELECT DISTINCT ON (h.champ) h.champ, h.valeur_apres
                              FROM historique_modification_compte h WHERE h.utilisateur_id = u.id
                              ORDER BY h.champ, h.horodatage DESC, h.id DESC) d ON TRUE
                WHERE u.created_by = ? AND u.anonymise_le IS NULL
                  AND d.valeur_apres IS DISTINCT FROM CASE d.champ
                        WHEN 'TELEPHONE' THEN u.telephone WHEN 'RUE' THEN u.rue
                        WHEN 'NUMERO_RUE' THEN u.numero_rue WHEN 'CODE_POSTAL' THEN u.code_postal
                        WHEN 'LOCALITE' THEN u.localite WHEN 'LANGUE' THEN u.langue
                        WHEN 'EMAIL' THEN u.email WHEN 'NOM' THEN u.nom END
                """, Long.class, ComptesDeLaGraine.MARQUE)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM historique_modification_compte h JOIN utilisateur u ON u.id = h.utilisateur_id
                WHERE u.anonymise_le IS NOT NULL
                  AND (h.valeur_avant IS NOT NULL OR h.valeur_apres IS NOT NULL OR h.motif <> 'ANONYMISE')
                """, Long.class)).isZero();
    }

    private static Map<String, String> comptesPublies(List<String> readme) {
        Map<String, String> comptes = new LinkedHashMap<>();
        boolean dansLeTableau = false;
        for (String ligne : readme) {
            if (ligne.startsWith("| Rôle | Adresse | Mot de passe |")) {
                dansLeTableau = true;
                continue;
            }
            if (dansLeTableau && !ligne.startsWith("|")) {
                break;
            }
            Matcher compte = LIGNE_DE_COMPTE.matcher(ligne);
            if (dansLeTableau && compte.matches()) {
                comptes.put(compte.group(1), compte.group(2));
            }
        }
        assertThat(comptes).as("comptes de démonstration lus dans le README").isNotEmpty();
        return comptes;
    }

    private static String clePubliee(List<String> readme) {
        return readme.stream().map(CLE_TOTP::matcher).filter(Matcher::find)
                .map(cle -> cle.group(1)).findFirst()
                .orElseThrow(() -> new AssertionError("clé TOTP absente du README"));
    }

    /**
     * Versions des fichiers d'un dossier, écrites comme Flyway les inscrit à l'historique :
     * V84_1 devient « 84.1 ». Les sous-versions servent aux migrations écrites avant Volume,
     * qui doivent rester sous V90 (ORDRE du plan de v1.1.0).
     */
    private static Set<String> versionsDu(String dossier) throws IOException {
        Set<String> versions = new TreeSet<>();
        Pattern nom = Pattern.compile("^V(\\d+(?:_\\d+)*)__.+\\.sql$");
        for (Resource fichier : new PathMatchingResourcePatternResolver()
                .getResources("classpath:" + dossier + "/V*.sql")) {
            Matcher version = nom.matcher(fichier.getFilename());
            assertThat(version.matches()).as("nom de migration %s", fichier.getFilename()).isTrue();
            versions.add(version.group(1).replace('_', '.'));
        }
        return versions;
    }

    private static Map<String, Long> lignesAttendues() {
        Map<String, Long> lignes = new LinkedHashMap<>();
        // Un abonnement à l'agenda naît d'un geste du membre et livre une adresse montrée
        // une seule fois : semé, il ne servirait à personne.
        lignes.put("abonnement_agenda", 0L);
        lignes.put("avis", 13L);
        lignes.put("avoir", 0L);
        lignes.put("categorie", 24L);
        lignes.put("clef_api", 0L);
        lignes.put("code_secours", 0L);
        lignes.put("commande", 1L);
        lignes.put("compteur_avoir", 0L);
        lignes.put("compteur_commande", 1L);
        lignes.put("compteur_devis", 0L);
        lignes.put("compteur_facture", 1L);
        lignes.put("compteur_fil", 1L);
        lignes.put("compteur_intervention", 1L);
        lignes.put("compteur_rdv", 1L);
        lignes.put("composition_prestation", 32L);
        lignes.put("consentement", 3L + ComptesDeLaGraine.consentements());
        lignes.put("conversation", 1L);
        lignes.put("demande_annulation", 0L);
        lignes.put("devis", 0L);
        lignes.put("encaissement", 0L);
        lignes.put("evenement_securite_compte", ComptesDeLaGraine.evenementsDeSecurite());
        lignes.put("facture", 1L);
        lignes.put("historique_modification_catalogue", 0L);
        // Une ligne par création de l'API sous clé d'idempotence : la graine n'en fait aucune.
        lignes.put("idempotence_api", 0L);
        lignes.put("historique_modification_commande", 0L);
        lignes.put("historique_modification_compte", ComptesDeLaGraine.modificationsDuCompte());
        lignes.put("historique_piece_incluse", 0L);
        lignes.put("historique_statut_intervention", 49L);
        lignes.put("historique_statut_utilisateur", 3L + ComptesDeLaGraine.historiqueDesStatuts());
        lignes.put("indisponibilite", 0L);
        lignes.put("intervention", 18L);
        lignes.put("ligne_devis", 0L);
        lignes.put("ligne_intervention", 20L);
        lignes.put("ligne_panier", 2L);
        lignes.put("message", 2L);
        lignes.put("notification", 4L);
        lignes.put("paiement", 1L);
        lignes.put("panier", 1L);
        lignes.put("parametre_atelier", 1L);
        lignes.put("photo", 50L);
        lignes.put("piece", 99L);
        lignes.put("piece_incluse", 0L);
        lignes.put("place_parking", 8L);
        lignes.put("plage_ouverture", 11L);
        lignes.put("poste_atelier", 3L);
        lignes.put("rdv", 6L);
        lignes.put("rdv_service", 2L);
        lignes.put("reservation_parking", 0L);
        // Une retenue naît du clic d'un client qui commande : seule celle du paiement arrivé sur
        // incident est posée, plus bas (V994).
        lignes.put("retenue_creneau", 0L);
        lignes.put("service", 31L);
        lignes.put("utilisateur", 15L + ComptesDeLaGraine.MEMBRES);
        lignes.put("vehicule", 14L);
        lignes.put("version_document", 27L);

        // Graine en volume, V922 à V931 : quinze mois d'activité, nombre de lignes fixe, chaque
        // valeur tirée du rang de la ligne. Ce qu'ajoute chaque table, compté sur la graine jouée
        // à blanc et indépendant du jour du déploiement.
        Map<String, Long> volume = new LinkedHashMap<>();
        volume.put("avis", 155L);
        volume.put("avoir", 27L);
        volume.put("commande", 140L);
        volume.put("consentement", 163L);
        volume.put("conversation", 110L);
        volume.put("demande_annulation", 30L);
        volume.put("devis", 110L);
        volume.put("encaissement", 350L);
        volume.put("facture", 466L);
        volume.put("historique_modification_catalogue", 121L);
        volume.put("historique_modification_commande", 113L);
        volume.put("historique_piece_incluse", 1029L);
        volume.put("historique_statut_intervention", 1421L);
        volume.put("indisponibilite", 16L); // dont la fermeture posée pendant un paiement (V996)
        volume.put("intervention", 366L);
        volume.put("ligne_devis", 221L);
        volume.put("ligne_intervention", 1126L);
        volume.put("ligne_panier", 339L);
        volume.put("message", 385L);
        volume.put("notification", 1114L);
        volume.put("paiement", 159L);
        volume.put("panier", 104L);
        volume.put("piece_incluse", 1029L);
        volume.put("rdv", 450L);
        volume.put("rdv_service", 599L);
        volume.put("vehicule", 113L);
        volume.forEach((table, ajout) -> lignes.merge(table, ajout, Long::sum));
        // V991 : activité jusqu'au jour du déploiement. Huit inscriptions avec véhicule et panier,
        // dix dossiers clôturés avec leur facture et leur encaissement, cinq factures réglées par
        // virement, deux notes de crédit et leurs notifications. V992 y ajoute la clôture des deux
        // dossiers nés d'une commande restés planifiés, avec leur notification.
        Map<String, Long> activiteRecente = new LinkedHashMap<>();
        activiteRecente.put("avoir", 2L);
        activiteRecente.put("consentement", 16L);
        activiteRecente.put("encaissement", 15L);
        activiteRecente.put("facture", 10L);
        activiteRecente.put("historique_statut_intervention", 16L + 4L);
        activiteRecente.put("notification", 12L + 2L);
        activiteRecente.put("panier", 8L);
        activiteRecente.put("utilisateur", 8L);
        activiteRecente.put("vehicule", 8L);
        activiteRecente.forEach((table, ajout) -> lignes.merge(table, ajout, Long::sum));
        // V994 : deux dossiers de Marie annulés, la vidange reportée sur son rendez-vous, et la
        // commande payée sur incident, avec sa retenue expirée, sa facture et ses deux notifications.
        Map<String, Long> incident = new LinkedHashMap<>();
        incident.put("commande", 1L);
        incident.put("consentement", 2L);
        incident.put("facture", 1L);
        incident.put("historique_statut_intervention", 2L);
        incident.put("ligne_panier", 1L);
        incident.put("notification", 2L);
        incident.put("paiement", 1L);
        incident.put("rdv_service", 1L);
        incident.put("retenue_creneau", 1L);
        incident.forEach((table, ajout) -> lignes.merge(table, ajout, Long::sum));
        // Un compteur par exercice et par document : l'historique de quinze mois couvre deux ou
        // trois exercices selon le jour du déploiement, que le test recalcule.
        long exercices = exercicesDeLaGraine();
        for (String compteur : List.of("compteur_avoir", "compteur_commande", "compteur_devis", "compteur_facture",
                "compteur_fil", "compteur_intervention", "compteur_rdv")) {
            lignes.put(compteur, exercices);
        }
        return Collections.unmodifiableMap(lignes);
    }

    /** Exercices que couvre l'historique de la graine, de quinze mois avant aujourd'hui à aujourd'hui. */
    private static long exercicesDeLaGraine() {
        LocalDate aujourdhui = LocalDate.now(ZoneId.of("Europe/Brussels"));
        return aujourdhui.getYear() - aujourdhui.minusMonths(15).getYear() + 1L;
    }

    private static Path dossierTemporaire() {
        try {
            return Files.createTempDirectory("graine-demonstration");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
