package be.autoservplus.catalogue.service;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.HistoriqueModificationCatalogue;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.Traductions;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.domain.UnitePrestation;
import be.autoservplus.catalogue.domain.TypeEntiteCatalogue;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.CategorieRepository.OccupationCategorie;
import be.autoservplus.catalogue.repository.HistoriqueModificationCatalogueRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.catalogue.service.dto.ArticleVueAdmin;
import be.autoservplus.catalogue.service.dto.CategorieVueAdmin;
import be.autoservplus.catalogue.service.dto.ComposantVue;
import be.autoservplus.catalogue.service.dto.DonneesCategorie;
import be.autoservplus.catalogue.service.dto.DonneesPiece;
import be.autoservplus.catalogue.service.dto.DonneesPrestation;
import be.autoservplus.catalogue.service.dto.FiltreArticlesAdmin;
import be.autoservplus.catalogue.service.dto.ModificationCatalogueVue;
import be.autoservplus.catalogue.service.dto.PropositionSuppression;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.service.AuteurCourant;
import be.autoservplus.stockage.service.StockageMedia;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Administration du catalogue depuis le back-office : création et modification
 * des prestations (A1, A2) et des pièces (A4, A5), gestion du stock.
 *
 * <p>Même decoupage que {@code AdminRdvService} : la protection d'URL
 * {@code /admin/**} filtre le rôle ADMINISTRATEUR, et le service redouble par
 * {@code @PreAuthorize} de classe en défense en profondeur. La consultation
 * publique reste dans {@link CatalogueService}, qui n'exige aucun rôle.</p>
 *
 * <p>Les modifications A2/A5 ne réécrivent jamais un document déjà émis : les
 * lignes de panier, de commande, de RDV et d'intervention recopient prix, libellé
 * et taux à leur création (valeurs figées), le catalogue du jour n'a pas voix au
 * chapitre sur l'historique. Le service s'appuie sur cette recopie, il n'a donc
 * aucune précaution supplémentaire à prendre ici. L'invariant est prouvé par
 * {@code AdminCatalogueServiceIT}.</p>
 *
 * <p>A2/A5 exigent aussi que les modifications soient <b>historisées (qui, quand,
 * quoi)</b> : chaque champ métier réellement modifié écrit une ligne de
 * {@code historique_modification_catalogue}, dans la même transaction que la
 * modification. La création d'un article et sa bascule actif ou inactif y entrent aussi,
 * que le geste vienne du back-office, de l'import ou de l'API. Ce journal trace l'évolution du <b>catalogue</b> et rien d'autre :
 * il ne dit rien des documents déjà émis, qui par construction n'ont pas bouge.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMINISTRATEUR')")
public class AdminCatalogueService {

    /**
     * Garde des écritures de pièces ouvertes à l'API : la garde de classe, ou une clé d'API
     * qui porte l'écriture. Une clé n'a aucun rôle, seulement ses portées, donc tout le
     * reste du service lui reste fermé par la garde de classe.
     */
    /** Champ de la ligne d'historique qui trace la création d'un article. */
    static final String CHAMP_CREATION = "creation";

    private static final String ADMINISTRATEUR_OU_CLEF_D_ECRITURE =
            "hasRole('ADMINISTRATEUR') or hasAuthority('PORTEE_ECRITURE')";

    private final CategorieRepository categories;
    private final PrestationRepository prestations;
    private final PieceRepository pieces;
    private final HistoriqueModificationCatalogueRepository historiques;
    private final AuteurCourant auteurCourant;
    private final StockageMedia stockage;
    private final Clock horloge;
    private final FuseauGarage fuseau;

    public AdminCatalogueService(CategorieRepository categories,
                                 PrestationRepository prestations,
                                 PieceRepository pieces,
                                 HistoriqueModificationCatalogueRepository historiques,
                                 AuteurCourant auteurCourant,
                                 StockageMedia stockage,
                                 Clock horloge,
                                 FuseauGarage fuseau) {
        this.categories = categories;
        this.prestations = prestations;
        this.pieces = pieces;
        this.historiques = historiques;
        this.auteurCourant = auteurCourant;
        this.stockage = stockage;
        this.horloge = horloge;
        this.fuseau = fuseau;
    }

    // --- vues back-office --------------------------------------------------------------

    /** Prestations de la liste du back-office, actives et inactives, par page. */
    public Page<ArticleVueAdmin> prestationsPourAdmin(FiltreArticlesAdmin filtre, Pageable pagination) {
        return prestations.pourAdmin(filtre.categorieOuToutes(), filtre.actifs(),
                        MotifRecherche.de(filtre.termeOuVide()), pagination)
                .map(ArticleVueAdmin::de);
    }

    /** Catalogue complet des pièces, actives et inactives confondues, pour la composition d'un forfait. */
    public List<ArticleVueAdmin> piecesPourAdmin() {
        return pieces.catalogueComplet().stream().map(ArticleVueAdmin::de).toList();
    }

    /** Pièces de la liste du back-office, d'un rayon ou de tous quand {@code rayonOuTous} est nul, par page. */
    public Page<ArticleVueAdmin> piecesPourAdmin(Rayon rayonOuTous, FiltreArticlesAdmin filtre,
                                                 Pageable pagination) {
        Set<Rayon> rayons = rayonOuTous == null ? EnumSet.allOf(Rayon.class) : EnumSet.of(rayonOuTous);
        return pieces.pourAdmin(rayons, filtre.categorieOuToutes(), filtre.actifs(),
                        MotifRecherche.de(filtre.termeOuVide()), pagination)
                .map(ArticleVueAdmin::de);
    }

    public ArticleVueAdmin vuePrestation(UUID reference) {
        return ArticleVueAdmin.de(chargerPrestation(reference));
    }

    public ArticleVueAdmin vuePiece(UUID reference) {
        return ArticleVueAdmin.de(chargerPiece(reference));
    }

    /** Pièces consommées par la prestation quand le garage les fournit (V76). */
    public List<ComposantVue> compositionDe(UUID reference) {
        return chargerPrestation(reference).getComposition().stream().map(ComposantVue::de).toList();
    }

    public List<Categorie> categoriesDePrestations() {
        return categories.findByTypeAndActifTrueOrderByOrdreAsc(TypeCategorie.SERVICE);
    }

    public List<Categorie> categoriesDePieces() {
        return categories.findByTypeAndActifTrueOrderByOrdreAsc(TypeCategorie.PIECE);
    }

    // --- création (A1, A4) -------------------------------------------------------------

    /**
     * Crée une catégorie.
     *
     * @throws DoublonCatalogueException si le code est déjà utilise
     */
    @Transactional
    public Categorie creerCategorie(String code, String libelle, TypeCategorie type) {
        // Unicité du code : invariant technique, aucun code RM du CdC ne la couvre.
        if (categories.existsByCode(code)) {
            throw new DoublonCatalogueException("code", code,
                    "Le code de categorie « %s » est deja utilise.".formatted(code));
        }
        return categories.save(new Categorie(code, libelle, type));
    }

    /**
     * Crée une prestation rattachée à une catégorie de type SERVICE (A1).
     *
     * @throws DoublonCatalogueException si le code ou le nom sont déjà utilises
     * @throws RegleMetierException      si la catégorie est du mauvais type
     */
    @Transactional
    public Prestation creerPrestation(DonneesPrestation donnees) {
        // Unicité du code : invariant technique, sans code RM.
        if (prestations.existsByCode(donnees.code())) {
            throw new DoublonCatalogueException("code", donnees.code(),
                    "Le code de prestation « %s » est deja utilise.".formatted(donnees.code()));
        }
        // A1 : le nom du service est unique, validation serveur (le schéma n'impose
        // l'unicité que sur le code : ajouter une contrainte en base demanderait une
        // migration, hors périmètre de ce lot).
        if (prestations.existsByLibelleIgnoreCase(donnees.libelle())) {
            throw new DoublonCatalogueException("libelle", donnees.libelle(),
                    "Une prestation nommee « %s » existe deja.".formatted(donnees.libelle()));
        }
        Categorie categorie = categorieDeType(donnees.codeCategorie(), TypeCategorie.SERVICE);
        Prestation prestation = new Prestation(categorie, donnees.code(), donnees.libelle(),
                donnees.prixHtva(), donnees.dureeMinutes(),
                donnees.unite() == null ? UnitePrestation.FORFAIT : donnees.unite());
        prestation.setDescription(donnees.description());
        if (donnees.traductions() != null) {
            prestation.traduire(donnees.traductions());
        }
        prestation.setTauxTva(donnees.tauxTva());
        if (donnees.poseSeule() != null) {
            prestation.fixerPrix(donnees.prixHtva(), donnees.poseSeule().htva());
        }
        if (!donnees.actif()) {
            prestation.desactiver();
        }
        Prestation creee = prestations.save(prestation);
        historiserCreation(TypeEntiteCatalogue.PRESTATION, creee.getId(), creee.getCode());
        return creee;
    }

    /**
     * Crée une pièce rattachée à une catégorie de type PIECE (A4), avec son stock initial.
     *
     * @throws DoublonCatalogueException si la référence fabricant existe déjà
     * @throws RegleMetierException      si la catégorie est du mauvais type
     */
    @Transactional
    @PreAuthorize(ADMINISTRATEUR_OU_CLEF_D_ECRITURE)
    public Piece creerPiece(DonneesPiece donnees) {
        // Unicité de la référence fabricant : invariant technique, sans code RM.
        if (pieces.existsByReferenceFabricant(donnees.referenceFabricant())) {
            throw new DoublonCatalogueException("referenceFabricant", donnees.referenceFabricant(),
                    "La reference fabricant « %s » est deja enregistree."
                            .formatted(donnees.referenceFabricant()));
        }
        Categorie categorie = categorieDeType(donnees.codeCategorie(), TypeCategorie.PIECE);
        Piece piece = new Piece(categorie, donnees.referenceFabricant(), donnees.libelle(),
                donnees.prixHtva());
        piece.setMarque(donnees.marque());
        piece.setDescription(donnees.description());
        if (donnees.traductions() != null) {
            piece.traduire(donnees.traductions());
        }
        piece.setTauxTva(donnees.tauxTva());
        piece.setQuantiteStock(donnees.quantiteStock());
        piece.setSeuilAlerte(donnees.seuilAlerte());
        if (!donnees.actif()) {
            piece.desactiver();
        }
        Piece creee = pieces.save(piece);
        historiserCreation(TypeEntiteCatalogue.PIECE, creee.getId(), creee.getReferenceFabricant());
        return creee;
    }

    // --- modification (A2, A5) ---------------------------------------------------------

    /**
     * Modifie une prestation (A2). Le code, identité technique, est immuable : le
     * champ {@code code} des données est ignoré. Les documents déjà émis ne sont pas
     * touches : leurs lignes portent des valeurs figées.
     *
     * @throws DoublonCatalogueException si le nouveau nom est pris par une autre prestation
     * @throws RegleMetierException      si la catégorie visée est du mauvais type
     */
    @Transactional
    public Prestation modifierPrestation(UUID reference, DonneesPrestation donnees) {
        Prestation prestation = chargerPrestation(reference);
        // Unité fixée à la création (V72) : refusée avant toute autre modification.
        prestation.verifierUnite(donnees.unite());
        // A1 s'applique aussi à la modification : l'exclusion de sa propre référence
        // permet de re-soumettre le formulaire sans changer le nom.
        if (prestations.existsByLibelleIgnoreCaseAndReferenceNot(donnees.libelle(), reference)) {
            throw new DoublonCatalogueException("libelle", donnees.libelle(),
                    "Une prestation nommee « %s » existe deja.".formatted(donnees.libelle()));
        }
        // Photo AVANT prise après les refus : une modification rejetee n'a rien change,
        // elle n'a donc rien à historiser.
        Map<String, String> avant = etatDe(prestation);
        prestation.changerCategorie(categorieDeType(donnees.codeCategorie(), TypeCategorie.SERVICE));
        prestation.renommer(donnees.libelle());
        prestation.setDescription(donnees.description());
        if (donnees.traductions() != null) {
            prestation.traduire(donnees.traductions());
        }
        // Les deux prix ensemble : une baisse des deux ne doit pas buter sur l'ancien prix
        // pose seule. Sans prix pose seule fourni, celui en place reste.
        prestation.fixerPrix(donnees.prixHtva(), donnees.poseSeule() == null
                ? prestation.getPrixPoseSeuleHtva() : donnees.poseSeule().htva());
        prestation.setTauxTva(donnees.tauxTva());
        prestation.setDureeMinutes(donnees.dureeMinutes());
        if (donnees.actif()) {
            prestation.activer();
        } else {
            prestation.desactiver();
        }
        historiser(TypeEntiteCatalogue.PRESTATION, prestation.getId(), avant, etatDe(prestation));
        return prestation;
    }

    /**
     * Modifie une pièce (A5). La référence fabricant, ancre d'unicité, est immuable :
     * le champ correspondant des données est ignoré.
     *
     * @throws RegleMetierException si la catégorie visée est du mauvais type
     */
    @Transactional
    @PreAuthorize(ADMINISTRATEUR_OU_CLEF_D_ECRITURE)
    public Piece modifierPiece(UUID reference, DonneesPiece donnees) {
        Piece piece = chargerPiece(reference);
        Map<String, String> avant = etatDe(piece);
        piece.changerCategorie(categorieDeType(donnees.codeCategorie(), TypeCategorie.PIECE));
        piece.renommer(donnees.libelle());
        piece.setMarque(donnees.marque());
        piece.setDescription(donnees.description());
        if (donnees.traductions() != null) {
            piece.traduire(donnees.traductions());
        }
        piece.modifierPrix(donnees.prixHtva());
        piece.setTauxTva(donnees.tauxTva());
        piece.setQuantiteStock(donnees.quantiteStock());
        piece.setSeuilAlerte(donnees.seuilAlerte());
        if (donnees.actif()) {
            piece.activer();
        } else {
            piece.desactiver();
        }
        historiser(TypeEntiteCatalogue.PIECE, piece.getId(), avant, etatDe(piece));
        return piece;
    }

    // --- historique des modifications (A2, A5) -----------------------------------------

    /** Historique des modifications d'une prestation, du plus récent au plus ancien (A2). */
    public List<ModificationCatalogueVue> historiquePrestation(UUID reference) {
        return historique(TypeEntiteCatalogue.PRESTATION, chargerPrestation(reference).getId());
    }

    /** Historique des modifications d'une pièce, du plus récent au plus ancien (A5). */
    public List<ModificationCatalogueVue> historiquePiece(UUID reference) {
        return historique(TypeEntiteCatalogue.PIECE, chargerPiece(reference).getId());
    }

    private List<ModificationCatalogueVue> historique(TypeEntiteCatalogue type, Long entiteId) {
        return historiques.historiqueDe(type, entiteId).stream()
                .map(ligne -> ModificationCatalogueVue.de(ligne, fuseau.zone()))
                .toList();
    }

    // --- composition d'une prestation (V76) ---------------------------------------------

    /**
     * Ajoute une pièce à la composition de la prestation, ou change sa quantité. Le
     * changement s'écrit à l'historique du catalogue, composition avant et après.
     *
     * @throws be.autoservplus.catalogue.domain.CompositionRefuseeException prestation à
     *         l'heure, ou quantité inférieure à un
     */
    @Transactional
    public void fixerComposant(UUID prestationReference, UUID pieceReference, int quantite) {
        Prestation prestation = chargerPrestation(prestationReference);
        Piece piece = chargerPiece(pieceReference);
        String avant = compositionLisible(prestation);
        prestation.fixerComposant(piece, quantite);
        historiserComposition(prestation, avant);
    }

    /** Retire une pièce de la composition. Une pièce absente ne change rien et n'écrit rien. */
    @Transactional
    public void retirerComposant(UUID prestationReference, UUID pieceReference) {
        Prestation prestation = chargerPrestation(prestationReference);
        Piece piece = chargerPiece(pieceReference);
        String avant = compositionLisible(prestation);
        if (prestation.retirerComposant(piece)) {
            historiserComposition(prestation, avant);
        }
    }

    private void historiserComposition(Prestation prestation, String avant) {
        Map<String, String> etatAvant = new LinkedHashMap<>();
        etatAvant.put("composition", avant);
        Map<String, String> etatApres = new LinkedHashMap<>();
        etatApres.put("composition", compositionLisible(prestation));
        historiser(TypeEntiteCatalogue.PRESTATION, prestation.getId(), etatAvant, etatApres);
    }

    /**
     * Composition en texte pour l'historique : référence constructeur et quantité de chaque
     * pièce. La référence constructeur, et non le libellé, parce qu'elle ne change pas
     * (A5) : une ligne d'historique doit rester lisible après un renommage.
     */
    private static String compositionLisible(Prestation prestation) {
        if (prestation.getComposition().isEmpty()) {
            return null;
        }
        return prestation.getComposition().stream()
                .map(c -> c.getPiece().getReferenceFabricant() + " (" + c.getQuantite() + ")")
                .collect(Collectors.joining(", "));
    }

    // --- catégories (D11, RM-29) ------------------------------------------------------

    /** Toutes les catégories, actives et inactives, avec le nombre d'articles de chacune. */
    public List<CategorieVueAdmin> categoriesPourAdmin() {
        Map<Long, OccupationCategorie> parCategorie = categories.occupations().stream()
                .collect(Collectors.toMap(OccupationCategorie::getCategorie, occupation -> occupation));
        return categories.findAllByOrderByTypeDescOrdreAscLibelleAsc().stream()
                .map(categorie -> vue(categorie, parCategorie.get(categorie.getId())))
                .toList();
    }

    public CategorieVueAdmin vueCategorie(String code) {
        Categorie categorie = chargerCategorieParCode(code);
        return vue(categorie, categories.occupation(categorie.getId()));
    }

    /**
     * Crée une catégorie. Une catégorie de produits exige un rayon (ck_categorie_rayon),
     * une catégorie de prestations n'en a jamais : un rayon reçu pour elle est ignoré.
     *
     * @throws DoublonCatalogueException si le code est déjà pris
     */
    @Transactional
    public Categorie creerCategorie(DonneesCategorie donnees) {
        if (categories.existsByCode(donnees.code())) {
            throw new DoublonCatalogueException("code", donnees.code(),
                    "Le code de catégorie « %s » est déjà utilisé.".formatted(donnees.code()));
        }
        Categorie categorie = donnees.type() == TypeCategorie.PIECE
                ? new Categorie(donnees.code(), donnees.libelle(), rayonExige(donnees))
                : new Categorie(donnees.code(), donnees.libelle(), TypeCategorie.SERVICE);
        completer(categorie, donnees);
        return categories.save(categorie);
    }

    /**
     * Modifie le libellé, ses traductions, la description, l'ordre et, pour une catégorie
     * de produits, le rayon. Le code et le type ne changent pas : le code sert d'adresse
     * et de clé aux graines, et changer le type laisserait des prestations dans une
     * catégorie de produits.
     */
    @Transactional
    public void modifierCategorie(String code, DonneesCategorie donnees) {
        Categorie categorie = chargerCategorieParCode(code);
        categorie.renommer(donnees.libelle());
        if (categorie.getType() == TypeCategorie.PIECE) {
            categorie.ranger(rayonExige(donnees));
        }
        completer(categorie, donnees);
    }

    /**
     * Désactive une catégorie, refusé tant qu'elle porte des articles actifs. Les listes
     * publiques ne lisent le drapeau que pour la liste des catégories : une catégorie
     * désactivée avec ses articles les laisserait en vente sous une catégorie invisible.
     * Le refus dit combien d'articles désactiver ou déplacer d'abord.
     */
    @Transactional
    public void desactiverCategorie(String code) {
        Categorie categorie = chargerCategorieParCode(code);
        long actifs = categories.occupation(categorie.getId()).getActifs();
        if (actifs > 0) {
            throw new RefusTraduit(null, "admin.categories.erreur.desactivation", new Object[]{actifs},
                    "La catégorie « %s » porte %d article(s) actif(s).".formatted(code, actifs));
        }
        categorie.desactiver();
    }

    @Transactional
    public void activerCategorie(String code) {
        chargerCategorieParCode(code).activer();
    }

    /**
     * Supprime une catégorie, sous la garde <b>RM-29</b> : refusé dès qu'un article, même
     * inactif ou archivé, s'y rattache, le refus proposant la désactivation. Suppression
     * physique, comme celle d'un article jamais référencé : le code unique n'a pas d'index
     * partiel sur {@code deleted_at}, une suppression logique le gèlerait.
     *
     * <p>Les photos de la catégorie partent avec elle ({@code ON DELETE CASCADE}, V79).
     * Leurs fichiers ne sont effacés qu'une fois la transaction validée : effacés avant,
     * une annulation laisserait des lignes qui pointent vers des fichiers disparus.</p>
     */
    @Transactional
    public void supprimerCategorie(String code) {
        Categorie categorie = chargerCategorieParCode(code);
        long articles = categories.occupation(categorie.getId()).getArticles();
        if (articles > 0) {
            throw refusSuppressionCategorie(code, articles);
        }
        List<String> fichiers = categories.fichiersDesPhotos(categorie.getId());
        try {
            categories.delete(categorie);
            categories.flush();
        } catch (DataIntegrityViolationException e) {
            // Article rattaché entre le décompte et la suppression : la clé RESTRICT refuse.
            throw refusSuppressionCategorie(code, 1);
        }
        apresValidation(() -> fichiers.forEach(stockage::supprimer));
    }

    private static RefusTraduit refusSuppressionCategorie(String code, long articles) {
        return new RefusTraduit("RM-29", "admin.categories.erreur.suppression", new Object[]{articles},
                "La catégorie « %s » porte %d article(s) : seule la désactivation est permise.".formatted(code, articles));
    }

    private static CategorieVueAdmin vue(Categorie categorie, OccupationCategorie occupation) {
        return occupation == null
                ? CategorieVueAdmin.de(categorie, 0, 0)
                : CategorieVueAdmin.de(categorie, occupation.getArticles(), occupation.getActifs());
    }

    private static Rayon rayonExige(DonneesCategorie donnees) {
        if (donnees.rayon() == null) {
            throw new RefusTraduit(null, "admin.categories.erreur.rayon",
                    "Une catégorie de produits doit avoir un rayon.");
        }
        return donnees.rayon();
    }

    private static void completer(Categorie categorie, DonneesCategorie donnees) {
        categorie.traduire(donnees.libelleNl(), donnees.libelleEn());
        categorie.setDescription(donnees.description() == null || donnees.description().isBlank()
                ? null : donnees.description().trim());
        categorie.setOrdre(donnees.ordre());
    }

    private Categorie chargerCategorieParCode(String code) {
        return categories.findByCode(code)
                .orElseThrow(() -> new RessourceIntrouvableException("Categorie", code));
    }

    /** Hors transaction (tests, appel direct), l'action s'exécute tout de suite. */
    private static void apresValidation(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    // --- suppression ou désactivation (A3, A6) -----------------------------------------

    /** Diagnostic RM-29 pour l'écran de confirmation : l'action adequate est proposée. */
    public PropositionSuppression propositionSuppressionPrestation(UUID reference) {
        Prestation prestation = chargerPrestation(reference);
        return new PropositionSuppression(prestation.getReference(), prestation.getCode(),
                prestation.getLibelle(), prestations.nombreReferencesHistoriques(prestation.getId()),
                prestation.isActif());
    }

    /** Diagnostic RM-29 pour l'écran de confirmation : l'action adequate est proposée. */
    public PropositionSuppression propositionSuppressionPiece(UUID reference) {
        Piece piece = chargerPiece(reference);
        return new PropositionSuppression(piece.getReference(), piece.getReferenceFabricant(),
                piece.getLibelle(), pieces.nombreReferencesHistoriques(piece.getId()),
                piece.isActif());
    }

    /**
     * Supprime définitivement une prestation (A3), sous la garde <b>RM-29</b> : refusé
     * dès qu'un historique (réservation, panier, commande, intervention) la référence.
     * Seule la désactivation est alors permise.
     *
     * <p>Divergence assumée avec le principe « aucune suppression physique » du socle
     * ({@code BaseEntity}) : pour un élément jamais référence, la suppression définitive
     * du CdC est prise au pied de la lettre. Il n'y a aucun historique à protéger, et un
     * simple soft delete gelerait a jamais son code ou sa référence fabricant, les
     * contraintes d'unicité n'étant pas partielles sur {@code deleted_at}.</p>
     *
     * @throws SuppressionRefuseeException si au moins une référence existe
     */
    @Transactional
    public void supprimerDefinitivementPrestation(UUID reference) {
        Prestation prestation = chargerPrestation(reference);
        long referencesHistoriques = prestations.nombreReferencesHistoriques(prestation.getId());
        if (referencesHistoriques > 0) {
            throw new SuppressionRefuseeException(prestation.getLibelle(), referencesHistoriques);
        }
        supprimerEnBase(prestation.getLibelle(), () -> {
            prestations.delete(prestation);
            prestations.flush();
        });
    }

    /**
     * Supprime définitivement une pièce (A6), sous la même garde <b>RM-29</b> que la
     * prestation.
     *
     * @throws SuppressionRefuseeException si au moins une référence existe
     */
    @Transactional
    public void supprimerDefinitivementPiece(UUID reference) {
        Piece piece = chargerPiece(reference);
        long referencesHistoriques = pieces.nombreReferencesHistoriques(piece.getId());
        if (referencesHistoriques > 0) {
            throw new SuppressionRefuseeException(piece.getLibelle(), referencesHistoriques);
        }
        supprimerEnBase(piece.getLibelle(), () -> {
            pieces.delete(piece);
            pieces.flush();
        });
    }

    /**
     * Désactivation RM-28 : disparaît du catalogue public, reste lisible des historiques.
     * La bascule s'écrit à l'historique du catalogue comme toute modification : retirer un
     * article de la vente est une décision de gestion, et le journal d'audit doit dire qui
     * l'a prise. Sans effet ni trace si l'article est déjà dans l'état demandé.
     */
    @Transactional
    public void desactiverPrestation(UUID reference) {
        basculer(chargerPrestation(reference), false);
    }

    @Transactional
    public void activerPrestation(UUID reference) {
        basculer(chargerPrestation(reference), true);
    }

    /** Désactivation RM-28, tracée comme celle d'une prestation. */
    @Transactional
    public void desactiverPiece(UUID reference) {
        basculer(chargerPiece(reference), false);
    }

    @Transactional
    public void activerPiece(UUID reference) {
        basculer(chargerPiece(reference), true);
    }

    /**
     * Retire une pièce de la vente par l'API : la désactivation de RM-28, ouverte à une clé
     * d'API qui porte la suppression. Elle reste lisible des historiques et le gérant peut
     * la réactiver.
     */
    @Transactional
    @PreAuthorize("hasRole('ADMINISTRATEUR') or hasAuthority('PORTEE_SUPPRESSION')")
    public void retirerPiece(UUID reference) {
        basculer(chargerPiece(reference), false);
    }

    private void basculer(Prestation prestation, boolean actif) {
        Map<String, String> avant = etatDe(prestation);
        if (actif) {
            prestation.activer();
        } else {
            prestation.desactiver();
        }
        historiser(TypeEntiteCatalogue.PRESTATION, prestation.getId(), avant, etatDe(prestation));
    }

    private void basculer(Piece piece, boolean actif) {
        Map<String, String> avant = etatDe(piece);
        if (actif) {
            piece.activer();
        } else {
            piece.desactiver();
        }
        historiser(TypeEntiteCatalogue.PIECE, piece.getId(), avant, etatDe(piece));
    }

    // --- stock -------------------------------------------------------------------------

    /** Pièces dont le stock a atteint le seuil d'alerte, pour le tableau de bord du gérant. */
    public List<Piece> piecesEnAlerteDeStock() {
        return pieces.enAlerteDeStock();
    }

    @Transactional
    public void reapprovisionner(UUID reference, int quantite) {
        chargerPiece(reference).ajouterAuStock(quantite);
    }

    // --- helpers -----------------------------------------------------------------------

    /**
     * Écrit l'historique d'une modification (A2, A5) : <b>une ligne par champ
     * réellement modifié</b>, dans la même transaction que la modification elle-même.
     * Un échec ultérieur annule le changement et sa trace ensemble : le journal ne
     * peut ni manquer une modification ni en inventer une.
     *
     * <p>Le diff se fait sur deux photos <b>textuelles</b> de l'entité plutôt que
     * champ a champ en Java. Deux conséquences voulues : la normalisation (échelle des
     * montants notamment) a lieu une seule fois, si bien qu'un prix re-soumis
     * « 75.0 » contre « 75.00 » stocké ne produit aucune ligne fantôme. Et la valeur
     * comparée est exactement celle qui sera stockée, sans traduction intermédiaire.</p>
     *
     * <p>Une seule lecture de l'horloge et une seule résolution de l'auteur pour tout
     * le lot : les lignes d'une même modification partagent leur horodatage, ce qui les
     * rend reconnaissables comme un seul geste d'administration.</p>
     */
    /**
     * Trace la création d'un article : une ligne, sous le champ {@code creation}, qui porte
     * son code ou sa référence de fabricant. Sans elle, le journal d'audit disait qui avait
     * changé un prix mais pas qui avait mis l'article au catalogue. Ses valeurs initiales ne
     * sont pas recopiées : elles se lisent sur l'article, puis sur les lignes suivantes.
     */
    private void historiserCreation(TypeEntiteCatalogue type, Long entiteId, String identifiant) {
        historiques.save(new HistoriqueModificationCatalogue(type, entiteId, CHAMP_CREATION, null, identifiant,
                horloge.instant(), auteurCourant.resoudre()));
    }

    private void historiser(TypeEntiteCatalogue type, Long entiteId,
                            Map<String, String> avant, Map<String, String> apres) {
        Instant maintenant = horloge.instant();
        Utilisateur auteur = auteurCourant.resoudre();
        avant.forEach((champ, valeurAvant) -> {
            String valeurApres = apres.get(champ);
            if (!Objects.equals(valeurAvant, valeurApres)) {
                historiques.save(new HistoriqueModificationCatalogue(
                        type, entiteId, champ, valeurAvant, valeurApres, maintenant, auteur));
            }
        });
    }

    /**
     * Photo des champs <b>métier</b> d'une prestation, dans l'ordre du formulaire.
     * Les colonnes d'audit ({@code created_*}, {@code updated_*}) en sont exclues :
     * elles décrivent l'écriture, pas la décision de gestion. Les historiser
     * reviendrait à journaliser le journal. Le code n'y figure pas non plus : identité
     * technique immuable, la modification ne peut pas le changer.
     *
     * <p>{@code LinkedHashMap} et non {@code Map.of} : l'ordre d'insertion détermine
     * l'ordre des lignes écrites pour une même modification, et les valeurs sont
     * nullables (une description peut ne pas exister).</p>
     */
    private static Map<String, String> etatDe(Prestation prestation) {
        Map<String, String> etat = new LinkedHashMap<>();
        etat.put("categorie", prestation.getCategorie().getCode());
        etat.put("libelle", prestation.getLibelle());
        etat.put("description", prestation.getDescription());
        etat.put("prixHtva", montant(prestation.getPrixHtva()));
        etat.put("prixPoseSeuleHtva", montant(prestation.getPrixPoseSeuleHtva()));
        etat.put("tauxTva", montant(prestation.getTauxTva()));
        etat.put("dureeMinutes", String.valueOf(prestation.getDureeMinutes()));
        etat.put("actif", String.valueOf(prestation.isActif()));
        noterTraductions(etat, prestation.getTraductions());
        return etat;
    }

    /** Photo des champs métier d'une pièce. La référence fabricant, immuable, en est exclue. */
    private static Map<String, String> etatDe(Piece piece) {
        Map<String, String> etat = new LinkedHashMap<>();
        etat.put("categorie", piece.getCategorie().getCode());
        etat.put("libelle", piece.getLibelle());
        etat.put("marque", piece.getMarque());
        etat.put("description", piece.getDescription());
        etat.put("prixHtva", montant(piece.getPrixHtva()));
        etat.put("tauxTva", montant(piece.getTauxTva()));
        etat.put("quantiteStock", String.valueOf(piece.getQuantiteStock()));
        etat.put("seuilAlerte", String.valueOf(piece.getSeuilAlerte()));
        etat.put("actif", String.valueOf(piece.isActif()));
        noterTraductions(etat, piece.getTraductions());
        return etat;
    }

    /**
     * Les quatre traductions sont des champs métier comme le libellé français : un
     * libellé néerlandais changé change ce que lit le client, et ce qui se fige sur sa
     * facture.
     */
    private static void noterTraductions(Map<String, String> etat, Traductions traductions) {
        etat.put("libelleNl", traductions.getLibelleNl());
        etat.put("libelleEn", traductions.getLibelleEn());
        etat.put("descriptionNl", traductions.getDescriptionNl());
        etat.put("descriptionEn", traductions.getDescriptionEn());
    }

    /**
     * Forme canonique d'un montant ou d'un taux : deux décimales, comme les colonnes
     * {@code numeric(_, 2)} du schéma. Sans cette normalisation, la comparaison
     * textuelle prendrait « 21 » et « 21.00 » pour deux valeurs différentes et
     * inventerait une modification à chaque re-soumission du formulaire.
     */
    private static String montant(BigDecimal valeur) {
        return valeur == null ? null : valeur.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * Exécute le DELETE avec flush immédiat : si une référence est apparue entre le
     * comptage et la suppression, la FK {@code ON DELETE RESTRICT} refuse, seconde
     * ligne de defense de RM-29, la course est traduite en refus métier plutôt qu'en
     * erreur 500 au commit.
     */
    private void supprimerEnBase(String libelle, Runnable suppression) {
        try {
            suppression.run();
        } catch (DataIntegrityViolationException e) {
            throw new SuppressionRefuseeException(libelle, 1);
        }
    }

    private Prestation chargerPrestation(UUID reference) {
        return prestations.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Prestation", reference));
    }

    private Piece chargerPiece(UUID reference) {
        return pieces.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Piece", reference));
    }

    /**
     * Charge une catégorie et vérifie sa cohérence de type : une prestation vit dans
     * une catégorie SERVICE, une pièce dans une catégorie PIECE. L'entité redouble
     * cette garde dans {@code changerCategorie} : ici, le refus produit un message
     * métier uniforme pour la création comme pour la modification.
     */
    private Categorie categorieDeType(String code, TypeCategorie typeAttendu) {
        Categorie categorie = categories.findByCode(code)
                .orElseThrow(() -> new RessourceIntrouvableException("Categorie", code));
        if (categorie.getType() != typeAttendu) {
            throw new RegleMetierException(typeAttendu == TypeCategorie.SERVICE
                    ? "La categorie « %s » est destinee aux pieces, pas aux prestations.".formatted(code)
                    : "La categorie « %s » est destinee aux prestations, pas aux pieces.".formatted(code));
        }
        return categorie;
    }
}
