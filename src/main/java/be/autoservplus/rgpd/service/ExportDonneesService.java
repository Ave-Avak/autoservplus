package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.galerie.domain.Photo;
import be.autoservplus.identite.domain.Consentement;
import be.autoservplus.identite.domain.HistoriqueStatutUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.EvenementSecuriteCompteRepository;
import be.autoservplus.identite.repository.HistoriqueStatutUtilisateurRepository;
import be.autoservplus.identite.repository.ModificationCompteRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.reservation.domain.RetenueCreneau;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.rgpd.repository.AbonnementAgendaExportRepository;
import be.autoservplus.rgpd.repository.AjoutAuPanier;
import be.autoservplus.rgpd.repository.AvisExportRepository;
import be.autoservplus.rgpd.repository.CommandeExportRepository;
import be.autoservplus.rgpd.repository.ConversationExportRepository;
import be.autoservplus.rgpd.repository.DevisExportRepository;
import be.autoservplus.rgpd.repository.FactureExportRepository;
import be.autoservplus.rgpd.repository.ConsentementExportRepository;
import be.autoservplus.rgpd.repository.InterventionExportRepository;
import be.autoservplus.rgpd.repository.NotificationExportRepository;
import be.autoservplus.rgpd.repository.PanierExportRepository;
import be.autoservplus.rgpd.repository.PhotoExportRepository;
import be.autoservplus.rgpd.repository.RdvExportRepository;
import be.autoservplus.rgpd.repository.VehiculeExportRepository;
import be.autoservplus.rgpd.service.dto.ExportDonnees;
import be.autoservplus.rgpd.service.dto.FichierExport;
import be.autoservplus.stockage.service.StockageMedia;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.Panier;
import be.autoservplus.vente.repository.PanierRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Export des données personnelles d'un membre (F22 : droit d'accès, article 15
 * RGPD).
 *
 * <p>Service d'agrégation <b>strictement en lecture</b> : {@code readOnly = true}
 * sur toute la classe, et les repositories du module étendent
 * {@code Repository} sans méthode d'écriture. Exercer un droit d'accès ne modifie
 * rien : la seule trace laissée est l'horodatage en mémoire de
 * {@link RegistreExportsRecents}, qui sert la limite de fréquence et ne touche pas
 * au dossier de la personne.
 *
 * <p><b>Deux gardes</b> avant qu'un octet ne soit produit, dans cet ordre :
 * <ol>
 *   <li>le mot de passe est reconfirmé, car une session ouverte ne suffit pas à
 *       rassembler tout le dossier d'une personne en un seul fichier.</li>
 *   <li>la limite d'un export par 24 heures est vérifiée.</li>
 * </ol>
 * L'ordre n'est pas indifférent : une mauvaise saisie de mot de passe ne doit ni
 * consommer le quota, ni renseigner sur la fréquence des exports d'un compte dont
 * on ne détient pas le mot de passe.
 *
 * <p><b>Étanchéité</b> : l'identité vient du contexte de sécurité, transmise en
 * adresse de courriel par le contrôleur ({@code @AuthenticationPrincipal}), jamais
 * d'un paramètre de requête. Chaque requête du module filtre sur cette adresse : il
 * n'existe aucun chemin par lequel l'export d'un membre pourrait contenir la donnée
 * d'un autre. L'ownership n'est pas vérifié après coup, il est la condition même du
 * chargement.
 *
 * <p><b>Chargement</b> : {@code open-in-view} étant désactivé, chaque requête
 * charge d'avance ce que la conversion en objet de transfert lira. Le coût est
 * borné (une requête par section, deux pour les commandes et leurs lignes)
 * indépendamment du volume : aucun N+1.
 *
 * <p><b>Suppressions logiques</b> : une ligne masquée par {@code deleted_at} est
 * toujours détenue, l'article 15 la vise donc. Le parc du membre est lu par
 * requête native pour passer outre le {@code @SQLRestriction} de {@code Vehicule} :
 * seule entité que l'application supprime effectivement de façon logique, et
 * chaque véhicule sort marqué {@code supprime} avec sa date. Les sections atelier
 * en dépendent : joindre {@code Vehicule} y aurait fait disparaître les
 * rendez-vous et interventions d'un véhicule retiré du parc, alors que la
 * suppression est logique précisément pour préserver cet historique. La plaque y
 * est donc rapprochée depuis ce parc, jamais lue sur la relation.
 *
 * <p><b>Échanges avec le garage</b> : chaque fil et ses messages (expéditeur, corps, date
 * d'envoi, date de lecture), les notifications de l'espace membre et les avis déposés,
 * publiés ou non. L'article 15 vise toutes les données traitées, et ces trois-là le sont
 * depuis les lots qui les ont livrés.
 *
 * <p><b>Archive</b> : le document structuré et les copies des photos d'intervention
 * qu'il déclare ({@link ArchiveExport}). Un fichier absent du disque reste déclaré,
 * sans copie, et l'export n'échoue pas pour autant.
 *
 * <p><b>Factures</b> : restituées depuis l'entité {@code Facture} du module
 * facturation, et non déduites des commandes payées. Une commande payée n'est pas
 * une facture : cette dernière porte un numéro légal d'une suite continue, sa
 * propre date d'émission et des montants figés à l'émission. Les deux sections
 * coexistent : une commande annulée n'a pas de facture, et la commande reste une
 * donnée détenue à part entière.
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("isAuthenticated()")
public class ExportDonneesService {

    private static final Logger JOURNAL = LoggerFactory.getLogger(ExportDonneesService.class);

    /**
     * Nom du fichier remis, date du jour incluse. Volontairement non traduit : ce
     * n'est pas un libellé d'interface mais l'identité d'un document que la
     * personne archivera, et qui doit rester reconnaissable d'un export à l'autre.
     */
    private static final String MOTIF_NOM_FICHIER = "mes-donnees-%s.zip";

    private final UtilisateurRepository utilisateurs;
    private final VehiculeExportRepository vehicules;
    private final RdvExportRepository rendezVous;
    private final AbonnementAgendaExportRepository abonnementsAgenda;
    private final InterventionExportRepository interventions;
    private final CommandeExportRepository commandes;
    private final FactureExportRepository factures;
    private final DevisExportRepository devis;
    private final ConversationExportRepository fils;
    private final NotificationExportRepository notificationsExport;
    private final AvisExportRepository avis;
    private final ConsentementExportRepository consentements;
    private final PanierRepository paniers;
    private final PanierExportRepository panierExport;
    private final PhotoExportRepository photos;
    private final StockageMedia stockage;
    private final EvenementSecuriteCompteRepository evenementsSecurite;
    private final ModificationCompteRepository modificationsCompte;
    private final HistoriqueStatutUtilisateurRepository statutsCompte;
    private final CatalogueTraitements catalogue;
    private final SerialiseurExportJson serialiseur;
    private final RegistreExportsRecents registre;
    private final PasswordEncoder encodeur;
    private final Clock horloge;

    public ExportDonneesService(UtilisateurRepository utilisateurs,
                                VehiculeExportRepository vehicules,
                                RdvExportRepository rendezVous,
                                AbonnementAgendaExportRepository abonnementsAgenda,
                                InterventionExportRepository interventions,
                                CommandeExportRepository commandes,
                                FactureExportRepository factures,
                                DevisExportRepository devis,
                                ConversationExportRepository fils,
                                NotificationExportRepository notificationsExport,
                                AvisExportRepository avis,
                                ConsentementExportRepository consentements,
                                PanierRepository paniers,
                                PanierExportRepository panierExport,
                                PhotoExportRepository photos,
                                StockageMedia stockage,
                                EvenementSecuriteCompteRepository evenementsSecurite,
                                ModificationCompteRepository modificationsCompte,
                                HistoriqueStatutUtilisateurRepository statutsCompte,
                                CatalogueTraitements catalogue,
                                SerialiseurExportJson serialiseur,
                                RegistreExportsRecents registre,
                                PasswordEncoder encodeur,
                                Clock horloge) {
        this.utilisateurs = utilisateurs;
        this.vehicules = vehicules;
        this.rendezVous = rendezVous;
        this.abonnementsAgenda = abonnementsAgenda;
        this.interventions = interventions;
        this.commandes = commandes;
        this.factures = factures;
        this.devis = devis;
        this.fils = fils;
        this.notificationsExport = notificationsExport;
        this.avis = avis;
        this.consentements = consentements;
        this.paniers = paniers;
        this.panierExport = panierExport;
        this.photos = photos;
        this.stockage = stockage;
        this.evenementsSecurite = evenementsSecurite;
        this.modificationsCompte = modificationsCompte;
        this.statutsCompte = statutsCompte;
        this.catalogue = catalogue;
        this.serialiseur = serialiseur;
        this.registre = registre;
        this.encodeur = encodeur;
        this.horloge = horloge;
    }

    /**
     * Produit le fichier d'export après les deux gardes de F22.
     *
     * <p>Le quota n'est consommé qu'une fois le document réellement produit : une
     * sérialisation qui échouerait ne doit pas priver le membre de son droit
     * pendant vingt-quatre heures.
     *
     * @throws ReauthentificationEchoueeException si le mot de passe ne correspond pas
     * @throws ExportTropRecentException          si un export date de moins de 24 heures
     */
    public FichierExport exporter(String email, String motDePasse) {
        Utilisateur membre = charger(email);
        exigerMotDePasse(membre, motDePasse);
        exigerDelaiEcoule(email);

        Map<String, String> joints = new LinkedHashMap<>();
        byte[] document = serialiseur.enJson(assembler(membre, email, joints));
        Map<String, byte[]> fichiers = new LinkedHashMap<>();
        joints.forEach((nom, chemin) -> fichiers.put(nom, stockage.lire(chemin)));
        byte[] contenu = ArchiveExport.zipper(document, fichiers);
        registre.enregistrer(email);
        JOURNAL.info("Export RGPD produit pour le compte {}", membre.getReference());
        return new FichierExport(nomDuFichier(), contenu);
    }

    /**
     * Temps restant avant un nouvel export. Vide si le membre peut exporter.
     *
     * <p>Expose au contrôleur ce que la garde utilise elle-même : l'écran annonce
     * l'échéance avant la tentative, il ne la découvre pas par un refus.
     */
    public Optional<Duration> attenteRestante(String email) {
        return registre.attenteRestante(email);
    }

    /**
     * Assemble l'export complet du membre : ses données, le rappel légal du
     * traitement, et les notes d'exclusion.
     *
     * <p>Le rappel légal et les exclusions sont résolus dans la <b>langue du
     * membre</b> (colonne {@code langue}), pas dans celle de la requête : le
     * fichier se relit longtemps après la session qui l'a produit.
     *
     * @throws RessourceIntrouvableException si l'adresse ne correspond à aucun
     *         compte : impossible pour un utilisateur authentifié, mais un export
     *         ne se construit pas sur un titulaire supposé
     */
    public ExportDonnees assembler(String email) {
        return assembler(charger(email), email, new LinkedHashMap<>());
    }

    /**
     * Refus si le mot de passe fourni ne correspond pas à l'empreinte du compte.
     *
     * <p>La comparaison passe par l'encodeur du projet ({@code BCrypt}, coût 12),
     * jamais par une égalité de chaînes : l'empreinte ne se compare pas, elle se
     * vérifie. Le {@code null} est écarté avant l'appel ({@code BCrypt} ne
     * l'accepte pas) et vaut échec, pas exception technique.
     */
    private void exigerMotDePasse(Utilisateur membre, String motDePasse) {
        if (motDePasse == null || motDePasse.isEmpty()
                || !encodeur.matches(motDePasse, membre.getMotDePasseHache())) {
            JOURNAL.warn("Export RGPD refuse : re-authentification echouee pour {}",
                    membre.getReference());
            throw new ReauthentificationEchoueeException();
        }
    }

    private void exigerDelaiEcoule(String email) {
        registre.attenteRestante(email).ifPresent(attente -> {
            throw new ExportTropRecentException(attente);
        });
    }

    private Utilisateur charger(String email) {
        return utilisateurs.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
    }

    /** Date du jour à l'horloge injectée : le nom du fichier reste testable. */
    private String nomDuFichier() {
        return MOTIF_NOM_FICHIER.formatted(LocalDate.now(horloge));
    }

    /**
     * @param joints reçoit, par son chemin dans l'archive, le chemin de stockage de
     *               chaque fichier que le document déclare
     */
    private ExportDonnees assembler(Utilisateur membre, String email, Map<String, String> joints) {
        Locale langue = Locale.forLanguageTag(membre.getLangue().name());
        List<Consentement> preuves = consentements.pourMembre(email);

        // Parc complet du membre, suppressions logiques comprises : c'est la seule
        // liste qui dise ce qui est réellement détenu, et elle sert de référence
        // aux sections atelier, dont les jointures vers Véhicule auraient filtré
        // les dossiers d'un véhicule retiré du parc.
        List<Vehicule> parc = vehicules.pourMembre(membre.getId());
        Map<Long, String> plaques = parc.stream()
                .collect(Collectors.toMap(Vehicule::getId, Vehicule::getPlaque));
        // L'auteur d'une action est le membre lui-même ou le garage, jamais un administrateur
        // nommé. Une action sans auteur vient d'un traitement du garage (échéance, relance).
        String garage = catalogue.auteur(false, langue);
        String vous = catalogue.auteur(true, langue);
        Function<Utilisateur, String> auteur =
                qui -> qui != null && membre.getId().equals(qui.getId()) ? vous : garage;

        return new ExportDonnees(
                Instant.now(horloge),
                new ExportDonnees.DonneesPersonnelles(
                        ExportDonnees.ProfilExport.de(membre, preuves),
                        parc.stream().map(ExportDonnees.VehiculeExport::de).toList(),
                        panierEnCours(email),
                        commandesAvecLignes(email, plaques, garage, auteur),
                        facturesAvecEncaissements(email),
                        devis.pourMembre(email).stream()
                                .map(ExportDonnees.DevisExport::de)
                                .toList(),
                        rendezVous.pourMembre(email).stream()
                                .map(rdv -> ExportDonnees.RdvExport.de(rdv, plaque(plaques, rdv.getVehicule())))
                                .toList(),
                        abonnementsAgenda.pourMembre(email).stream()
                                .map(ExportDonnees.AbonnementAgendaExport::de)
                                .toList(),
                        interventionsDuParc(plaques, joints, auteur),
                        fils.pourMembre(email).stream().map(ExportDonnees.FilExport::de).toList(),
                        notificationsExport.pourMembre(email).stream()
                                .map(ExportDonnees.NotificationExport::de)
                                .toList(),
                        avis.pourMembre(email).stream().map(ExportDonnees.AvisExport::de).toList(),
                        preuves.stream().map(ExportDonnees.ConsentementExport::de).toList(),
                        ExportDonnees.ConnexionExport.de(membre,
                                evenementsSecurite.evenementsDe(membre.getId())),
                        modificationsCompte.historiqueDe(membre.getId()).stream()
                                .map(ExportDonnees.ModificationCompteExport::de)
                                .toList(),
                        statutsCompte.historiqueDe(membre.getId()).stream()
                                .sorted(Comparator.comparing(HistoriqueStatutUtilisateur::getHorodatage)
                                        .thenComparing(HistoriqueStatutUtilisateur::getId))
                                .map(changement -> ExportDonnees.ChangementStatutCompteExport.de(changement,
                                        auteur.apply(changement.getAuteur())))
                                .toList()),
                catalogue.informationsTraitement(langue),
                catalogue.exclusions(langue));
    }

    /**
     * Interventions portant sur les véhicules du membre, y compris ceux qu'il a
     * retirés de son parc.
     *
     * <p>Sans véhicule, pas d'intervention possible : le cas sort avant la requête
     * plutôt que de soumettre un {@code IN ()} vide à la base.
     */
    private List<ExportDonnees.InterventionExport> interventionsDuParc(Map<Long, String> plaques,
                                                                      Map<String, String> joints,
                                                                      Function<Utilisateur, String> auteur) {
        if (plaques.isEmpty()) {
            return List.of();
        }
        List<Intervention> dossiers = interventions.pourVehicules(plaques.keySet());
        if (dossiers.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ExportDonnees.PhotoExport>> photosParIntervention =
                photosDesInterventions(dossiers, joints);
        Map<Long, List<ExportDonnees.EtapeDossierExport>> chronologies = interventions.chronologieDe(dossiers)
                .stream()
                .collect(Collectors.groupingBy(etape -> etape.getIntervention().getId(),
                        Collectors.mapping(etape -> ExportDonnees.EtapeDossierExport.de(etape,
                                auteur.apply(etape.getAuteur())), Collectors.toList())));
        Map<Long, List<ExportDonnees.JournalPieceIncluseExport>> journaux = interventions
                .journalDesPiecesIncluses(dossiers).stream()
                .collect(Collectors.groupingBy(entree -> entree.getIntervention().getId(),
                        Collectors.mapping(entree -> ExportDonnees.JournalPieceIncluseExport.de(entree,
                                auteur.apply(entree.getAuteur())), Collectors.toList())));
        return dossiers.stream()
                .map(intervention -> ExportDonnees.InterventionExport.de(intervention,
                        plaque(plaques, intervention.getVehicule()),
                        photosParIntervention.getOrDefault(intervention.getId(), List.of()),
                        chronologies.getOrDefault(intervention.getId(), List.of()),
                        journaux.getOrDefault(intervention.getId(), List.of())))
                .toList();
    }

    /**
     * Photos des interventions, chacune nommée dans l'archive par sa référence.
     *
     * <p>Un fichier qui manque sur le disque (volume restauré, effacement manuel) laisse
     * la photo déclarée sans copie, avec un WARN : refuser l'export priverait le membre
     * de tout le reste de son dossier pour une image.</p>
     */
    private Map<Long, List<ExportDonnees.PhotoExport>> photosDesInterventions(
            List<Intervention> dossiers, Map<String, String> joints) {
        if (dossiers.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<ExportDonnees.PhotoExport>> parIntervention = new LinkedHashMap<>();
        for (Photo photo : photos.pourInterventions(dossiers.stream().map(Intervention::getId).toList())) {
            String nom = null;
            if (stockage.existe(photo.getChemin())) {
                nom = "photos/" + photo.getReference() + extension(photo.getChemin());
                joints.put(nom, photo.getChemin());
            } else {
                JOURNAL.warn("Export RGPD : fichier absent pour la photo {}, declaree sans copie",
                        photo.getReference());
            }
            parIntervention.computeIfAbsent(photo.getIntervention().getId(), cle -> new ArrayList<>())
                    .add(new ExportDonnees.PhotoExport(nom, photo.getTexteAlt()));
        }
        return parIntervention;
    }

    /** Extension du fichier stocké, point compris, ou rien s'il n'en a pas. */
    private static String extension(String chemin) {
        int point = chemin.lastIndexOf('.');
        return point < chemin.lastIndexOf('/') + 1 ? "" : chemin.substring(point);
    }

    /**
     * Plaque du véhicule, rapprochée par identifiant.
     *
     * <p>Lire {@code vehicule.getPlaque()} directement ferait initialiser le proxy
     * paresseux, et l'initialisation par identifiant applique le
     * {@code @SQLRestriction} : un véhicule supprimé lèverait
     * {@code EntityNotFoundException}. Seul l'identifiant est lu sur le proxy : il
     * vient de la clé étrangère, sans accès à la base.
     */
    private static String plaque(Map<Long, String> plaques, Vehicule vehicule) {
        return vehicule == null ? null : plaques.get(vehicule.getId());
    }

    /**
     * Panier en cours du membre, lignes comprises.
     *
     * <p>Le contenu vient du repository du module {@code vente}, dont la requête
     * charge déjà panier, lignes et pièces d'un coup. La date d'ajout de chaque
     * ligne, elle, passe par une projection du module {@code rgpd} : l'entité
     * mappe {@code created_at} mais ne l'expose pas, et lui ajouter un accesseur
     * modifierait {@code vente}.
     *
     * <p>Une lecture ne crée jamais de panier : RM-19 réserve le trouve-ou-crée aux
     * chemins d'écriture. Un membre sans panier obtient une section vide, pas une
     * ligne en base.
     */
    private ExportDonnees.PanierExport panierEnCours(String email) {
        return paniers.findByMembreEmail(email)
                .map(panier -> ExportDonnees.PanierExport.de(panier, datesAjout(panier)))
                .orElseGet(ExportDonnees.PanierExport::vide);
    }

    private Map<Long, Instant> datesAjout(Panier panier) {
        return panierExport.datesAjout(panier.getId()).stream()
                .collect(Collectors.toMap(AjoutAuPanier::ligneId, AjoutAuPanier::dateAjout));
    }

    /**
     * Commandes du membre, chacune avec ses lignes, ses créneaux choisis, ses paiements, ses
     * rétractations et les corrections du garage. Chaque nature est ramenée en une seule
     * requête pour toutes les commandes, puis regroupée en mémoire : le nombre de requêtes ne
     * dépend pas du nombre de commandes.
     *
     * <p>Le cas « aucune commande » sort avant la seconde requête : un
     * {@code IN ()} vide n'a pas de sens et n'a pas à être soumis à la base.
     */
    /** Factures du membre, chacune avec ses encaissements au comptoir (V75), annulés compris. */
    private List<ExportDonnees.FactureExport> facturesAvecEncaissements(String email) {
        Map<Long, List<ExportDonnees.EncaissementExport>> parFacture = factures.encaissementsPourMembre(email)
                .stream()
                .collect(Collectors.groupingBy(e -> e.getFacture().getId(),
                        Collectors.mapping(ExportDonnees.EncaissementExport::de, Collectors.toList())));
        return factures.pourMembre(email).stream()
                .map(f -> ExportDonnees.FactureExport.de(f, parFacture.getOrDefault(f.getId(), List.of())))
                .toList();
    }

    private List<ExportDonnees.CommandeExport> commandesAvecLignes(String email, Map<Long, String> plaques,
                                                                   String garage,
                                                                   Function<Utilisateur, String> auteur) {
        List<Commande> commandesDuMembre = commandes.pourMembre(email);
        if (commandesDuMembre.isEmpty()) {
            return List.of();
        }
        Map<Long, List<LignePanier>> lignesParCommande = commandes.lignesDe(commandesDuMembre)
                .stream()
                .collect(Collectors.groupingBy(ligne -> ligne.getCommande().getId()));
        Map<Long, List<ExportDonnees.CreneauChoisiExport>> creneaux = commandes
                .creneauxChoisisDe(commandesDuMembre.stream().map(Commande::getId).toList()).stream()
                .collect(Collectors.groupingBy(RetenueCreneau::getCommandeId,
                        Collectors.mapping(retenue -> ExportDonnees.CreneauChoisiExport.de(retenue,
                                plaques.get(retenue.getVehiculeId())), Collectors.toList())));
        Map<Long, List<ExportDonnees.PaiementExport>> paiements = commandes.paiementsDe(commandesDuMembre)
                .stream()
                .collect(Collectors.groupingBy(paiement -> paiement.getCommande().getId(),
                        Collectors.mapping(paiement -> ExportDonnees.PaiementExport.de(paiement, garage),
                                Collectors.toList())));
        Map<Long, List<ExportDonnees.RetractationExport>> retractations = commandes
                .retractationsDe(commandesDuMembre).stream()
                .collect(Collectors.groupingBy(demande -> demande.getCommande().getId(),
                        Collectors.mapping(demande -> ExportDonnees.RetractationExport.de(demande, garage),
                                Collectors.toList())));
        Map<Long, List<ExportDonnees.ModificationCommandeExport>> modifications = commandes
                .modificationsDe(commandesDuMembre).stream()
                .collect(Collectors.groupingBy(modification -> modification.getCommande().getId(),
                        Collectors.mapping(modification -> ExportDonnees.ModificationCommandeExport.de(
                                modification, auteur.apply(modification.getAuteur())), Collectors.toList())));

        return commandesDuMembre.stream()
                .map(commande -> ExportDonnees.CommandeExport.de(commande,
                        lignesParCommande.getOrDefault(commande.getId(), List.of()),
                        new ExportDonnees.SuiteDeCommande(
                                creneaux.getOrDefault(commande.getId(), List.of()),
                                paiements.getOrDefault(commande.getId(), List.of()),
                                retractations.getOrDefault(commande.getId(), List.of()),
                                modifications.getOrDefault(commande.getId(), List.of()))))
                .toList();
    }
}
