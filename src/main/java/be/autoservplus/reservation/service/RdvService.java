package be.autoservplus.reservation.service;

import be.autoservplus.catalogue.service.dto.PrestationRetenueVue;
import be.autoservplus.catalogue.service.dto.CategorieVue;
import be.autoservplus.catalogue.service.dto.ArticleVue;
import be.autoservplus.i18n.LanguesSupportees;
import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.catalogue.domain.ChoixPiecesRefuseException;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.PrestationChoisie;
import be.autoservplus.common.ReserveAuxTests;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.exception.TransitionRefusee;
import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.*;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import be.autoservplus.reservation.service.dto.ConditionsReservation;
import be.autoservplus.reservation.service.dto.CreneauDisponible;
import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.reservation.web.dto.ModificationRdvVue;
import be.autoservplus.reservation.web.dto.RdvVue;
import java.util.function.Predicate;
import java.text.Collator;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Prise, consultation et annulation des rendez-vous par le membre.
 *
 * <p>La réservation vérifie dans l'ordre : le propriétaire du véhicule, l'activité des
 * prestations, le plafond de demandes en attente, l'appartenance de l'intervalle aux
 * plages d'ouverture, puis l'existence d'un poste libre. Si deux demandes concurrentes
 * franchissent toutes ces étapes pour le même intervalle, la contrainte d'exclusion
 * PostgreSQL rejette la seconde à l'écriture : elle est traduite en règle métier
 * plutôt que remontee comme erreur technique.</p>
 */
@Service
@Transactional(readOnly = true)
public class RdvService {

    private static final Logger log = LoggerFactory.getLogger(RdvService.class);

    private final RdvRepository rdvs;
    private final UtilisateurRepository membres;
    private final PrestationRepository prestations;
    private final ParametreAtelierRepository parametres;
    private final VehiculeService vehicules;
    private final DisponibiliteService disponibilites;
    private final GenerateurNumeroRdv numeros;
    private final AvisRendezVous avis;
    private final EcheanceReponse echeances;
    private final IdentiteGarage garage;
    private final Clock horloge;

    public RdvService(RdvRepository rdvs, UtilisateurRepository membres,
                      PrestationRepository prestations, ParametreAtelierRepository parametres,
                      VehiculeService vehicules, DisponibiliteService disponibilites,
                      GenerateurNumeroRdv numeros, AvisRendezVous avis, EcheanceReponse echeances,
                      IdentiteGarage garage, Clock horloge) {
        this.rdvs = rdvs;
        this.membres = membres;
        this.prestations = prestations;
        this.parametres = parametres;
        this.vehicules = vehicules;
        this.disponibilites = disponibilites;
        this.numeros = numeros;
        this.avis = avis;
        this.echeances = echeances;
        this.garage = garage;
        this.horloge = horloge;
    }

    // --- consultation ----------------------------------------------------------------

    public List<Rdv> rdvsDuMembre(String email) {
        return rdvs.findByMembre(email);
    }

    /** Même exception pour une référence inconnue et pour le rendez-vous d'autrui. */
    public Rdv rdvDuMembre(UUID reference, String email) {
        Rdv rdv = rdvs.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Rdv", reference));
        if (!rdv.getMembre().getEmail().equals(email)) {
            throw new RessourceIntrouvableException("Rdv", reference);
        }
        return rdv;
    }

    // --- réservation -----------------------------------------------------------------

    /** Pièces fournies par le garage pour chaque prestation qui propose le choix. */
    @ReserveAuxTests
    @Transactional
    public Rdv reserver(String email, UUID vehiculeReference, List<UUID> prestationReferences,
                        Instant debut, String commentaire) {
        Map<UUID, ChoixPieces> parDefaut = new HashMap<>();
        if (prestationReferences != null) {
            prestationReferences.stream().distinct()
                    .forEach(ref -> prestations.findByReference(ref)
                            .map(Prestation::choixParDefaut)
                            .ifPresent(choix -> parDefaut.put(ref, choix)));
        }
        return reserver(email, vehiculeReference, prestationReferences, parDefaut, debut, commentaire);
    }

