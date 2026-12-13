package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.i18n.LanguesSupportees;
import be.autoservplus.reservation.service.RetenueCreneauService;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.CreneauIndisponibleException;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.reservation.service.ReglesDeCreneau;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.DelaiRetractation;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.repository.CommandeRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rendez-vous des prestations payées en ligne : le membre paie, puis choisit lui-même sa
 * date (F14, F16). Le rendez-vous reprend les lignes de la commande au prix payé, et la
 * facture d'atelier ne les reprend pas.
 *
 * <p>Ce qui reste à planifier se déduit : une ligne de service d'une commande payée
 * qu'aucun rendez-vous en cours ni aucun dossier d'atelier n'exécute
 * ({@code CommandeRepository.lignesAPlanifier}). Un rendez-vous annulé rend donc ses
 * lignes de nouveau à planifier sans rien écrire sur la commande.</p>
 *
 * <p>Un rendez-vous porte sur un véhicule : il reprend les lignes désignées pour ce véhicule
 * au panier (V84), et les lignes sans véhicule encore au parc du membre, celles des commandes
 * d'avant V84 ou d'un véhicule retiré depuis. Les lignes d'un autre véhicule attendent leur
 * propre rendez-vous.</p>
 *
 * <p>Sans demande expresse d'exécution pendant le délai de rétractation (CDE, art. VI.46,
 * § 8), le premier jour proposé suit la fin de ce délai : avant, le consommateur qui se
 * rétracte ne devrait rien pour le service presté (art. VI.51, § 4, 1°, b).</p>
 */
@Service
public class RendezVousCommandeService {

    private final CommandeRepository commandes;
    private final VehiculeRepository vehicules;
    private final RdvService rdvs;
    private final RdvRepository rendezVous;
    private final FuseauGarage fuseau;
    private final MessageSource messages;
    private final ApplicationEventPublisher evenements;
    private final FenetreExecution fenetres;
    private final RetenueCreneauService retenues;
    private final Clock horloge;

    public RendezVousCommandeService(CommandeRepository commandes, VehiculeRepository vehicules,
                                     RdvService rdvs, RdvRepository rendezVous, FuseauGarage fuseau,
                                     MessageSource messages, ApplicationEventPublisher evenements,
                                     FenetreExecution fenetres, RetenueCreneauService retenues, Clock horloge) {
        this.fenetres = fenetres;
        this.retenues = retenues;
        this.horloge = horloge;
        this.commandes = commandes;
        this.vehicules = vehicules;
        this.rdvs = rdvs;
        this.rendezVous = rendezVous;
        this.fuseau = fuseau;
        this.messages = messages;
        this.evenements = evenements;
    }

    /**
     * Nombre de rendez-vous manqués sur un véhicule de la commande à partir duquel le membre
     * ne choisit plus sa date en ligne. Le garage, lui, fixe encore le rendez-vous, ou annule
     * la commande et la rembourse. Compté par véhicule et non par commande : une commande de
     * deux véhicules fait deux rendez-vous, et une absence sur chacun n'est pas une récidive.
     */
    public static final int ABSENCES_AVANT_FIN_DU_CHOIX_EN_LIGNE = 2;

    /** Véhicule du membre, proposé au choix. */
    public record VehiculeChoisissable(UUID reference, String libelle) {
    }

    /**
     * Prestations à planifier d'un même véhicule. Véhicule nul : lignes sans véhicule au parc,
     * qui suivent celui choisi au rendez-vous.
     */
    public record GroupeAPlanifier(UUID vehicule, String vehiculeLibelle, List<String> prestations,
                                   /** Rendez-vous manqués sur ce véhicule pour cette commande. */
                                   int absences) {

        /** Faux à partir de la deuxième absence : le membre ne choisit plus la date lui-même. */
        public boolean choixEnLigne() {
            return absences < ABSENCES_AVANT_FIN_DU_CHOIX_EN_LIGNE;
        }
    }

