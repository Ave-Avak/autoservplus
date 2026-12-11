package be.autoservplus.importcsv.service;

import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TauxTvaBelge;
import be.autoservplus.catalogue.domain.Traductions;
import be.autoservplus.catalogue.domain.UnitePrestation;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.catalogue.service.AdminCatalogueService;
import be.autoservplus.catalogue.service.dto.DonneesPiece;
import be.autoservplus.catalogue.service.dto.DonneesPrestation;
import be.autoservplus.catalogue.service.dto.PrixPoseSeule;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.importcsv.service.dto.RapportImport;
import jakarta.persistence.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Import du catalogue depuis un fichier CSV (BL-2).
 *
 * <p><b>Tout ou rien.</b> La méthode est transactionnelle et une ligne invalide fait
 * <b>échouer l'import entier</b> : un catalogue a moitié importe est pire qu'un import
 * refuse, parce que le garage ne sait plus ou il en est et qu'un second essai créerait
 * des doublons sur les lignes déjà passées. Le rapport enumere <b>toutes</b> les
 * erreurs avant de renvoyer, pour que le garage corrige son fichier en une fois plutôt
 * que ligne après ligne.</p>
 *
 * <p><b>Trouve-ou-crée sur le code.</b> Une ligne dont le code existe déjà met à jour
 * l'article. Sinon elle le crée. C'est ce qui rend l'import rejouable : le garage
 * corrige son tableur et le renvoie sans avoir à purger quoi que ce soit.</p>
 *
 * <p><b>En-tête obligatoire.</b> Sans elle, l'ordre des colonnes serait implicite et
 * une inversion prix / taux passerait inapercue jusqu'à la première facture. Les
 * colonnes sont donc reconnues par leur nom, et leur ordre est libre.</p>
 *
 * <p>{@code @PreAuthorize} de classe : l'import écrit dans le catalogue, donc dans les
 * prix. La protection d'URL {@code /admin/**} filtre déjà le rôle, le service refuse
 * en second.</p>
 */
@Service
@PreAuthorize("hasRole('ADMINISTRATEUR')")
public class ImportCatalogueService {

    /** Colonnes attendues pour les prestations. L'ordre dans le fichier est libre. */
    private static final List<String> COLONNES_PRESTATION =
            List.of("categorie", "code", "libelle", "description", "prix_htva", "taux_tva",
                    "duree_minutes");

    private static final List<String> COLONNES_PIECE =
            List.of("categorie", "reference_fabricant", "libelle", "marque", "description",
                    "prix_htva", "taux_tva", "stock", "seuil_alerte");

    /**
     * Colonnes facultatives, communes aux prestations et aux pièces. Une colonne absente
     * laisse la traduction de l'article en place : un fichier écrit avant les traductions
     * se réimporte sans rien effacer. Une colonne présente fait foi, cellule vide
     * comprise, qui retire la traduction.
     */
    private static final List<String> COLONNES_TRADUCTION =
            List.of("libelle_nl", "libelle_en", "description_nl", "description_en");

    /**
     * Colonne facultative des prestations (V72) : {@code FORFAIT} ou {@code HEURE}. Elle ne
     * vaut que pour une prestation nouvelle, l'unité se choisissant à la création. Pour une
     * prestation existante, une valeur égale est acceptée et une autre refusée. Colonne
     * absente ou cellule vide : forfait à la création, unité en place à la mise à jour.
     */
    private static final String COLONNE_UNITE = "unite";

    /**
     * Colonne facultative des prestations (V76) : prix hors TVA quand le client apporte ses
     * pièces. Colonne absente : prix en place gardé, comme les traductions. Cellule vide :
     * choix retiré. Le domaine refuse un prix égal ou supérieur au prix pièces comprises, ou
     * posé sur une prestation à l'heure.
     */
    private static final String COLONNE_POSE_SEULE = "prix_pose_seule_htva";

    /**
     * Colonne facultative des pièces (V78) : rayon attendu de la catégorie citée. Le rayon
     * appartient à la catégorie, que l'import ne crée ni ne modifie : la colonne ne range
     * rien, elle contrôle. Un fichier préparé pour un rayon ne range donc pas un article
     * dans un autre en silence. Même patron que l'unité des prestations.
     */
    private static final String COLONNE_RAYON = "rayon";

    /** Longueur des colonnes de libellé, en base comme au formulaire. */
    private static final int LONGUEUR_LIBELLE = 150;