    /**
     * @param choixPieces choix des pièces par référence de prestation. Aucun n'est déduit :
     *                    une prestation qui propose un prix pose seule sans choix dans la
     *                    table est refusée.
     * @throws ChoixPiecesRefuseException choix absent alors qu'une prestation le propose, ou
     *                                    donné alors qu'elle ne le propose pas
     * @throws AdresseRequisePourReserverException adresse postale du membre incomplète
     */
    @Transactional
    public Rdv reserver(String email, UUID vehiculeReference, List<UUID> prestationReferences,
                        Map<UUID, ChoixPieces> choixPieces, Instant debut, String commentaire) {

        ParametreAtelier p = parametres.courants();

        Utilisateur membre = membres.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
        // Avant tout le reste : sans adresse, rien de ce que le membre a choisi ne sera
        // réservé, autant le lui dire d'abord.
        if (!membre.adressePostaleComplete()) {
            throw new AdresseRequisePourReserverException();
        }
        Vehicule vehicule = vehicules.vehiculeDuMembre(vehiculeReference, email);
        List<Prestation> choisies = prestationsActives(prestationReferences);
        Map<UUID, ChoixPieces> choix = choixPieces == null ? Map.of() : choixPieces;
        List<PrestationChoisie> retenues = choisies.stream()
                .map(prestation -> new PrestationChoisie(prestation, choix.get(prestation.getReference())))
                .toList();

        long enAttente = rdvs.countByMembreEmailAndStatut(email, StatutRdv.EN_ATTENTE);
        if (enAttente >= p.getMaxRdvEnAttenteParMembre()) {
            throw new LimiteDemandesEnAttenteException(enAttente);
        }

        int dureeMinutes = choisies.stream().mapToInt(Prestation::getDureeMinutes).sum();
        Instant fin = debut.plus(Rdv.dureeArrondie(dureeMinutes, p.pas()));
        PosteAtelier poste = posteLibre(debut, fin);

        Rdv rdv = new Rdv(numeros.prochain(), membre, vehicule, poste, debut, p.pas(), retenues, commentaire);
        return enregistrerDemande(rdv, p, poste, debut, fin);
    }

    /**
     * Rendez-vous choisi par le membre pour des prestations déjà payées en ligne. Créneau,
     * poste et confirmation suivent les règles d'une réservation ordinaire.
     *
     * <p>La limite des demandes en attente ne s'applique pas : elle borne les demandes sans
     * engagement, et ces prestations sont payées. L'appelant tient la commande sous verrou et
     * a vérifié que ces lignes restent à planifier, d'où la transaction obligatoire.</p>
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Rdv reserverLignesPayees(String email, UUID vehiculeReference, List<Rdv.LignePayee> payees,
                                    Instant debut, String commentaire) {
        ParametreAtelier p = parametres.courants();
        Utilisateur membre = membres.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
        Vehicule vehicule = vehicules.vehiculeDuMembre(vehiculeReference, email);
        Instant fin = debut.plus(Rdv.dureeArrondie(dureeMinutes(payees), p.pas()));
        PosteAtelier poste = posteLibre(debut, fin, ReglesDeCreneau.PRESTATION_PAYEE);
        Rdv rdv = Rdv.pourLignesPayees(numeros.prochain(), membre, vehicule, poste, debut, p.pas(),
                payees, commentaire);
        return enregistrerDemande(rdv, p, poste, debut, fin);
    }

    /**
     * Rendez-vous du créneau choisi en commandant, posé au paiement reçu (V993). Le créneau a
     * été jugé aux règles du client quand il a été retenu : ici ne compte que ce qu'un geste du
     * garage a pu changer depuis ({@link DisponibiliteService#posteTenuAuPaiement}). Même
     * transaction obligatoire et même verrou de l'appelant que {@link #reserverLignesPayees}.
     *
     * @throws CreneauIndisponibleException le garage a fermé ce créneau, ou plus aucun poste
     *                                      n'y est libre
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Rdv reserverLignesPayeesAuPaiement(String email, UUID vehiculeReference, List<Rdv.LignePayee> payees,
                                              Instant debut) {
        ParametreAtelier p = parametres.courants();
        Utilisateur membre = membres.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
        Vehicule vehicule = vehicules.vehiculeDuMembre(vehiculeReference, email);
        Instant fin = debut.plus(Rdv.dureeArrondie(dureeMinutes(payees), p.pas()));
        PosteAtelier poste = disponibilites.posteTenuAuPaiement(debut, fin)
                .orElseThrow(() -> new CreneauIndisponibleException(CreneauIndisponibleException.PRIS,
                        "Le créneau choisi n'est plus disponible au paiement."));
        Rdv rdv = Rdv.pourLignesPayees(numeros.prochain(), membre, vehicule, poste, debut, p.pas(),
                payees, null);
        return enregistrerDemande(rdv, p, poste, debut, fin);
    }

    /**
     * Rendez-vous des lignes payées fixé par le garage au back-office. Confirmé d'emblée :
     * c'est le garage qui choisit le créneau, aucune réponse n'est attendue de lui. Le membre
     * l'apprend par courriel et dans son espace ({@link AvisRendezVous#planifieParLeGarage}).
     * Même transaction obligatoire et même verrou de l'appelant que
     * {@link #reserverLignesPayees}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Rdv planifierLignesPayeesParLeGarage(String email, UUID vehiculeReference,
                                                List<Rdv.LignePayee> payees, Instant debut) {
        ParametreAtelier p = parametres.courants();
        Utilisateur membre = membres.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
        Vehicule vehicule = vehicules.vehiculeDuMembre(vehiculeReference, email);
        Instant fin = debut.plus(Rdv.dureeArrondie(dureeMinutes(payees), p.pas()));
        PosteAtelier poste = posteLibre(debut, fin);
        Rdv rdv = Rdv.pourLignesPayees(numeros.prochain(), membre, vehicule, poste, debut, p.pas(),
                payees, null);
        Instant maintenant = horloge.instant();
        rdv.confirmer(maintenant);
        Rdv enregistre = inserer(rdv, poste, debut);
        log.info("Rendez-vous {} fixe par le garage sur {} de {} a {}",
                enregistre.getNumero(), poste.getLibelle(), debut, fin);
        if (enregistre.confirmationTientLieuDeRappel(maintenant, p.delaiRappel())) {
            rdvs.reserverRappel(enregistre.getId(), maintenant);
        }
        avis.planifieParLeGarage(enregistre);
        return enregistre;
    }

    /** Durée de travail des lignes payées, quantité comprise, comme {@code LigneRdv.dureeMinutes}. */
    public static int dureeMinutes(List<Rdv.LignePayee> payees) {
        return payees.stream().mapToInt(l -> l.prestation().getDureeMinutes() * l.quantite()).sum();
    }