    /**
     * Ce que l'écran de planification montre.
     *
     * @param premierJour premier jour proposé, après le délai de rétractation sans demande expresse
     * @param vehicules   véhicules qu'un rendez-vous peut viser : ceux des groupes, et tout le parc
     *                    quand une ligne n'a pas de véhicule
     */
    public record APlanifier(UUID reference, String numero, List<GroupeAPlanifier> groupes,
                             String langueContrat, boolean renonciationVi53, LocalDate premierJour,
                             LocalDate dernierJour, List<VehiculeChoisissable> vehicules,
                             /** Jour où le garage s'engage à avoir exécuté, annoncé à la commande. */
                             LocalDate auPlusTard) {
    }

    /** Rendez-vous qui exécute des prestations de la commande, pour le détail de la commande. */
    public record RendezVousLie(UUID reference, String numero, LocalDateTime debut, String statut) {
    }

    /** Véhicule de la commande qui compte au moins un rendez-vous manqué et reste à planifier. */
    public record AbsencesDuVehicule(String vehicule, int absences) {

        public boolean choixEnLigne() {
            return absences < ABSENCES_AVANT_FIN_DU_CHOIX_EN_LIGNE;
        }
    }

    /**
     * Ce que le détail de la commande dit de la planification.
     *
     * @param absences              véhicules à planifier après un rendez-vous manqué
     * @param choixEnLigne          faux quand plus aucun véhicule à planifier ne laisse le membre
     *                              choisir sa date
     * @param remboursementPossible la commande peut encore être annulée en entier par le garage
     * @param retractationJusquAu   dernier jour du délai de rétractation, ou {@code null} hors
     *                              délai ou pour une commande entamée
     */
    public record EtatPlanification(boolean aPlanifier, List<RendezVousLie> rendezVous,
                                    List<AbsencesDuVehicule> absences, boolean choixEnLigne,
                                    boolean remboursementPossible, LocalDate retractationJusquAu) {
    }

    /**
     * Situation d'un rendez-vous manqué qui exécutait une prestation payée en ligne : ce que la
     * notification et le courriel doivent dire au membre.
     *
     * @param absences rendez-vous manqués sur ce véhicule pour cette commande, celui-ci compris
     */
    public record AbsencePayee(Utilisateur membre, UUID commande, String numeroCommande, String numeroRdv,
                               Instant debut, String vehicule, int absences, boolean remboursementPossible,
                               LocalDate retractationJusquAu) {

        public boolean choixEnLigne() {
            return absences < ABSENCES_AVANT_FIN_DU_CHOIX_EN_LIGNE;
        }
    }

    /**
     * Commande payée dont une prestation attend encore son rendez-vous.
     *
     * @param choixEnLigne le membre peut choisir lui-même le créneau, faute de quoi le garage
     *                     le fixe avec lui (deux absences sur un véhicule)
     */
    public record CommandeAPlanifier(UUID reference, String numero, boolean choixEnLigne) {
    }

    /**
     * Commandes payées du membre dont une prestation attend son rendez-vous, de la plus
     * récente à la plus ancienne. « Mes rendez-vous » les montre avant les rendez-vous pris :
     * c'est là que le membre cherche ce qu'il lui reste à planifier.
     */
    @Transactional(readOnly = true)
    public List<CommandeAPlanifier> commandesAPlanifier(String email) {
        return commandes.historiqueDuMembre(email).stream()
                .filter(c -> c.getStatut() == StatutCommande.PAYEE)
                .filter(c -> !commandes.lignesAPlanifier(c.getId()).isEmpty())
                .sorted(Comparator.comparing(Commande::getDateCommande).reversed())
                .map(c -> new CommandeAPlanifier(c.getReference(), c.getNumero(),
                        aPlanifier(c).groupes().stream().anyMatch(GroupeAPlanifier::choixEnLigne)))
                .toList();
    }

    /**
     * Le membre peut-il choisir maintenant le créneau d'une prestation de cette commande ?
     * Au retour d'un paiement réussi, il est mené directement à ce choix.
     */
    @Transactional(readOnly = true)
    public boolean creneauAChoisir(UUID reference, String email) {
        EtatPlanification etat = etat(reference, email);
        return etat.aPlanifier() && etat.choixEnLigne();
    }