    /** Plus grand montant qu'une colonne NUMERIC(10,2) accepte. */
    private static final BigDecimal MONTANT_MAXIMAL = new BigDecimal("99999999.99");

    private static final Logger JOURNAL = LoggerFactory.getLogger(ImportCatalogueService.class);

    private final AdminCatalogueService catalogue;
    private final PrestationRepository prestations;
    private final PieceRepository pieces;
    private final CategorieRepository categories;
    private final MessageSource messages;

    public ImportCatalogueService(AdminCatalogueService catalogue,
                                  PrestationRepository prestations,
                                  PieceRepository pieces,
                                  CategorieRepository categories,
                                  MessageSource messages) {
        this.catalogue = catalogue;
        this.prestations = prestations;
        this.pieces = pieces;
        this.categories = categories;
        this.messages = messages;
    }

    /** En-tête à fournir pour un import de prestations, dans l'ordre recommande. */
    public static String enTetePrestations() {
        return String.join(";", COLONNES_PRESTATION);
    }

    public static String enTetePieces() {
        return String.join(";", COLONNES_PIECE);
    }

    public static String colonnesFacultatives() {
        return String.join(";", COLONNES_TRADUCTION);
    }

    public static String colonneUnite() {
        return COLONNE_UNITE;
    }

    public static String colonneRayon() {
        return COLONNE_RAYON;
    }

    public static String colonnePoseSeule() {
        return COLONNE_POSE_SEULE;
    }

    @Transactional
    public RapportImport importerPrestations(byte[] contenu) {
        return importer(contenu, COLONNES_PRESTATION, this::traiterPrestation);
    }

    @Transactional
    public RapportImport importerPieces(byte[] contenu) {
        return importer(contenu, COLONNES_PIECE, this::traiterPiece);
    }

    // --- moteur commun -------------------------------------------------------------------

    private RapportImport importer(byte[] contenu, List<String> colonnesAttendues,
                                   TraitementLigne traitement) {
        List<List<String>> lignes = LecteurCsv.lire(new String(contenu, StandardCharsets.UTF_8));
        List<RapportImport.LigneEnErreur> erreurs = new ArrayList<>();

        if (lignes.isEmpty()) {
            erreurs.add(new RapportImport.LigneEnErreur(0, "Le fichier est vide."));
            return new RapportImport(0, 0, erreurs);
        }

        List<String> entete = lignes.getFirst().stream().map(String::toLowerCase).toList();
        List<String> manquantes = colonnesAttendues.stream()
                .filter(colonne -> !entete.contains(colonne))
                .toList();
        if (!manquantes.isEmpty()) {
            erreurs.add(new RapportImport.LigneEnErreur(1,
                    "Colonnes manquantes dans l'en-tête : " + String.join(", ", manquantes)));
            return new RapportImport(0, 0, erreurs);
        }

        int crees = 0;
        int misAJour = 0;
        for (int i = 1; i < lignes.size(); i++) {
            List<String> cellules = lignes.get(i);
            // +1 : l'en-tête est la ligne 1 du fichier, la première donnée la ligne 2.
            int numeroDansLeFichier = i + 1;
            try {
                if (traitement.traiter(new Ligne(entete, cellules))) {
                    crees++;
                } else {
                    misAJour++;
                }
            } catch (RefusTraduit refus) {
                // Un refus du domaine porte sa clé : le garage le lit dans la langue de l'écran.
                erreurs.add(new RapportImport.LigneEnErreur(numeroDansLeFichier,
                        messages.getMessage(refus.getCleMessage(), refus.getArguments(),
                                LocaleContextHolder.getLocale())));
            } catch (DataAccessException | PersistenceException refusDeLaBase) {
                // La base a refusé une valeur que ni la lecture ni le domaine n'avaient
                // arrêtée. Son message est du SQL : le garage lit une phrase, le journal garde
                // la trace. La lecture s'arrête ici : après ce refus la session de persistance
                // est condamnée, et chaque ligne suivante y échouerait à tort, à sa place.
                JOURNAL.warn("Import du catalogue : ligne {} refusée par la base, lecture interrompue",
                        numeroDansLeFichier, refusDeLaBase);
                erreurs.add(new RapportImport.LigneEnErreur(numeroDansLeFichier,
                        messages.getMessage("admin.import.erreur.refus-de-la-base", null,
                                LocaleContextHolder.getLocale())));
                break;
            } catch (RuntimeException e) {
                erreurs.add(new RapportImport.LigneEnErreur(numeroDansLeFichier, e.getMessage()));
            }
        }

        RapportImport rapport = new RapportImport(crees, misAJour, erreurs);
        if (!rapport.sansErreur()) {
            // Tout ou rien : la transaction est annulée, les compteurs du rapport ne
            // décrivent alors que ce qui AURAIT été fait. Le rapport reste utile : il
            // dit exactement quelles lignes corriger.
            throw new ImportRefuseException(rapport);
        }
        return rapport;
    }

