package be.autoservplus.vente.service;

import be.autoservplus.reservation.service.RetenueCreneauService;
import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.i18n.LanguesSupportees;
import org.springframework.context.i18n.LocaleContextHolder;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.identite.domain.Consentement;
import be.autoservplus.identite.domain.TypeDocumentConsentement;
import be.autoservplus.identite.repository.ConsentementRepository;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.service.VersionsDocumentsService;
import be.autoservplus.reservation.domain.RetenueCreneau;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.MotifAnnulationCommande;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.Panier;
import be.autoservplus.vente.domain.SituationPaiement;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.domain.VehiculeDesigne;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import be.autoservplus.vente.repository.PanierRepository;
import be.autoservplus.vente.web.dto.CommandeDetailVue;
import be.autoservplus.vente.web.dto.CommandeHistoriqueVue;
import be.autoservplus.vente.web.dto.ConfirmationCommandeVue;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.Comparator;
import java.util.EnumSet;
import java.time.LocalDate;
import java.time.Instant;
import java.time.Duration;
import java.time.Clock;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Conversion du panier validé en commande (première moitié de F14, sans paiement).
 *
 * <p><b>Atomicité</b> : gardes (CGV, panier non vide, pièces actives, stock),
 * création de la commande, réaffectation des lignes et preuve d'acceptation des
 * CGV vivent dans UNE transaction. Un refus n'écrit rien, ni commande partielle,
 * ni panier à moitié converti, ni preuve orpheline.</p>
 *
 * <p><b>Stock</b> : revérifié ligne à ligne au moment de convertir, car deux membres
 * ont pu paniériser la même pièce, aucun n'a réservé (la réservation soft RM-21
 * est une évolution V2). Le stock n'est PAS décrémenté ici : le dictionnaire le
 * décrémente au paiement confirmé. Fenêtre de course résiduelle assumée entre
 * conversion et paiement, à documenter.</p>
 *
 * <p><b>Lignes déplacées, jamais recopiées</b> : la même ligne passe de
 * {@code panier_id} à {@code commande_id}, valeurs figées intactes (RM-30). Le
 * panier-contenant survit et se recharge vide. Attention : ne PAS retirer les
 * lignes de la collection du panier dans cette transaction, car {@code orphanRemoval}
 * les supprimerait physiquement, commande comprise (voir
 * {@code LignePanier#rattacherA}).</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("isAuthenticated()")
public class CommandeService {

    private final CommandeRepository commandes;
    private final PaiementRepository paiements;
    private final PanierRepository paniers;
    private final ConsentementRepository consentements;
    private final GenerateurNumeroCommande numeros;
    private final VersionsDocumentsService versionsDocuments;
    private final IdentiteGarage identite;
    private final Clock horloge;
    private final FuseauGarage fuseau;
    private final VehiculeRepository vehicules;
    private final FenetreExecution fenetres;
    private final RetenueCreneauService retenues;

    public CommandeService(CommandeRepository commandes,
                           PaiementRepository paiements,
                           PanierRepository paniers,
                           ConsentementRepository consentements,
                           GenerateurNumeroCommande numeros,
                           VersionsDocumentsService versionsDocuments,
                           IdentiteGarage identite,
                           Clock horloge,
                           FuseauGarage fuseau,
                           VehiculeRepository vehicules,
                           FenetreExecution fenetres,
                           RetenueCreneauService retenues) {
        this.retenues = retenues;
        this.fuseau = fuseau;
        this.vehicules = vehicules;
        this.fenetres = fenetres;
        this.commandes = commandes;
        this.paiements = paiements;
        this.paniers = paniers;
        this.consentements = consentements;
        this.numeros = numeros;
        this.versionsDocuments = versionsDocuments;
        this.identite = identite;
        this.horloge = horloge;
    }

    /**
     * Commande que le membre vient de conclure et qui attend son paiement, conclue depuis
     * moins de deux minutes. Sert au second envoi d'un double clic sur « Commander » : le
     * panier est déjà vide, et ce second envoi doit mener au paiement de la commande que le
     * premier a créée, sans en créer une autre. Au-delà de deux minutes, un panier vide
     * signifie autre chose, et le membre le lit sur son panier.
     */
    public Optional<UUID> commandeToutJusteConclue(String email) {
        Instant depuis = horloge.instant().minus(Duration.ofMinutes(2));
        return commandes.historiqueDuMembre(email).stream()
                .filter(c -> c.getStatut() == StatutCommande.EN_ATTENTE_PAIEMENT)
                .filter(c -> !c.getDateCommande().isBefore(depuis))
                .max(Comparator.comparing(Commande::getDateCommande))
                .map(Commande::getReference);
    }

    /**
     * Convertit le panier du membre en commande EN_ATTENTE_PAIEMENT (RM-19).
     *
     * @param cgvAcceptees état REEL de la case côté serveur : un POST forgé sans
     *                     le paramètre est refusé ici, pas par le navigateur
     * @param adresseIp    IP de la requête pour la preuve d'acceptation. Peut être
     *                     nulle, ne transite ni par les URL ni par les journaux
     */
    @Transactional
    public ConfirmationCommandeVue passerCommande(String email, boolean cgvAcceptees,
                                                  boolean renonciationVi53,
                                                  String adresseIp) {
        return passerCommande(email, cgvAcceptees, renonciationVi53, adresseIp, Map.of());
    }

    /**
     * Même conversion, avec le créneau choisi au récapitulatif pour chaque véhicule (V89_7).
     * Un véhicule sans créneau prend sa date après le paiement, comme avant : c'est le chemin
     * du membre sans script, qui ne voit pas les heures se charger.
     *
     * @param creneauxChoisis début choisi par véhicule, par référence du véhicule
     * @throws CreneauChoisiRefuseException créneau hors de la fenêtre que la case VI.53 fixe,
     *                                      ou plus libre
     */
    @Transactional
    public ConfirmationCommandeVue passerCommande(String email, boolean cgvAcceptees,
                                                  boolean renonciationVi53,
                                                  String adresseIp, Map<UUID, Instant> creneauxChoisis) {
        if (!cgvAcceptees) {
            throw new CgvNonAccepteesException();
        }
        // Verrou d'abord, lecture ensuite : un second envoi simultané attend celui-ci, puis lit
        // le panier qu'il a vidé et suit le chemin du double clic.
        paniers.verrouillerDuMembre(email);
        Panier panier = paniers.findByMembreEmail(email)
                .orElseThrow(PanierVideException::new);
        if (panier.estVide()) {
            throw new PanierVideException();
        }
        // La facture émise au paiement imprime le nom et l'adresse du client (AR n°1,
        // art. 5) : sans adresse complète, aucune commande.
        if (!panier.getMembre().adressePostaleComplete()) {
            throw new AdresseIncompleteException();
        }
        List<LignePanier> lignes = panier.getLignes();
        for (LignePanier ligne : lignes) {
            // Contrainte F13 prolongée à la conversion : on ne commande pas un article
            // retiré de la vente depuis son ajout. Vrai des deux natures.
            if (ligne.estService()) {
                // Une prestation n'a pas de stock : c'est du temps d'atelier, pas un
                // article dénombrable. Seule son activité se revérifie.
                if (!ligne.getPrestation().isActif()) {
                    throw new PrestationInactiveException(ligne.getLibelleFige());
                }
                continue;
            }
            Piece piece = ligne.getPiece();
            if (!piece.isActif()) {
                throw new PieceInactiveException(ligne.getLibelleFige());
            }
            if (ligne.getQuantite() > piece.getQuantiteStock()) {
                throw new StockInsuffisantException(ligne.getLibelleFige(),
                        ligne.getQuantite(), piece.getQuantiteStock());
            }
        }
        // Prix et taux revérifiés au catalogue : le membre ne paie que le prix que le
        // récapitulatif lui a montré. Un changement depuis le ramène au récapitulatif.
        if (lignes.stream().anyMatch(LignePanier::ecarteDuCatalogue)) {
            throw new PrixModifieException();
        }
        // Chaque prestation vise un véhicule encore au parc du membre (V84) : la fenêtre
        // d'exécution et le rendez-vous se décident véhicule par véhicule.
        Map<Long, Vehicule> parc = vehicules.findByMembre(email).stream()
                .collect(Collectors.toMap(Vehicule::getId, Function.identity()));
        panier.prestationsSansVehicule(parc.keySet()).stream().findFirst().ifPresent(ligne -> {
            throw new VehiculeAChoisirException(ligne.libelleAffiche(
                    LanguesSupportees.plusProche(LocaleContextHolder.getLocale())));
        });

        // Montants figés (RM-30) : sommés ligne à ligne des valeurs figées du panier,
        // TVA = TVAC - HTVA par construction, et le CHECK ck_commande_coherence passera.
        // VI.53 (F12) : la renonciation n'a de sens que pour un panier de services.
        // Sur un panier de pièces, une case cochée par un client bricolant le
        // formulaire est IGNORÉE : validation serveur, jamais confiance au client.
        boolean panierDeServices = panier.estPanierDeServices();
        boolean renonciationRetenue = panierDeServices && renonciationVi53;
        Map<Long, Instant> creneaux = Map.of();
        Map<Long, Integer> durees = dureesParVehicule(panier);
        if (panierDeServices) {
            exigerUnCreneauParVehicule(panier, renonciationRetenue, parc);
        }
        // Avant la vérification des créneaux choisis : la commande précédente du client libère
        // les siens, qu'il peut rechoisir.
        annulerLaCommandeEnAttente(email);
        if (panierDeServices) {
            if (!creneauxChoisis.isEmpty()) {
                // Verrou de l'agenda avant de retenir.
                retenues.preparerPour();
            }
            creneaux = creneauxGardes(panier, renonciationRetenue, parc, creneauxChoisis);
        }

        Commande commande = commandes.saveAndFlush(new Commande(
                numeros.prochain(), panier.getMembre(),
                panier.totalHtva(), panier.totalTva(), panier.totalTvac(),
                horloge.instant(), renonciationRetenue,
                // La langue des documents se décide ici, une fois : la facture et l'avoir
                // la reprendront, et les lignes s'y figent à l'instant suivant.
                identite.langueDuDocument(panier.getMembre().getLangue())));
        // Plaque et châssis de chaque véhicule désigné, figés sur sa ligne : la facture émise
        // au paiement les imprime, et le parc peut changer ensuite (V89_1).
        commande.reprendreLignes(lignes, parc.values().stream().collect(Collectors.toMap(
                Vehicule::getId, v -> new VehiculeDesigne(v.getPlaque(), v.getNumeroChassis()))), creneaux);

        // Chaque créneau choisi est retenu dès maintenant, tant que la commande attend son
        // paiement (V993, RM-21). Tout ou rien : un créneau qu'un autre client vient de prendre
        // annule la commande entière, retenues des autres véhicules comprises, et le client en
        // choisit un autre.
        for (Map.Entry<Long, Instant> choisi : creneaux.entrySet()) {
            if (retenues.retenir(commande.getId(), choisi.getKey(), panier.getMembre().getId(), choisi.getValue(),
                    durees.get(choisi.getKey())).isEmpty()) {
                throw new CreneauChoisiRefuseException(parc.get(choisi.getKey()).designation(), null);
            }
        }

        // Preuve contractuelle F24, dans la MÊME transaction : un rollback de la
        // conversion emporte la preuve, jamais de consentement orphelin.
        // La version vient de version_document (F24) et non plus d'une constante : elle
        // désigne une ligne dont le texte est archivé, donc une preuve qui dit QUOI a
        // été accepté et pas seulement QUE quelque chose l'a été. La version écrite est
        // celle en vigueur à la validation. Elle peut différer de celle affichée au
        // récapitulatif si une version est publiée entre les deux. Parade non réalisée :
        // transmettre la version affichée et refuser l'envoi si elle n'est plus en vigueur.
        consentements.save(Consentement.acceptation(panier.getMembre(),
                TypeDocumentConsentement.CGV,
                versionsDocuments.versionCourante(TypeDocumentVersionne.CGV),
                adresseIp, horloge.instant()).pourLaCommande(commande.getId()));

        // Preuve VI.53 (F12), écrite UNIQUEMENT si la question a été posée, donc si
        // le panier contient des services. Le refus s'enregistre autant que l'accord :
        // sans ligne, l'absence serait ambiguë entre « a refusé » et « jamais
        // interrogé », exactement le raisonnement tenu pour les cookies en V29.
        //
        // Même transaction que la commande et que l'état : jamais d'état sans preuve,
        // jamais de preuve sans état. On DECIDE sur commande.renonciation_vi53, on
        // PROUVE par cette ligne.
        if (panierDeServices) {
            consentements.save(Consentement.decision(panier.getMembre(),
                    TypeDocumentConsentement.RENONCIATION_RETRACTATION,
                    versionsDocuments.versionCourante(TypeDocumentVersionne.RENONCIATION_RETRACTATION),
                    renonciationRetenue, adresseIp, horloge.instant()).pourLaCommande(commande.getId()));
        }

        return ConfirmationCommandeVue.de(commande, SituationPaiement.A_PAYER,
                lignes.stream().anyMatch(ligne -> !ligne.estService()));
    }

    /**
     * Créneaux choisis au récapitulatif, contrôlés au moment de la commande : dans la fenêtre
     * que fixe la case VI.53 telle qu'elle est envoyée, et encore proposés, donc libres. Le
     * contrôle reprend la règle du récapitulatif, qui n'en propose pas d'autres : un créneau
     * refusé ici a été pris entre l'affichage et l'envoi, ou la case a été décochée après le
     * choix. Rien n'est retenu : le rendez-vous se crée au paiement.
     */
    private Map<Long, Instant> creneauxGardes(Panier panier, boolean renonciation, Map<Long, Vehicule> parc,
                                              Map<UUID, Instant> choisis) {
        if (choisis.isEmpty()) {
            return Map.of();
        }
        FenetreExecution.Fenetre fenetre = fenetres.siConclueAujourdhui(renonciation);
        Map<Long, Integer> durees = dureesParVehicule(panier);
        Map<Long, Instant> gardes = new LinkedHashMap<>();
        durees.forEach((vehicule, duree) -> {
            Vehicule v = parc.get(vehicule);
            Instant debut = choisis.get(v.getReference());
            if (debut == null) {
                return;
            }
            if (!fenetres.dansLaFenetre(fenetre, debut)) {
                throw new CreneauChoisiRefuseException(v.designation(), fenetre.aPartirDu());
            }
            if (!fenetres.creneauLibre(fenetre, debut, duree)) {
                throw new CreneauChoisiRefuseException(v.designation(), null);
            }
            gardes.put(vehicule, debut);
        });
        return gardes;
    }

    /** Durée des prestations par véhicule désigné. Une prestation sans véhicule n'y figure pas encore. */
    private static Map<Long, Integer> dureesParVehicule(Panier panier) {
        return panier.getLignes().stream()
                .filter(l -> l.estService() && l.getVehiculeId() != null)
                .collect(Collectors.groupingBy(LignePanier::getVehiculeId, LinkedHashMap::new,
                        Collectors.summingInt(l -> l.getPrestation().getDureeMinutes() * l.getQuantite())));
    }

    /** Ligne dont le prix a changé au catalogue, pour le récapitulatif. Montants TVAC, déjà formatés. */
    public record PrixRevuVue(String libelle, String ancien, String nouveau) {
    }

    /**
     * Les lignes du panier reprennent le prix et le taux actuels du catalogue, à l'affichage du
     * récapitulatif. Rend celles dont le prix taxe comprise a changé, que le récapitulatif dit
     * au membre avant qu'il ne valide.
     */
    @Transactional
    public List<PrixRevuVue> reprendreLesPrixDuPanier(String email) {
        Panier panier = paniers.findByMembreEmail(email).orElse(null);
        if (panier == null) {
            return List.of();
        }
        Locale ecran = LanguesSupportees.plusProche(LocaleContextHolder.getLocale());
        return panier.reprendreLesPrixDuCatalogue().stream()
                .filter(revu -> revu.ancienTvac().compareTo(revu.nouveauTvac()) != 0)
                .map(revu -> new PrixRevuVue(revu.ligne().libelleAffiche(ecran),
                        FormatageRdv.eurosEcran(revu.ancienTvac()), FormatageRdv.eurosEcran(revu.nouveauTvac())))
                .toList();
    }

    /**
     * Une seule commande attend son paiement par client : la précédente est annulée dans la
     * transaction qui crée la nouvelle, et ses créneaux retenus libérés (REMPLACEE).
     * {@link UneCommandeEnAttente} a relu ses tentatives chez le prestataire avant cette
     * transaction. Une tentative partie chez le prestataire et encore ouverte ici, née depuis
     * cette lecture, la protège : la nouvelle commande est refusée, un paiement commencé n'est
     * jamais coupé.
     */
    private void annulerLaCommandeEnAttente(String email) {
        Instant maintenant = horloge.instant();
        for (Commande lue : commandes.historiqueDuMembre(email)) {
            if (lue.getStatut() != StatutCommande.EN_ATTENTE_PAIEMENT) {
                continue;
            }
            Commande ancienne = commandes.verrouillerParId(lue.getId()).orElse(null);
            if (ancienne == null || ancienne.getStatut() != StatutCommande.EN_ATTENTE_PAIEMENT) {
                continue;
            }
            List<Paiement> ouvertes = paiements.findByCommandeAndStatutIn(ancienne,
                    EnumSet.of(StatutPaiement.INITIE, StatutPaiement.EN_COURS));
            if (ouvertes.stream().anyMatch(paiement -> paiement.getReferenceMollie() != null
                    && !paiement.getReferenceMollie().isBlank())) {
                throw new CommandeEnAttenteException(ancienne.getNumero(), ancienne.getReference(), false);
            }
            ouvertes.forEach(paiement -> paiement.expirer(maintenant));
            ancienne.annuler(MotifAnnulationCommande.ANNULATION_MEMBRE, maintenant);
            commandes.saveAndFlush(ancienne);
            retenues.libererALAnnulation(ancienne.getId(), RetenueCreneau.MotifLiberation.REMPLACEE);
        }
    }

    /** Véhicule des prestations du panier, pour le choix de leur créneau au récapitulatif. */
    public record VehiculeARendezVous(UUID reference, String designation) {
    }

    /** Véhicules des prestations du panier du membre, dans l'ordre des lignes. */
    @Transactional(readOnly = true)
    public List<VehiculeARendezVous> vehiculesARendezVous(String email) {
        Panier panier = paniers.findByMembreEmail(email).orElse(null);
        if (panier == null || !panier.estPanierDeServices()) {
            return List.of();
        }
        Map<Long, Vehicule> parc = vehicules.findByMembre(email).stream()
                .collect(Collectors.toMap(Vehicule::getId, Function.identity()));
        return dureesParVehicule(panier).keySet().stream()
                .map(parc::get)
                .filter(Objects::nonNull)
                .map(v -> new VehiculeARendezVous(v.getReference(), v.designation()))
                .toList();
    }

    /**
     * Jours proposés au récapitulatif pour les prestations d'un véhicule du panier, dans la
     * fenêtre que fixe la case VI.53 : ceux qui ont au moins une heure libre.
     */
    @Transactional(readOnly = true)
    public List<LocalDate> joursAuRecapitulatif(String email, UUID vehicule, boolean renonciationVi53) {
        Panier panier = paniers.findByMembreEmail(email).orElse(null);
        if (panier == null || !panier.estPanierDeServices() || vehicule == null) {
            return List.of();
        }
        Long id = vehicules.findByMembre(email).stream()
                .filter(v -> v.getReference().equals(vehicule))
                .map(Vehicule::getId).findFirst().orElse(null);
        Integer duree = dureesParVehicule(panier).get(id);
        if (duree == null) {
            return List.of();
        }
        return fenetres.joursReservables(fenetres.siConclueAujourdhui(renonciationVi53), duree,
                panier.getMembre().getId());
    }

    /**
     * Premier jour proposé au récapitulatif, tous véhicules du panier confondus : le même
     * calcul que la liste des jours, pour que la phrase qui l'annonce ne nomme pas un jour
     * fermé, férié ou complet. Le lendemain du délai de rétractation, écarté, tombait un
     * dimanche. Vide quand aucun véhicule n'a de jour proposé.
     */
    @Transactional(readOnly = true)
    public Optional<LocalDate> premierJourAuRecapitulatif(String email, boolean renonciationVi53) {
        return vehiculesARendezVous(email).stream()
                .flatMap(v -> joursAuRecapitulatif(email, v.reference(), renonciationVi53).stream())
                .min(Comparator.naturalOrder());
    }

    /**
     * Heures proposées au récapitulatif pour les prestations d'un véhicule du panier, un jour
     * donné, dans la fenêtre que fixe la case VI.53. Rien pour un véhicule hors du panier.
     */
    @Transactional(readOnly = true)
    public List<CreneauVue> creneauxAuRecapitulatif(
            String email, UUID vehicule, LocalDate jour, boolean renonciationVi53) {
        Panier panier = paniers.findByMembreEmail(email).orElse(null);
        if (panier == null || !panier.estPanierDeServices() || vehicule == null) {
            return List.of();
        }
        Long id = vehicules.findByMembre(email).stream()
                .filter(v -> v.getReference().equals(vehicule))
                .map(Vehicule::getId).findFirst().orElse(null);
        Integer duree = dureesParVehicule(panier).get(id);
        if (duree == null) {
            return List.of();
        }
        // Le créneau que le client retient pour une commande précédente, non payée, lui reste
        // proposé : la nouvelle commande remplacera cette retenue (V993).
        return fenetres.creneauxDuJour(fenetres.siConclueAujourdhui(renonciationVi53), jour, duree,
                panier.getMembre().getId());
    }

    /**
     * Avant de prendre le paiement, un créneau assez long pour les prestations de chaque
     * véhicule doit exister dans la fenêtre que le récapitulatif annonce (F14, CDE, art.
     * VI.45, § 1er, 7°). Sans lui, le garage s'engagerait sur une date qu'il ne peut pas
     * tenir. Le contrôle porte sur les créneaux libres maintenant : un rendez-vous pris
     * entre la commande et la planification peut encore occuper le dernier, ce que le
     * garage règle en planifiant lui-même au back-office.
     */
    private void exigerUnCreneauParVehicule(Panier panier, boolean renonciation, Map<Long, Vehicule> parc) {
        FenetreExecution.Fenetre fenetre = fenetres.siConclueAujourdhui(renonciation);
        Map<Long, Integer> dureeParVehicule = panier.getLignes().stream()
                .filter(LignePanier::estService)
                .collect(Collectors.groupingBy(LignePanier::getVehiculeId, LinkedHashMap::new,
                        Collectors.summingInt(l -> l.getPrestation().getDureeMinutes() * l.getQuantite())));
        dureeParVehicule.forEach((vehicule, duree) -> {
            if (!fenetres.creneauExiste(fenetre, duree)) {
                throw new AucunCreneauDansLaFenetreException(parc.get(vehicule).designation(),
                        fenetre.auPlusTard());
            }
        });
    }

    /**
     * Page de confirmation. Une commande d'autrui remonte comme introuvable (404,
     * même code qu'une référence inconnue) : même mécanisme que le reste.
     */
    public ConfirmationCommandeVue confirmation(UUID reference, String email) {
        Commande commande = commandeDuMembre(reference, email);
        return ConfirmationCommandeVue.de(commande, situation(commande),
                !commandes.lignesDe(commande).isEmpty(), recuApresAnnulation(commande),
                fuseau.zone());
    }

    /**
     * Paiement arrivé après l'annulation de la commande, ou {@code null}. Seule une
     * commande annulée peut en porter un : les autres ne coûtent aucune lecture.
     */
    /**
     * Le paiement dont la liste dit le remboursement : reçu après l'annulation de la commande, ou
     * remboursé par le prestataire puis non abouti (V1003). Nul pour toute autre commande.
     */
    private Paiement paiementARendre(Commande commande) {
        if (commande.getStatut() == StatutCommande.REMBOURSEE) {
            return paiements.findFirstByCommandeAndStatut(commande, StatutPaiement.REMBOURSEMENT_ECHOUE)
                    .or(() -> paiements.findFirstByCommandeAndStatut(commande, StatutPaiement.REMBOURSE)
                            .filter(paiement -> paiement.getEchecRemboursementLe() != null
                                    && paiement.getReferenceRemboursement() != null))
                    .orElse(null);
        }
        return recuApresAnnulation(commande);
    }

    private Paiement recuApresAnnulation(Commande commande) {
        if (commande.getStatut() != StatutCommande.ANNULEE) {
            return null;
        }
        return paiements.findFirstByCommandeAndRecuApresAnnulationLeIsNotNull(commande).orElse(null);
    }

    /**
     * Situation du paiement telle que les écrans la disent : la commande, et pour une
     * commande en attente sa dernière tentative. La tentative n'est lue que pour une
     * commande qui attend encore son paiement, seule à en dépendre.
     */
    public SituationPaiement situation(Commande commande) {
        StatutPaiement derniere = commande.getStatut() == StatutCommande.EN_ATTENTE_PAIEMENT
                ? paiements.findFirstByCommandeOrderByDateInitiationDescIdDesc(commande)
                        .map(Paiement::getStatut).orElse(null)
                : null;
        return SituationPaiement.de(commande.getStatut(), derniere,
                commande.delaiDePaiementDepasse(horloge.instant(),
                        ExpirationCommandesJob.DELAI_PAIEMENT));
    }

    /**
     * Détail d'une commande passée (F32) : ses lignes aux prix figés, ses totaux et
     * son paiement.
     *
     * <p>Les liens vers la facture et vers la rétractation ne sont pas résolus ici :
     * la vente ignore ces deux modules, c'est le contrôleur qui assemble, même
     * partage que pour la liste.</p>
     */
    public CommandeDetailVue detail(UUID reference, String email) {
        Commande commande = commandeDuMembre(reference, email);
        return CommandeDetailVue.de(commande, commandes.toutesLesLignesDe(commande),
                paiementAbouti(commande), situation(commande), fuseau.zone());
    }

    /**
     * Le paiement qui a effectivement abouti, ou {@code null}. REMBOURSE compte au
     * même titre que REUSSI : l'encaissement a bien eu lieu, et c'est un second
     * mouvement qui le contre-passe, masquer le moyen de paiement d'une commande
     * remboursée reviendrait à nier qu'elle a été payée.
     *
     * <p>Les tentatives échouées ou expirées sont écartées : une commande peut en
     * compter plusieurs, elles ne disent rien de la manière dont elle a été réglée.</p>
     */
    private Paiement paiementAbouti(Commande commande) {
        return paiements.findByCommandeAndStatutIn(commande,
                        List.of(StatutPaiement.REUSSI, StatutPaiement.REMBOURSE,
                                StatutPaiement.REMBOURSEMENT_ECHOUE))
                .stream()
                .findFirst()
                .orElse(null);
    }

    /**
     * Charge une commande en vérifiant qu'elle appartient au membre. La commande
     * d'autrui remonte comme introuvable, 404, le même code qu'une référence
     * inconnue : un 403 confirmerait à un tiers que cette commande existe.
     */
    private Commande commandeDuMembre(UUID reference, String email) {
        Commande commande = commandes.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", reference));
        if (!commande.getMembre().getEmail().equals(email)) {
            throw new RessourceIntrouvableException("Commande", reference);
        }
        return commande;
    }

    /**
     * Historique des commandes du membre connecté (F32), de la plus récente à la
     * plus ancienne. Les champs de facture des vues restent nuls : le module vente
     * ignore la facturation, c'est le contrôleur qui les complète.
     */
    /** L'adresse que la facture imprimera est-elle complète ? Le récapitulatif prévient. */
    public boolean adresseComplete(String email) {
        return paniers.findByMembreEmail(email)
                .map(panier -> panier.getMembre().adressePostaleComplete())
                .orElse(true);
    }

    public List<CommandeHistoriqueVue> historiqueDuMembre(String email) {
        ZoneId zone = fuseau.zone();
        return commandes.historiqueDuMembre(email).stream()
                .map(commande -> CommandeHistoriqueVue.de(commande, situation(commande),
                        paiementARendre(commande), zone))
                .toList();
    }
}