    @Transactional(readOnly = true)
    public EtatPlanification etat(UUID reference, String email) {
        Commande commande = commandeDuMembre(reference, email);
        boolean aPlanifier = commande.getStatut() == StatutCommande.PAYEE
                && !commandes.lignesAPlanifier(commande.getId()).isEmpty();
        // Les absences se lisent avant les rendez-vous : voir CommandeRepository.absencesParVehicule.
        List<AbsencesDuVehicule> absences = !aPlanifier ? List.of() : aPlanifier(commande).groupes().stream()
                .filter(groupe -> groupe.absences() > 0)
                .map(groupe -> new AbsencesDuVehicule(groupe.vehiculeLibelle(), groupe.absences()))
                .toList();
        boolean choixEnLigne = !aPlanifier
                || aPlanifier(commande).groupes().stream().anyMatch(GroupeAPlanifier::choixEnLigne);
        boolean remboursementPossible = remboursementPossible(commande);
        LocalDate retractation = absences.isEmpty() ? null : retractationJusquAu(commande);
        List<RendezVousLie> lies = commandes.rendezVousQuiExecutent(commande).stream()
                .map(rdv -> new RendezVousLie(rdv.getReference(), rdv.getNumero(),
                        LocalDateTime.ofInstant(rdv.getDebut(), fuseau.zone()), rdv.getStatut().name()))
                .toList();
        return new EtatPlanification(aPlanifier, lies, absences, choixEnLigne, remboursementPossible, retractation);
    }

    /**
     * Le rendez-vous manqué exécutait-il une prestation payée en ligne ? Si oui, ce qu'il faut
     * en dire au membre : son véhicule, le rang de l'absence, si un remboursement entier reste
     * possible et si le délai de rétractation court encore.
     */
    @Transactional(readOnly = true)
    public Optional<AbsencePayee> absencePayee(UUID referenceRdv) {
        List<Long> liee = commandes.commandeDuRendezVousManque(referenceRdv);
        if (liee.isEmpty()) {
            return Optional.empty();
        }
        Commande commande = commandes.findById(liee.get(0)).orElseThrow();
        Map<Long, Integer> absences = absencesParVehicule(commande);
        Rdv rdv = rendezVous.findByReference(referenceRdv).orElseThrow();
        return Optional.of(new AbsencePayee(commande.getMembre(), commande.getReference(), commande.getNumero(),
                rdv.getNumero(), rdv.getDebut(), rdv.getVehicule().designation(),
                absences.getOrDefault(rdv.getVehicule().getId(), 1), remboursementPossible(commande),
                retractationJusquAu(commande)));
    }

    /** Le garage peut-il encore annuler la commande en entier et la rembourser ? */
    private boolean remboursementPossible(Commande commande) {
        return commande.getStatut() == StatutCommande.PAYEE && !commandes.enPartieExecuteeOuRemise(commande.getId());
    }

    /**
     * Dernier jour où le membre peut encore se rétracter de toute la commande, ou {@code null}.
     * Rien n'est rappelé pour une commande entamée : la rétractation d'une prestation exécutée
     * ou d'une pièce remise suit d'autres règles, qu'une phrase ne résume pas.
     */
    private LocalDate retractationJusquAu(Commande commande) {
        if (!remboursementPossible(commande)) {
            return null;
        }
        LocalDate dernierJour = DelaiRetractation.dernierJour(fuseau.jour(commande.getDateCommande()));
        return fuseau.jour(horloge.instant()).isAfter(dernierJour) ? null : dernierJour;
    }

    @Transactional(readOnly = true)
    public APlanifier aPlanifier(UUID reference, String email) {
        return aPlanifier(commandeDuMembre(reference, email));
    }