    /** @return {@code true} si l'article a été crée, {@code false} s'il a été mis à jour */
    private boolean traiterPrestation(Ligne ligne) {
        var existante = prestations.findByCode(ligne.texteObligatoire("code"));
        DonneesPrestation donnees = new DonneesPrestation(
                ligne.texteObligatoire("categorie"),
                ligne.texteObligatoire("code"),
                ligne.texteObligatoire("libelle"),
                ligne.texte("description"),
                ligne.montant("prix_htva"),
                ligne.tauxTva("taux_tva"),
                ligne.entier("duree_minutes"),
                true,
                ligne.traductions(existante.map(Prestation::getTraductions).orElse(null)),
                ligne.unite(),
                ligne.poseSeule());

        if (existante.isPresent()) {
            catalogue.modifierPrestation(existante.get().getReference(), donnees);
            return false;
        }
        catalogue.creerPrestation(donnees);
        return true;
    }

    private boolean traiterPiece(Ligne ligne) {
        exigerLeRayonDeLaCategorie(ligne);
        var existante = pieces.findByReferenceFabricant(ligne.texteObligatoire("reference_fabricant"));
        DonneesPiece donnees = new DonneesPiece(
                ligne.texteObligatoire("categorie"),
                ligne.texteObligatoire("reference_fabricant"),
                ligne.texteObligatoire("libelle"),
                ligne.texte("marque"),
                ligne.texte("description"),
                ligne.montant("prix_htva"),
                ligne.tauxTva("taux_tva"),
                ligne.entier("stock"),
                ligne.entier("seuil_alerte"),
                true,
                ligne.traductions(existante.map(Piece::getTraductions).orElse(null)));

        if (existante.isPresent()) {
            catalogue.modifierPiece(existante.get().getReference(), donnees);
            return false;
        }
        catalogue.creerPiece(donnees);
        return true;
    }

    /**
     * Refuse la ligne dont la colonne {@code rayon} contredit le rayon de la catégorie citée.
     * Une catégorie inconnue est refusée plus loin, avec son propre motif.
     */
    private void exigerLeRayonDeLaCategorie(Ligne ligne) {
        Rayon attendu = ligne.rayon();
        if (attendu == null) {
            return;
        }
        String code = ligne.texteObligatoire("categorie");
        categories.findByCode(code).flatMap(Categorie::getRayon).ifPresent(rayon -> {
            if (rayon != attendu) {
                throw new RefusTraduit(null, "admin.import.erreur.rayon-different",
                        new Object[]{attendu.name(), code, rayon.name()},
                        "Colonne « rayon » : %s indiqué, la catégorie %s est rangée en %s."
                                .formatted(attendu.name(), code, rayon.name()));
            }
        });
    }

    @FunctionalInterface
    private interface TraitementLigne {
        boolean traiter(Ligne ligne);
    }

    /**
     * Une ligne de données, lue <b>par nom de colonne</b>.
     *
     * <p>Les conversions lèvent un message en français destine au garage : il lira ce
     * rapport dans son navigateur, pas une trace technique.</p>
     */
    private record Ligne(List<String> entete, List<String> cellules) {