    private PosteAtelier posteLibre(Instant debut, Instant fin) {
        return posteLibre(debut, fin, ReglesDeCreneau.MEMBRE);
    }

    private PosteAtelier posteLibre(Instant debut, Instant fin, ReglesDeCreneau regles) {
        if (!disponibilites.estReservable(debut, fin, regles)) {
            throw new CreneauIndisponibleException(CreneauIndisponibleException.NON_OUVERT,
                    "Ce créneau n'est pas ouvert à la réservation.");
        }
        return disponibilites.premierPosteLibre(debut, fin)
                .orElseThrow(() -> new CreneauIndisponibleException(CreneauIndisponibleException.PRIS,
                        "Ce créneau vient d'être pris. Choisissez-en un autre."));
    }

    private Rdv enregistrerDemande(Rdv rdv, ParametreAtelier p, PosteAtelier poste, Instant debut,
                                   Instant fin) {
        // Un rendez-vous de prestations payées en ligne est confirmé d'office, quel que soit le
        // réglage : le client a payé un créneau que le récapitulatif présentait comme libre, et un
        // refus le laisserait payé sans date. Le garage garde le déplacement et l'annulation
        // motivés. Alternative écartée : l'attente de confirmation, qui pouvait aussi expirer.
        if (p.isConfirmationAutomatique() || rdv.executeDesLignesPayees()) {
            rdv.confirmer(horloge.instant());
        } else {
            // Figée ici : un changement ultérieur des plages ou des paramètres ne la déplace pas.
            rdv.fixerEcheanceReponse(echeances.pour(horloge.instant(),
                    debut.atZone(p.zone()).toLocalDate(), p));
        }

        Rdv enregistre = inserer(rdv, poste, debut);
        // La référence du compte et non son adresse : une donnée personnelle n'a rien à
        // faire dans un journal d'exploitation.
        log.info("Rendez-vous {} demandé par le compte {} sur {} de {} à {}",
                enregistre.getNumero(), enregistre.getMembre().getReference(), poste.getLibelle(), debut, fin);
        Instant maintenant = horloge.instant();
        if (enregistre.confirmationTientLieuDeRappel(maintenant, p.delaiRappel())) {
            rdvs.reserverRappel(enregistre.getId(), maintenant);
        }
        avis.nouvelleDemande(enregistre);
        return enregistre;
    }

