package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.i18n.LanguesSupportees;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.CreneauIndisponibleException;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.DelaiRetractation;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.repository.CommandeRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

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

    public RendezVousCommandeService(CommandeRepository commandes, VehiculeRepository vehicules,
                                     RdvService rdvs, RdvRepository rendezVous, FuseauGarage fuseau,
                                     MessageSource messages, ApplicationEventPublisher evenements) {
        this.commandes = commandes;
        this.vehicules = vehicules;
        this.rdvs = rdvs;
        this.rendezVous = rendezVous;
        this.fuseau = fuseau;
        this.messages = messages;
        this.evenements = evenements;
    }

    /** Véhicule du membre, proposé au choix. */
    public record VehiculeChoisissable(UUID reference, String libelle) {
    }

    /**
     * Ce que l'écran de planification montre.
     *
     * @param premierJour premier jour proposé, après le délai de rétractation sans demande expresse
     */
    public record APlanifier(UUID reference, String numero, List<String> prestations,
                             String langueContrat, boolean renonciationVi53, LocalDate premierJour,
                             LocalDate dernierJour, List<VehiculeChoisissable> vehicules) {
    }

    /** Rendez-vous qui exécute des prestations de la commande, pour le détail de la commande. */
    public record RendezVousLie(UUID reference, String numero, LocalDateTime debut, String statut) {
    }

    /** Ce que le détail de la commande dit de la planification. */
    public record EtatPlanification(boolean aPlanifier, List<RendezVousLie> rendezVous) {
    }

    @Transactional(readOnly = true)
    public EtatPlanification etat(UUID reference, String email) {
        Commande commande = commandeDuMembre(reference, email);
        boolean aPlanifier = commande.getStatut() == StatutCommande.PAYEE
                && !commandes.lignesAPlanifier(commande.getId()).isEmpty();
        List<RendezVousLie> lies = commandes.rendezVousQuiExecutent(commande).stream()
                .map(rdv -> new RendezVousLie(rdv.getReference(), rdv.getNumero(),
                        LocalDateTime.ofInstant(rdv.getDebut(), fuseau.zone()), rdv.getStatut().name()))
                .toList();
        return new EtatPlanification(aPlanifier, lies);
    }

    @Transactional(readOnly = true)
    public APlanifier aPlanifier(UUID reference, String email) {
        Commande commande = commandeDuMembre(reference, email);
        List<LignePanier> lignes = lignesAPlanifier(commande);
        return new APlanifier(commande.getReference(), commande.getNumero(),
                lignes.stream().map(LignePanier::getLibelleFige).toList(),
                commande.getLangueDocument().name(), commande.isRenonciationVi53(),
                premierJour(commande), rdvs.dernierJourReservable(),
                vehicules.findByMembre(email).stream()
                        .map(v -> new VehiculeChoisissable(v.getReference(),
                                "%s %s (%s)".formatted(v.getMarque(), v.getModele(), v.getPlaque())))
                        .toList());
    }

    /** Heures de départ un jour donné pour les prestations à planifier, aucune avant le premier jour. */
    @Transactional(readOnly = true)
    public List<CreneauVue> creneaux(UUID reference, String email, LocalDate jour) {
        Commande commande = commandeDuMembre(reference, email);
        if (jour == null || jour.isBefore(premierJour(commande))) {
            return List.of();
        }
        return rdvs.creneauxPourDuree(jour, RdvService.dureeMinutes(payees(lignesAPlanifier(commande))));
    }

    /**
     * Crée le rendez-vous des prestations encore à planifier. La commande est verrouillée
     * pendant le choix : deux onglets ne planifient pas deux fois la même ligne.
     *
     * @throws CreneauIndisponibleException jour antérieur au premier jour proposé, créneau
     *                                      fermé ou pris
     */
    @Transactional
    public Rdv planifier(UUID reference, String email, UUID vehicule, Instant debut, String commentaire) {
        Commande commande = commandeDuMembre(reference, email);
        commandes.verrouillerParId(commande.getId());
        List<LignePanier> lignes = lignesAPlanifier(commande);
        if (fuseau.jour(debut).isBefore(premierJour(commande))) {
            throw new CreneauIndisponibleException(CreneauIndisponibleException.NON_OUVERT,
                    "Jour antérieur au premier jour proposé pour cette commande.");
        }
        return rdvs.reserverLignesPayees(email, vehicule, payees(lignes), debut, commentaire);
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
        String motif = messages.getMessage("rdv.motif.retractation", new Object[]{commande.getNumero()},
                LanguesSupportees.duCompte(commande.getMembre().getLangue()));
        int annules = 0;
        for (Rdv rdv : commandes.rendezVousQuiExecutent(commande)) {
            if (rdv.peutEtreAnnuleParLeGarage(maintenant)) {
                rdv.annulerParLeGarage(motif, maintenant);
                rendezVous.saveAndFlush(rdv);
                evenements.publishEvent(new RdvStatutModifieEvent(rdv.getReference()));
                annules++;
            }
        }
        return annules;
    }

    /**
     * Le lendemain de la fin du délai de rétractation sans demande expresse, sinon le
     * premier jour ouvert à la réservation, le plus tardif des deux.
     */
    LocalDate premierJour(Commande commande) {
        LocalDate reservable = rdvs.premierJourReservable();
        if (commande.isRenonciationVi53()) {
            return reservable;
        }
        LocalDate apresLeDelai = DelaiRetractation.dernierJour(fuseau.jour(commande.getDateCommande()))
                .plusDays(1);
        return apresLeDelai.isAfter(reservable) ? apresLeDelai : reservable;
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

    /** Une commande d'un autre membre est introuvable, comme une référence inventée. */
    private Commande commandeDuMembre(UUID reference, String email) {
        return commandes.findByReference(reference)
                .filter(commande -> commande.getMembre().getEmail().equals(email))
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", reference));
    }
}