        /** Unité lue dans la colonne facultative, {@code null} si absente ou vide. */
        UnitePrestation unite() {
            String valeur = texte(COLONNE_UNITE);
            if (valeur == null) {
                return null;
            }
            try {
                return UnitePrestation.valueOf(valeur.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new RefusTraduit(null, "admin.import.erreur.unite", new Object[]{valeur},
                        "Colonne « unite » : FORFAIT ou HEURE attendu, « %s » reçu.".formatted(valeur));
            }
        }

        /** Rayon lu dans la colonne facultative, {@code null} si absente ou vide. */
        Rayon rayon() {
            String valeur = texte(COLONNE_RAYON);
            if (valeur == null) {
                return null;
            }
            try {
                return Rayon.valueOf(valeur.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new RefusTraduit(null, "admin.import.erreur.rayon", new Object[]{valeur},
                        "Colonne « rayon » : PIECES_AUTO, ACCESSOIRES ou ENTRETIEN attendu, « %s » reçu."
                                .formatted(valeur));
            }
        }

        /** Prix pose seule lu dans la colonne facultative, {@code null} si elle est absente. */
        PrixPoseSeule poseSeule() {
            if (!entete.contains(COLONNE_POSE_SEULE)) {
                return null;
            }
            return texte(COLONNE_POSE_SEULE) == null ? PrixPoseSeule.aucun()
                    : PrixPoseSeule.de(montant(COLONNE_POSE_SEULE));
        }

        String texte(String colonne) {
            int index = entete.indexOf(colonne);
            if (index < 0 || index >= cellules.size()) {
                return null;
            }
            String valeur = cellules.get(index);
            return valeur.isEmpty() ? null : valeur;
        }

        /**
         * Traductions à enregistrer, ou {@code null} quand le fichier n'en porte aucune
         * colonne : l'article garde alors les siennes. Colonne par colonne, celle qui
         * manque reprend la valeur en place.
         *
         * @param enPlace traductions de l'article mis à jour, {@code null} pour une création
         */
        Traductions traductions(Traductions enPlace) {
            if (COLONNES_TRADUCTION.stream().noneMatch(entete::contains)) {
                return null;
            }
            Traductions depart = enPlace == null ? Traductions.aucune() : enPlace;
            return new Traductions(
                    traduction("libelle_nl", depart.getLibelleNl()),
                    traduction("libelle_en", depart.getLibelleEn()),
                    traduction("description_nl", depart.getDescriptionNl()),
                    traduction("description_en", depart.getDescriptionEn()));
        }

        private String traduction(String colonne, String enPlace) {
            if (!entete.contains(colonne)) {
                return enPlace;
            }
            String valeur = texte(colonne);
            if (colonne.startsWith("libelle") && valeur != null && valeur.length() > LONGUEUR_LIBELLE) {
                throw new IllegalArgumentException("Colonne « " + colonne + " » : "
                        + LONGUEUR_LIBELLE + " caractères au plus.");
            }
            return valeur;
        }

        String texteObligatoire(String colonne) {
            String valeur = texte(colonne);
            if (valeur == null) {
                throw new IllegalArgumentException("Colonne « " + colonne + " » vide.");
            }
            return valeur;
        }

        /**
         * Montant accepté à la virgule comme au point : le fichier vient d'un tableur
         * belge, ou la virgule est le séparateur décimal. Refuser la virgule ferait
         * échouer tout export local reimporte tel quel.
         */
        BigDecimal montant(String colonne) {
            String brut = texteObligatoire(colonne).replace(',', '.').replace(" ", "");
            try {
                BigDecimal valeur = new BigDecimal(brut);
                if (valeur.signum() < 0) {
                    throw new IllegalArgumentException(
                            "Colonne « " + colonne + " » : un montant négatif n'est pas admis.");
                }
                // Borne des colonnes de montant, NUMERIC(10,2). Sans elle, seule la base
                // refusait, avec un message SQL et en condamnant le reste du fichier.
                if (valeur.compareTo(MONTANT_MAXIMAL) > 0) {
                    throw new IllegalArgumentException(
                            "Colonne « " + colonne + " » : le montant dépasse 99 999 999,99.");
                }
                return valeur;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Colonne « " + colonne + " » : « " + brut + " » n'est pas un montant.");
            }
        }

        /**
         * Taux de TVA contrôlé contre les taux belges admis. Le domaine le revérifiera,
         * mais l'erreur serait alors technique : ici elle nomme la colonne et la ligne.
         */
        BigDecimal tauxTva(String colonne) {
            BigDecimal taux = montant(colonne);
            if (!TauxTvaBelge.estAdmis(taux)) {
                throw new IllegalArgumentException(
                        "Colonne « " + colonne + " » : taux « " + taux.toPlainString()
                                + " » non admis au catalogue (6, 12 ou 21).");
            }
            return taux;
        }

        int entier(String colonne) {
            String brut = texte(colonne);
            if (brut == null) {
                return 0;
            }
            try {
                int valeur = Integer.parseInt(brut);
                if (valeur < 0) {
                    throw new IllegalArgumentException(
                            "Colonne « " + colonne + " » : une valeur négative n'est pas admise.");
                }
                return valeur;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Colonne « " + colonne + " » : « " + brut + " » n'est pas un nombre entier.");
            }
        }
    }
}