    /**
     * Insère le rendez-vous et traduit en créneau pris les deux issues par lesquelles
     * PostgreSQL écarte le perdant d'une course sur le même intervalle.
     */
    private Rdv inserer(Rdv rdv, PosteAtelier poste, Instant debut) {
        try {
            // saveAndFlush pour que la contrainte d'exclusion soit évaluée ici, dans le
            // service, et non à la fin de la transaction où on ne pourrait plus la traduire.
            return rdvs.saveAndFlush(rdv);
        } catch (DataIntegrityViolationException e) {
            // Seule ex_rdv_poste_intervalle dit qu'un autre membre a pris le créneau.
            // Une autre violation (numéro en double, clé étrangère) est un défaut : la
            // présenter comme une collision l'a déjà masquée sur la démonstration.
            if (!EtatSql.estUneExclusion(e)) {
                throw e;
            }
            log.info("Collision de reservation sur {} a {} : {}", poste.getLibelle(), debut, e.getMostSpecificCause().getMessage());
            throw new CreneauIndisponibleException(CreneauIndisponibleException.PRIS_PAR_UN_AUTRE,
                    "Ce créneau vient d'être pris par un autre membre. Choisissez-en un autre.", e);
        } catch (DataAccessException e) {
            // Deux insertions simultanées sur le même intervalle placent chacune sa ligne
            // dans l'index de la contrainte d'exclusion, puis vérifient l'autre. Chacune y
            // trouve une ligne non encore validée et attend la transaction qui l'a écrite :
            // PostgreSQL tranche cette attente croisée en abandonnant l'une des deux par un
            // interblocage (40P01), et non par une violation d'exclusion. Constaté sur la
            // machine plus lente de la CI. L'issue pour le membre est la même, le créneau
            // est pris. Toute autre erreur d'accès aux données remonte telle quelle.
            if (!EtatSql.estUnInterblocage(e)) {
                throw e;
            }
            log.info("Interblocage entre deux reservations sur {} a {} : {}", poste.getLibelle(), debut, e.getMostSpecificCause().getMessage());
            throw new CreneauIndisponibleException(CreneauIndisponibleException.PRIS_PAR_UN_AUTRE,
                    "Ce créneau vient d'être pris par un autre membre. Choisissez-en un autre.", e);
        }
    }

    private List<Prestation> prestationsActives(List<UUID> references) {
        if (references == null || references.isEmpty()) {
            throw new AucunePrestationChoisieException();
        }
        List<Prestation> resultat = new ArrayList<>();
        for (UUID reference : references.stream().distinct().toList()) {
            Prestation prestation = prestations.findByReference(reference)
                    .orElseThrow(() -> new RessourceIntrouvableException("Prestation", reference));
            if (!prestation.isActif()) {
                throw new PrestationIndisponibleException(prestation.libelle(LanguesSupportees.deLEcran()).texte());
            }
            resultat.add(prestation);
        }
        return resultat;
    }

    // --- vues pour l'interface -------------------------------------------------------

    /**
     * Prestations, parmi les références données, qui proposent le choix des pièces, avec leur
     * libellé dans la langue de l'écran. Le formulaire signale d'un coup tous les choix
     * manquants, là où le domaine s'arrête au premier.
     */
    public Map<UUID, String> prestationsAvecChoixDesPieces(List<UUID> references) {
        Locale langue = LanguesSupportees.deLEcran();
        Map<UUID, String> avecChoix = new LinkedHashMap<>();
        if (references != null) {
            references.stream().distinct()
                    .forEach(ref -> prestations.findByReference(ref)
                            .filter(Prestation::proposePoseSeule)
                            .ifPresent(p -> avecChoix.put(ref, p.libelle(langue).texte())));
        }
        return avecChoix;
    }

    /**
     * Prestations réservables, groupées par catégorie, dans la langue de l'écran et
     * triées sur le libellé affiché. Une prestation sans traduction garde son libellé
     * français, que la vue signale au gabarit.
     */
    public Map<CategorieVue, List<ArticleVue>> prestationsProposees() {
        Locale langue = LanguesSupportees.deLEcran();
        Collator ordre = Collator.getInstance(langue);
        // Une prestation à l'heure ne se réserve pas : le formulaire ne la propose pas.
        List<Prestation> triees = prestations.findByActifTrueOrderByLibelleAsc().stream()
                .filter(p -> !p.estALHeure())
                .sorted(Comparator.comparing(p -> p.libelle(langue).texte(), ordre))
                .toList();
        Map<CategorieVue, List<ArticleVue>> parCategorie = new LinkedHashMap<>();
        for (Prestation p : triees) {
            parCategorie.computeIfAbsent(CategorieVue.de(p.getCategorie(), langue), c -> new ArrayList<>())
                    .add(ArticleVue.de(p, langue));
        }
        return parCategorie;
    }