    /** Même écran, pour le garage qui fixe lui-même le rendez-vous au back-office. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMINISTRATEUR')")
    public APlanifier aPlanifierParLeGarage(UUID reference) {
        return aPlanifier(commande(reference));
    }

    private APlanifier aPlanifier(Commande commande) {
        Map<Long, Vehicule> parc = parcDe(commande);
        List<LignePanier> lignes = lignesAPlanifier(commande);
        Map<Long, List<LignePanier>> parVehicule = lignes.stream()
                .filter(l -> parc.containsKey(l.getVehiculeId()))
                .collect(Collectors.groupingBy(LignePanier::getVehiculeId, LinkedHashMap::new,
                        Collectors.toList()));
        List<LignePanier> sansVehicule = lignes.stream()
                .filter(l -> !parc.containsKey(l.getVehiculeId())).toList();
        Map<Long, Integer> absences = absencesParVehicule(commande);
        List<GroupeAPlanifier> groupes = new ArrayList<>();
        parVehicule.forEach((id, duVehicule) -> groupes.add(new GroupeAPlanifier(
                parc.get(id).getReference(), parc.get(id).designation(), libelles(duVehicule),
                absences.getOrDefault(id, 0))));
        if (!sansVehicule.isEmpty()) {
            // Sans véhicule au parc, la ligne suit celui du rendez-vous : ses absences se
            // comptent sur le véhicule choisi, au moment de planifier.
            groupes.add(new GroupeAPlanifier(null, null, libelles(sansVehicule), 0));
        }
        List<Vehicule> choisissables = sansVehicule.isEmpty()
                ? parVehicule.keySet().stream().map(parc::get).toList()
                : List.copyOf(parc.values());
        return new APlanifier(commande.getReference(), commande.getNumero(), groupes,
                commande.getLangueDocument().name(), commande.isRenonciationVi53(),
                premierJour(commande), rdvs.dernierJourReservable(),
                choisissables.stream()
                        .map(v -> new VehiculeChoisissable(v.getReference(), v.designation()))
                        .toList(),
                fenetre(commande).auPlusTard());
    }

    /**
     * Heures de départ un jour donné pour les prestations du véhicule, aucune avant le premier
     * jour. Sans véhicule choisi, aucune heure, sauf quand un seul véhicule est possible.
     */
    @Transactional(readOnly = true)
    public List<CreneauVue> creneaux(UUID reference, String email, LocalDate jour, UUID vehicule) {
        Commande commande = commandeDuMembre(reference, email);
        UUID vise = vehiculeOuSeulPossible(commande, vehicule);
        if (vise != null && !choixEnLigne(commande, vise)) {
            return List.of();
        }
        return creneaux(commande, jour, vehicule);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMINISTRATEUR')")
    public List<CreneauVue> creneauxParLeGarage(UUID reference, LocalDate jour, UUID vehicule) {
        return creneaux(commande(reference), jour, vehicule);
    }

    /**
     * Jours où planifier les prestations payées du véhicule, du premier jour proposé au
     * dernier jour de réservation, qui ont au moins une heure libre pour leur durée (K14).
     */
    @Transactional(readOnly = true)
    public List<LocalDate> joursReservables(UUID reference, String email, UUID vehicule) {
        Commande commande = commandeDuMembre(reference, email);
        UUID vise = vehiculeOuSeulPossible(commande, vehicule);
        if (vise == null || !choixEnLigne(commande, vise)) {
            return List.of();
        }
        List<LignePanier> lignes = lignesDuVehicule(commande, vise);
        if (lignes.isEmpty()) {
            return List.of();
        }
        return rdvs.joursReservables(premierJour(commande), rdvs.dernierJourReservable(),
                RdvService.dureeMinutes(payees(lignes)), null, ReglesDeCreneau.PRESTATION_PAYEE);
    }

    private List<CreneauVue> creneaux(Commande commande, LocalDate jour, UUID vehicule) {
        if (jour == null || jour.isBefore(premierJour(commande))) {
            return List.of();
        }
        List<LignePanier> lignes = lignesDuVehicule(commande, vehiculeOuSeulPossible(commande, vehicule));
        if (lignes.isEmpty()) {
            return List.of();
        }
        return rdvs.creneauxPourDuree(jour, RdvService.dureeMinutes(payees(lignes)), null,
                ReglesDeCreneau.PRESTATION_PAYEE);
    }

    /**
     * Crée le rendez-vous des prestations du véhicule encore à planifier. La commande est
     * verrouillée pendant le choix : deux onglets ne planifient pas deux fois la même ligne.
     *
     * @throws CreneauIndisponibleException jour antérieur au premier jour proposé, créneau
     *                                      fermé ou pris
     */
    @Transactional
    public Rdv planifier(UUID reference, String email, UUID vehicule, Instant debut, String commentaire) {
        Commande commande = commandeDuMembre(reference, email);
        List<LignePanier> lignes = lignesAReserver(commande, vehicule, debut);
        if (!choixEnLigne(commande, vehicule)) {
            throw new RefusTraduit("commande.rendez-vous.absences",
                    "Deux rendez-vous ont été manqués pour ce véhicule sur la commande " + commande.getNumero()
                            + " : la date ne se choisit plus en ligne.");
        }
        return dossierOuvert(rdvs.reserverLignesPayees(email, vehicule, payees(lignes), debut, commentaire));
    }

    /** Le rendez-vous fixé a son dossier d'atelier, ouvert dans la même transaction. */
    private Rdv dossierOuvert(Rdv rdv) {
        evenements.publishEvent(new RendezVousPayeFixeEvent(rdv.getReference()));
        return rdv;
    }

    /**
     * Ce que le paiement d'une commande doit réserver : les véhicules dont un créneau a été
     * choisi au récapitulatif et dont les prestations restent à planifier (V89_7). Vide pour
     * une commande non payée ou sans choix.
     */
    public record CreneauxAReserver(Utilisateur membre, String numero, List<VehiculeChoisissable> vehicules) {
    }

    @Transactional(readOnly = true)
    public Optional<CreneauxAReserver> creneauxAReserver(UUID referenceCommande) {
        Commande commande = commande(referenceCommande);
        if (commande.getStatut() != StatutCommande.PAYEE) {
            return Optional.empty();
        }
        Map<Long, Vehicule> parc = parcDe(commande);
        // Lecture directe et non lignesAPlanifier, qui refuse une commande sans prestation : une
        // commande de pièces seules n'a aucun créneau à réserver, ce n'est pas une erreur.
        List<VehiculeChoisissable> vehicules = commandes.lignesAPlanifier(commande.getId()).stream()
                .filter(l -> l.getCreneauChoisi().isPresent() && parc.containsKey(l.getVehiculeId()))
                .map(l -> parc.get(l.getVehiculeId()))
                .distinct()
                .map(v -> new VehiculeChoisissable(v.getReference(), v.designation()))
                .toList();
        return vehicules.isEmpty() ? Optional.empty()
                : Optional.of(new CreneauxAReserver(commande.getMembre(), commande.getNumero(), vehicules));
    }

    /**
     * Crée, au paiement reçu, le rendez-vous des prestations du véhicule sur le créneau choisi
     * au récapitulatif : commande sous verrou, lignes encore à planifier, créneau que le garage
     * n'a ni fermé ni rendu impossible depuis la commande. Le
     * retour du membre et la notification du prestataire passent tous deux à PAYEE, mais
     * l'événement du paiement n'est publié qu'une fois, et une ligne déjà planifiée n'est plus
     * à planifier : jamais deux rendez-vous.
     *
     * @throws CreneauIndisponibleException créneau fermé par le garage, ou sans poste libre, depuis
     *                                      la commande
     */
    @Transactional
    public Optional<Rdv> reserverLeCreneauChoisi(UUID referenceCommande, UUID vehicule) {
        Commande commande = commande(referenceCommande);
        if (commande.getStatut() != StatutCommande.PAYEE) {
            return Optional.empty();
        }
        Instant debut = lignesDuVehicule(commande, vehicule).stream()
                .map(LignePanier::getCreneauChoisi).flatMap(Optional::stream)
                .findFirst().orElse(null);
        if (debut == null) {
            return Optional.empty();
        }
        List<LignePanier> lignes = lignesAReserver(commande, vehicule, debut);
        // Le créneau retenu au clic cède sa place au rendez-vous, dans cette transaction : un
        // refus plus bas la rétablit, et l'écouteur du paiement la rend ensuite (V993).
        lignes.stream().map(LignePanier::getVehiculeId).findFirst()
                .ifPresent(id -> retenues.ceder(commande.getId(), id));
        // Les règles du temps (délai minimal, fenêtre d'exécution) ont été jugées quand le
        // créneau a été retenu, à la commande : seul compte ici ce que le garage a pu fermer
        // depuis. Revérifier le délai minimal faisait perdre un créneau choisi près de sa limite
        // à un client qui payait quelques minutes plus tard.
        return Optional.of(dossierOuvert(rdvs.reserverLignesPayeesAuPaiement(commande.getMembre().getEmail(),
                vehicule, payees(lignes), debut)));
    }

    /**
     * Le rendez-vous du créneau choisi n'a pas pu être créé au paiement : la retenue du
     * véhicule est rendue, pour que le client et les autres retrouvent ce créneau libre.
     */
    @Transactional
    public void rendreLaRetenue(UUID referenceCommande, UUID vehicule) {
        Commande commande = commande(referenceCommande);
        parcDe(commande).values().stream()
                .filter(v -> v.getReference().equals(vehicule))
                .findFirst()
                .ifPresent(v -> retenues.rendreApresEchec(commande.getId(), v.getId()));
    }

    /**
     * Heure annoncée au client pour ses créneaux retenus : l'échéance de la commande (RM-21),
     * le seul délai qu'il lit. La retenue dure au-delà si un paiement commencé est encore en
     * cours chez le prestataire, sans que la page l'annonce.
     */
    @Transactional(readOnly = true)
    public Optional<LocalTime> creneauRetenuJusqua(UUID reference, String email) {
        Commande commande = commandeDuMembre(reference, email);
        if (commande.getStatut() != StatutCommande.EN_ATTENTE_PAIEMENT || !retenues.retientEncore(commande.getId())) {
            return Optional.empty();
        }
        return Optional.of(commande.getDateCommande().plus(ExpirationCommandesJob.DELAI_PAIEMENT)
                .atZone(fuseau.zone()).toLocalTime());
    }

    /**
     * Durée de la retenue en minutes, annoncée au récapitulatif : l'échéance de la commande
     * (RM-21). Le client ne voit l'heure limite qu'au retour du paiement, il apprend donc la
     * durée avant de partir payer.
     */
    public long minutesDeRetenue() {
        return ExpirationCommandesJob.DELAI_PAIEMENT.toMinutes();
    }

    /**
     * Un créneau choisi au récapitulatif a été réservé au paiement : une ligne de la commande
     * porte un choix et un rendez-vous l'exécute. Le retour du paiement mène alors aux rendez-vous.
     */
    @Transactional(readOnly = true)
    public boolean rendezVousReserveAuPaiement(UUID reference, String email) {
        Commande commande = commandeDuMembre(reference, email);
        return commande.getStatut() == StatutCommande.PAYEE
                && commandes.lignesServiceDe(commande).stream().anyMatch(l -> l.getCreneauChoisi().isPresent())
                && !commandes.rendezVousQuiExecutent(commande).isEmpty();
    }

    /**
     * Le créneau choisi au récapitulatif n'a pas pu être réservé au paiement : la commande est
     * payée et une prestation qui portait un choix reste à planifier. Le retour du paiement le
     * dit au membre, qui choisit une autre date.
     */
    @Transactional(readOnly = true)
    public boolean creneauChoisiPerdu(UUID reference, String email) {
        Commande commande = commandeDuMembre(reference, email);
        return commande.getStatut() == StatutCommande.PAYEE
                && lignesAPlanifier(commande).stream().anyMatch(l -> l.getCreneauChoisi().isPresent());
    }

    /**
     * Dernier jour où le membre peut se rétracter de la commande entière et être remboursé en
     * entier, vide pour une commande entamée ou hors délai. Un créneau choisi perdu propose ce
     * second choix à cette condition seulement, la même que le détail de la commande.
     */
    @Transactional(readOnly = true)
    public Optional<LocalDate> retractationPossibleJusquAu(UUID referenceCommande) {
        return Optional.ofNullable(retractationJusquAu(commande(referenceCommande)));
    }

    /** Même jour, pour le membre qui revient du paiement. */
    @Transactional(readOnly = true)
    public Optional<LocalDate> retractationPossibleJusquAu(UUID reference, String email) {
        return Optional.ofNullable(retractationJusquAu(commandeDuMembre(reference, email)));
    }

    /**
     * Le garage fixe le rendez-vous des prestations du véhicule, aux mêmes conditions que le
     * membre : pas avant le premier jour de la fenêtre, sur un créneau libre. Le rendez-vous
     * est confirmé et le membre prévenu par courriel et dans son espace.
     *
     * @throws CreneauIndisponibleException jour antérieur au premier jour, créneau fermé ou pris
     */
    @Transactional
    @PreAuthorize("hasRole('ADMINISTRATEUR')")
    public Rdv planifierParLeGarage(UUID reference, UUID vehicule, Instant debut) {
        Commande commande = commande(reference);
        return dossierOuvert(rdvs.planifierLignesPayeesParLeGarage(commande.getMembre().getEmail(), vehicule,
                payees(lignesAReserver(commande, vehicule, debut)), debut));
    }

    /**
     * Rendez-vous manqués de la commande, par véhicule. Déduit des rendez-vous qui exécutent
     * ses lignes, comme ce qui reste à planifier : aucun compteur à tenir en base, et une
     * absence corrigée cesse de compter d'elle-même.
     */
    private Map<Long, Integer> absencesParVehicule(Commande commande) {
        return commandes.absencesParVehicule(commande.getId()).stream()
                .collect(Collectors.toMap(ligne -> ((Number) ligne[0]).longValue(),
                        ligne -> ((Number) ligne[1]).intValue()));
    }

    /** Le membre choisit-il encore lui-même la date pour ce véhicule ? */
    private boolean choixEnLigne(Commande commande, UUID vehicule) {
        Map<Long, Integer> absences = absencesParVehicule(commande);
        return parcDe(commande).values().stream()
                .filter(v -> v.getReference().equals(vehicule))
                .noneMatch(v -> absences.getOrDefault(v.getId(), 0) >= ABSENCES_AVANT_FIN_DU_CHOIX_EN_LIGNE);
    }

    /** Verrouille la commande et rend les lignes du véhicule, refusées hors de la fenêtre. */
    private List<LignePanier> lignesAReserver(Commande commande, UUID vehicule, Instant debut) {
        commandes.verrouillerParId(commande.getId());
        List<LignePanier> lignes = lignesDuVehicule(commande, vehicule);
        if (lignes.isEmpty()) {
            throw new RefusTraduit("commande.rendez-vous.rien-pour-ce-vehicule",
                    "Aucune prestation de la commande " + commande.getNumero()
                            + " n'est à planifier pour ce véhicule.");
        }
        if (fuseau.jour(debut).isBefore(premierJour(commande))) {
            throw new CreneauIndisponibleException(CreneauIndisponibleException.NON_OUVERT,
                    "Jour antérieur au premier jour proposé pour cette commande.");
        }
        return lignes;
    }

    /**
     * Lignes à planifier qu'un rendez-vous sur ce véhicule reprend : les siennes, et celles
     * sans véhicule au parc. Vide pour un véhicule hors du parc du membre ou sans ligne.
     */
    private List<LignePanier> lignesDuVehicule(Commande commande, UUID vehicule) {
        List<LignePanier> lignes = lignesAPlanifier(commande);
        if (vehicule == null) {
            return List.of();
        }
        Map<Long, Vehicule> parc = parcDe(commande);
        Long id = parc.values().stream()
                .filter(v -> v.getReference().equals(vehicule))
                .map(Vehicule::getId).findFirst().orElse(null);
        if (id == null) {
            return List.of();
        }
        return lignes.stream()
                .filter(l -> id.equals(l.getVehiculeId()) || !parc.containsKey(l.getVehiculeId()))
                .toList();
    }

    private UUID vehiculeOuSeulPossible(Commande commande, UUID vehicule) {
        if (vehicule != null) {
            return vehicule;
        }
        APlanifier vue = aPlanifier(commande);
        return vue.vehicules().size() == 1 ? vue.vehicules().get(0).reference() : null;
    }

    /** Véhicules actifs du titulaire de la commande, par identifiant, dans l'ordre du parc. */
    private Map<Long, Vehicule> parcDe(Commande commande) {
        return vehicules.findByMembre(commande.getMembre().getEmail()).stream()
                .collect(Collectors.toMap(Vehicule::getId, Function.identity(), (a, b) -> a,
                        LinkedHashMap::new));
    }

    private static List<String> libelles(List<LignePanier> lignes) {
        return lignes.stream().map(LignePanier::getLibelleFige).toList();
    }

    /**
     * Une rétractation acceptée annule, dans sa transaction, les rendez-vous à venir qui
     * exécutaient les prestations de la commande. Le motif est rédigé dans la langue du
     * membre, qui le lit sur son rendez-vous. Un rendez-vous déjà commencé reste : le
     * garage a accepté la rétractation en sachant que l'exécution avait eu lieu (CDE, art.
     * VI.51, § 3).
     *
     * @return le nombre de rendez-vous annulés
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int annulerPourRetractation(Commande commande, Instant maintenant) {
        return annulerLesRendezVousAVenir(commande, maintenant, "rdv.motif.retractation",
                RdvStatutModifieEvent.Origine.RETRACTATION);
    }

    /** Même annulation des rendez-vous à venir, quand c'est le garage qui annule la commande. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int annulerPourAnnulationParLeGarage(Commande commande, Instant maintenant) {
        return annulerLesRendezVousAVenir(commande, maintenant, "rdv.motif.annulation-garage",
                RdvStatutModifieEvent.Origine.ANNULATION_DE_LA_COMMANDE);
    }

    /** La commande est-elle entamée, donc impossible à annuler en entier ? */
    @Transactional(readOnly = true)
    public boolean entamee(Commande commande) {
        return commandes.enPartieExecuteeOuRemise(commande.getId());
    }

    private int annulerLesRendezVousAVenir(Commande commande, Instant maintenant, String cleMotif,
                                           RdvStatutModifieEvent.Origine origine) {
        String motif = messages.getMessage(cleMotif, new Object[]{commande.getNumero()},
                LanguesSupportees.duCompte(commande.getMembre().getLangue()));
        int annules = 0;
        for (Rdv rdv : commandes.rendezVousQuiExecutent(commande)) {
            if (rdv.peutEtreAnnuleParLeGarage(maintenant)) {
                rdv.annulerParLeGarage(motif, maintenant);
                rendezVous.saveAndFlush(rdv);
                evenements.publishEvent(new RdvStatutModifieEvent(rdv.getReference(), origine,
                        commande.getReference()));
                annules++;
            }
        }
        return annules;
    }

    private FenetreExecution.Fenetre fenetre(Commande commande) {
        return fenetres.pour(fuseau.jour(commande.getDateCommande()), commande.isRenonciationVi53());
    }

    LocalDate premierJour(Commande commande) {
        return fenetre(commande).aPartirDu();
    }

    private List<LignePanier> lignesAPlanifier(Commande commande) {
        List<LignePanier> lignes = commande.getStatut() == StatutCommande.PAYEE
                ? commandes.lignesAPlanifier(commande.getId()) : List.of();
        if (lignes.isEmpty()) {
            throw new RefusTraduit("commande.rendez-vous.rien-a-planifier",
                    "Aucune prestation de la commande " + commande.getNumero() + " n'est à planifier.");
        }
        return lignes;
    }

    private static List<Rdv.LignePayee> payees(List<LignePanier> lignes) {
        return lignes.stream()
                .map(l -> new Rdv.LignePayee(l.getPrestation(), l.getQuantite(), l.getPrixUnitaireHtva(),
                        l.getTauxTva(), l.getChoixPieces().orElse(null), l.getId()))
                .toList();
    }

    private Commande commande(UUID reference) {
        return commandes.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", reference));
    }

    /** Une commande d'un autre membre est introuvable, comme une référence inventée. */
    private Commande commandeDuMembre(UUID reference, String email) {
        return commandes.findByReference(reference)
                .filter(commande -> commande.getMembre().getEmail().equals(email))
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", reference));
    }
}