    /**
     * Prestation à cocher d'avance quand le membre arrive depuis la fiche d'une
     * prestation. Une référence absente, malformée, inconnue ou inactive ne coche rien
     * et ne lève rien : le lien vient d'une page publique, un catalogue modifié entre
     * l'affichage de la fiche et le clic ne doit pas transformer la prise de rendez-vous
     * en page d'erreur.
     */
    public Optional<UUID> prestationPreselectionnee(String reference) {
        if (reference == null || reference.isBlank()) {
            return Optional.empty();
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(reference.trim());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return prestations.findByReference(uuid)
                .filter(Prestation::isActif)
                .filter(p -> !p.estALHeure())
                .map(Prestation::getReference);
    }

    /** Heures de départ un jour donné pour une durée de travail donnée. */
    public List<CreneauVue> creneauxPourDuree(LocalDate jour, int dureeMinutes) {
        return creneauxPourDuree(jour, dureeMinutes, null);
    }

    /** Mêmes heures, les créneaux que ce client retient encore comptant comme libres (V993). */
    public List<CreneauVue> creneauxPourDuree(LocalDate jour, int dureeMinutes, Long membreQuiRetient) {
        return creneauxPourDuree(jour, dureeMinutes, membreQuiRetient, ReglesDeCreneau.MEMBRE);
    }

    /** Mêmes heures, selon qui choisit (voir {@link ReglesDeCreneau}). */
    public List<CreneauVue> creneauxPourDuree(LocalDate jour, int dureeMinutes, Long membreQuiRetient,
                                              ReglesDeCreneau regles) {
        if (jour == null || dureeMinutes <= 0) {
            return List.of();
        }
        ZoneId zone = parametres.courants().zone();
        return disponibilites.creneauxDuJour(jour, dureeMinutes, membreQuiRetient, regles).stream()
                .map(c -> new CreneauVue(
                        c.debut().toString(),
                        FormatageRdv.heureLisible(c.debut(), zone) + " - " + FormatageRdv.heureLisible(c.fin(), zone),
                        c.postesLibres()))
                .toList();
    }

    /**
     * Valeur de la case d'une heure de départ, telle que {@link #creneauxPour} l'écrit :
     * l'instant du jour et de l'heure lus dans le fuseau du garage.
     */
    public String valeurDuCreneau(LocalDate jour, LocalTime heure) {
        return jour.atTime(heure).atZone(parametres.courants().zone()).toInstant().toString();
    }

    /** Heures de départ un jour donne pour les prestations choisies. */
    public List<CreneauVue> creneauxPour(LocalDate jour, List<UUID> prestationReferences) {
        if (jour == null || prestationReferences == null || prestationReferences.isEmpty()) {
            return List.of();
        }
        int duree = prestationsActives(prestationReferences).stream().mapToInt(Prestation::getDureeMinutes).sum();
        ZoneId zone = parametres.courants().zone();
        return disponibilites.creneauxDuJour(jour, duree).stream()
                .map(c -> new CreneauVue(
                        c.debut().toString(),
                        FormatageRdv.heureLisible(c.debut(), zone) + " - " + FormatageRdv.heureLisible(c.fin(), zone),
                        c.postesLibres()))
                .toList();
    }

    /**
     * Premier jour proposé au sélecteur. En mode manuel, il suit la règle des créneaux :
     * un jour dont l'échéance de réponse ne laisse pas deux heures au garage n'a aucun
     * créneau, et l'annoncer comme premier jour possible conduisait à une liste vide.
     */
    /**
     * Jours de [du, au] qui ont au moins une heure libre pour cette durée : le client
     * choisit parmi eux au lieu de chercher à l'aveugle dans un calendrier. Les créneaux que
     * ce client retient encore comptent comme libres (V993).
     */
    public List<LocalDate> joursReservables(LocalDate du, LocalDate au, int dureeMinutes, Long membreQuiRetient) {
        return joursReservables(du, au, dureeMinutes, membreQuiRetient, ReglesDeCreneau.MEMBRE);
    }

    /** Mêmes jours, selon qui choisit (voir {@link ReglesDeCreneau}). */
    public List<LocalDate> joursReservables(LocalDate du, LocalDate au, int dureeMinutes, Long membreQuiRetient,
                                            ReglesDeCreneau regles) {
        List<LocalDate> jours = new ArrayList<>();
        if (du == null || au == null || dureeMinutes <= 0) {
            return jours;
        }
        for (LocalDate jour = du; !jour.isAfter(au); jour = jour.plusDays(1)) {
            if (!disponibilites.creneauxDuJour(jour, dureeMinutes, membreQuiRetient, regles).isEmpty()) {
                jours.add(jour);
            }
        }
        return jours;
    }

    /** Jours réservables pour ces prestations, du premier au dernier jour de réservation. */
    public List<LocalDate> joursReservablesPour(List<UUID> prestationReferences) {
        if (prestationReferences == null || prestationReferences.isEmpty()) {
            return List.of();
        }
        int duree = prestationsActives(prestationReferences).stream().mapToInt(Prestation::getDureeMinutes).sum();
        return joursReservables(premierJourReservable(), dernierJourReservable(), duree, null);
    }

    public LocalDate premierJourReservable() {
        return premierJourReservable(ReglesDeCreneau.MEMBRE);
    }

    /**
     * Même premier jour, selon qui choisit. Pour une prestation payée, le temps de réponse du
     * mode manuel ne compte pas : son rendez-vous est confirmé d'office.
     */
    public LocalDate premierJourReservable(ReglesDeCreneau regles) {
        ParametreAtelier p = parametres.courants();
        Instant maintenant = horloge.instant();
        LocalDate jour = maintenant.plus(p.delaiMinimal()).atZone(p.zone()).toLocalDate();
        if (p.isConfirmationAutomatique() || regles != ReglesDeCreneau.MEMBRE) {
            return jour;
        }
        LocalDate dernier = dernierJourReservable();
        while (jour.isBefore(dernier) && !echeances.laisseLeTempsDeRepondre(jour, maintenant, p)) {
            jour = jour.plusDays(1);
        }
        return jour;
    }

    public LocalDate dernierJourReservable() {
        ParametreAtelier p = parametres.courants();
        return horloge.instant().plus(p.horizon()).atZone(p.zone()).toLocalDate();
    }

    public List<RdvVue> vuesDuMembre(String email) {
        return rdvsDuMembre(email).stream().map(this::versVue).toList();
    }

    /** Rendez-vous du membre en deux temps, pour « Mes rendez-vous ». */
    public record RendezVousDuMembre(List<RdvVue> aVenir, List<RdvVue> passes) {
    }

    /**
     * Les rendez-vous à venir, demandés ou confirmés et pas encore finis, du plus proche au plus
     * lointain, puis les autres, du plus récent au plus ancien. Comme les rendez-vous « à venir »
     * et « passés » de Doctolib ou de Calendly : le membre vient d'abord voir le prochain.
     */
    public RendezVousDuMembre rendezVousDuMembre(String email) {
        Instant maintenant = horloge.instant();
        List<Rdv> tous = rdvsDuMembre(email);
        Predicate<Rdv> aVenir = r -> (r.getStatut() == StatutRdv.EN_ATTENTE
                || r.getStatut() == StatutRdv.CONFIRME) && r.getFin().isAfter(maintenant);
        return new RendezVousDuMembre(
                tous.stream().filter(aVenir).sorted(Comparator.comparing(Rdv::getDebut)).map(this::versVue).toList(),
                tous.stream().filter(aVenir.negate()).sorted(Comparator.comparing(Rdv::getDebut).reversed())
                        .map(this::versVue).toList());
    }

    public RdvVue vueDuMembre(UUID reference, String email) {
        return versVue(rdvDuMembre(reference, email));
    }

    private RdvVue versVue(Rdv rdv) {
        ZoneId zone = parametres.courants().zone();
        Locale langue = LanguesSupportees.deLEcran();
        return new RdvVue(
                rdv.getReference(),
                rdv.getNumero(),
                rdv.getStatut().name(),
                rdv.getDebut().atZone(zone).toLocalDate(),
                FormatageRdv.heureLisible(rdv.getDebut(), zone),
                FormatageRdv.heureLisible(rdv.getFin(), zone),
                rdv.getVehicule().getMarque() + " " + rdv.getVehicule().getModele() + " (" + rdv.getVehicule().getPlaque() + ")",
                rdv.getLignes().stream().map(l -> l.getPrestation().libelle(langue).texte()).toList(),
                rdv.getLignes().stream()
                        .map(l -> PrestationRetenueVue.de(l.getPrestation().libelle(langue).texte(), l.getChoixPieces(),
                                l.estPayeeEnLigne()))
                        .toList(),
                FormatageRdv.eurosEcran(rdv.montantTvac()),
                rdv.getCommentaire(),
                rdv.getMotifRefus(),
                peutEtreAnnule(rdv),
                rdv.peutEtreModifieParLeMembre(horloge.instant(), parametres.courants().delaiAnnulation()),
                rdv.executeDesLignesPayees() ? FormatageRdv.eurosEcran(rdv.montantPayeEnLigneTvac()) : null,
                rdv.executeDesLignesPayees()
                        ? FormatageRdv.eurosEcran(rdv.montantTvac().subtract(rdv.montantPayeEnLigneTvac())) : null);
    }

    /**
     * L'adresse du membre est-elle à compléter avant de réserver ? Le formulaire le dit dès
     * son affichage, pour que le membre ne le découvre pas après avoir tout choisi.
     */
    public boolean adresseACompleter(String email) {
        return membres.findByEmail(email).map(membre -> !membre.adressePostaleComplete()).orElse(false);
    }

    /**
     * Ce que le formulaire de réservation annonce : le mode de confirmation, le délai de
     * réponse du garage en mode manuel, et le téléphone pour un rendez-vous plus proche.
     */
    public ConditionsReservation conditions() {
        ParametreAtelier p = parametres.courants();
        return new ConditionsReservation(p.isConfirmationAutomatique(), p.getDelaiReponseHeures(),
                garage.telephone());
    }

    // --- annulation par le membre ----------------------------------------------------

    @Transactional
    public Rdv annuler(UUID reference, String email) {
        Rdv rdv = rdvDuMembre(reference, email);
        Duration delai = parametres.courants().delaiAnnulation();
        try {
            rdv.annulerParLeMembre(horloge.instant(), delai);
        } catch (TransitionRefusee refus) {
            throw refus;
        } catch (IllegalStateException e) {
            throw new RefusTraduit("RM-11", "rdv.annulation.delai",
                    new Object[]{delai.toHours()}, e.getMessage());
        }
        log.info("Rendez-vous {} annule par le membre", rdv.getNumero());
        avis.annulationParLeMembre(rdv);
        return rdv;
    }

    public boolean peutEtreAnnule(Rdv rdv) {
        return rdv.peutEtreAnnuleParLeMembre(horloge.instant(), parametres.courants().delaiAnnulation());
    }

    // --- déplacement par le membre ---------------------------------------------------

    /**
     * Déplace le rendez-vous du membre sur un nouveau créneau, aux règles d'une
     * réservation neuve (délai minimal, horizon, plages, jours fériés, temps de réponse
     * en mode manuel), sans le plafond des demandes en attente : déplacer n'ajoute
     * aucune demande. Le rendez-vous est modifié en place, il garde numéro, référence et
     * UID d'agenda.
     *
     * <p>{@code versionLue} est la version affichée au membre. Un écart dit que le
     * rendez-vous a changé depuis l'ouverture de la page (confirmé, déplacé ailleurs),
     * et le verrou de version départage deux déplacements simultanés que ce contrôle
     * n'aurait pas séparés.</p>
     */
    @Transactional
    public Rdv modifier(UUID reference, String email, Instant nouveauDebut, long versionLue) {
        ParametreAtelier p = parametres.courants();
        Rdv rdv = rdvDuMembre(reference, email);
        if (rdv.getVersion() != versionLue) {
            throw modificationPerimee();
        }
        Instant maintenant = horloge.instant();
        if (!rdv.peutEtreModifieParLeMembre(maintenant, p.delaiAnnulation())) {
            throw new RefusTraduit("RM-11", "rdv.modification.delai",
                    new Object[]{p.delaiAnnulation().toHours()},
                    "Le déplacement en ligne n'est plus possible à moins de %d heures du rendez-vous."
                            .formatted(p.delaiAnnulation().toHours()));
        }

        Instant fin = nouveauDebut.plus(rdv.duree());
        if (!disponibilites.estReservable(nouveauDebut, fin)) {
            throw new CreneauIndisponibleException(CreneauIndisponibleException.NON_OUVERT,
                    "Ce créneau n'est pas ouvert à la réservation.");
        }
        PosteAtelier poste = disponibilites.premierPosteLibre(nouveauDebut, fin, rdv)
                .orElseThrow(() -> new CreneauIndisponibleException(CreneauIndisponibleException.PRIS,
                        "Ce créneau vient d'être pris. Choisissez-en un autre."));

        Instant ancienDebut = rdv.getDebut();
        Instant echeance = p.isConfirmationAutomatique() ? null
                : echeances.pour(maintenant, nouveauDebut.atZone(p.zone()).toLocalDate(), p);
        rdv.modifierParLeMembre(nouveauDebut, poste, maintenant, p.delaiAnnulation(),
                p.isConfirmationAutomatique(), echeance);
        ecrireDeplacement(rdv, poste, nouveauDebut);

        // Le rappel et la relance portaient sur l'ancien créneau.
        rdvs.remettreRappelEtRelanceAZero(rdv.getId());
        if (rdv.confirmationTientLieuDeRappel(maintenant, p.delaiRappel())) {
            rdvs.reserverRappel(rdv.getId(), maintenant);
        }
        log.info("Rendez-vous {} deplace par le membre de {} a {}, poste {}, statut {}",
                rdv.getNumero(), ancienDebut, nouveauDebut, poste.getLibelle(), rdv.getStatut());
        avis.modificationParLeMembre(rdv, ancienDebut);
        return rdv;
    }

    /**
     * Écrit le déplacement et traduit ses trois échecs concurrents : un autre membre a
     * pris le créneau (exclusion ou interblocage, comme à la réservation), ou un autre
     * geste a modifié le rendez-vous depuis sa lecture (verrou de version).
     */
    private void ecrireDeplacement(Rdv rdv, PosteAtelier poste, Instant debut) {
        try {
            rdvs.saveAndFlush(rdv);
        } catch (OptimisticLockingFailureException e) {
            log.info("Deplacement concurrent du rendez-vous {} : {}", rdv.getNumero(), e.getMessage());
            throw modificationPerimee();
        } catch (DataIntegrityViolationException e) {
            if (!EtatSql.estUneExclusion(e)) {
                throw e;
            }
            throw new CreneauIndisponibleException(CreneauIndisponibleException.PRIS_PAR_UN_AUTRE,
                    "Ce créneau vient d'être pris par un autre membre. Choisissez-en un autre.", e);
        } catch (DataAccessException e) {
            if (!EtatSql.estUnInterblocage(e)) {
                throw e;
            }
            log.info("Interblocage au deplacement de {} sur {} a {}", rdv.getNumero(), poste.getLibelle(), debut);
            throw new CreneauIndisponibleException(CreneauIndisponibleException.PRIS_PAR_UN_AUTRE,
                    "Ce créneau vient d'être pris par un autre membre. Choisissez-en un autre.", e);
        }
    }

    private static RefusTraduit modificationPerimee() {
        return new RefusTraduit("rdv.modification.perimee",
                "Le rendez-vous a changé depuis l'ouverture de cette page. Vérifiez-le avant de le déplacer.");
    }

    /** Écran de déplacement, ou refus traduit si le rendez-vous ne se déplace plus en ligne. */
    public ModificationRdvVue vueModification(UUID reference, String email) {
        ParametreAtelier p = parametres.courants();
        Rdv rdv = rdvDuMembre(reference, email);
        if (!rdv.peutEtreModifieParLeMembre(horloge.instant(), p.delaiAnnulation())) {
            throw new RefusTraduit("RM-11", "rdv.modification.delai",
                    new Object[]{p.delaiAnnulation().toHours()},
                    "Le déplacement en ligne n'est plus possible.");
        }
        ZoneId zone = p.zone();
        return new ModificationRdvVue(rdv.getReference(), rdv.getNumero(),
                FormatageRdv.heureLisible(rdv.getDebut(), zone),
                FormatageRdv.heureLisible(rdv.getFin(), zone),
                rdv.getVersion(), p.isConfirmationAutomatique(),
                rdv.getDebut().atZone(zone).toLocalDate());
    }

    /** Heures où déplacer le rendez-vous un jour donné, sur sa durée exacte. */
    public List<CreneauVue> creneauxPourModifier(UUID reference, String email, LocalDate jour) {
        Rdv rdv = rdvDuMembre(reference, email);
        if (jour == null) {
            return List.of();
        }
        ZoneId zone = parametres.courants().zone();
        return disponibilites.creneauxPourDeplacer(rdv, jour, ReglesDeCreneau.MEMBRE).stream()
                .map(c -> new CreneauVue(
                        c.debut().toString(),
                        FormatageRdv.heureLisible(c.debut(), zone) + " - " + FormatageRdv.heureLisible(c.fin(), zone),
                        c.postesLibres()))
                .toList();
    }
}
