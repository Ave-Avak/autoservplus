package be.autoservplus.messagerie.service;

import be.autoservplus.notification.domain.CibleNotification;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.numerotation.CompteurAnnuel;
import be.autoservplus.common.numerotation.TypeCompteur;
import be.autoservplus.common.web.NumeroPage;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.messagerie.domain.Conversation;
import be.autoservplus.messagerie.domain.RoleExpediteur;
import be.autoservplus.messagerie.repository.ConversationRepository;
import be.autoservplus.messagerie.service.dto.ConversationVue;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.notification.service.NotificationService;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Messagerie entre un membre et le garage (BL-5), côté membre.
 *
 * <p><b>Ownership systématique.</b> Chaque accès passe par le couple (référence,
 * membre). Le fil d'autrui remonte en {@link RessourceIntrouvableException}, donc 404
 * et non 403 : répondre « interdit » confirmerait que la référence existe.</p>
 *
 * <p><b>Rattachement facultatif à une intervention seulement.</b> Le socle V7 ne
 * prévoit que {@code conversation.intervention_id}. Il n'existe ni {@code rdv_id} ni
 * {@code commande_id}. Un fil peut donc porter sur des travaux, ou rester libre. Le
 * membre qui veut parler d'une commande ouvre un fil libre et cite sa référence dans
 * le message, arbitrage retenu contre l'ajout d'une migration et d'un écran de choix
 * de contexte.</p>
 *
 * <p><b>Notification dans la transaction</b>, contrairement aux listeners d'événement :
 * il n'y a pas d'événement ici, l'envoi est l'action elle-même. Un échec doit annuler
 * l'ensemble plutôt que laisser un message que personne ne verra jamais.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("isAuthenticated()")
public class MessagerieService {

    private static final Logger log = LoggerFactory.getLogger(MessagerieService.class);

    /** Fils par page dans l'espace membre. */
    public static final int TAILLE_PAGE = 20;

    /** Délai minimal entre deux courriels au garage pour un même fil (Q-H-13). */
    static final Duration INTERVALLE_AVIS_GARAGE = Duration.ofMinutes(15);

    private final ConversationRepository conversations;
    private final UtilisateurRepository membres;
    private final InterventionRepository interventions;
    private final ParametreAtelierRepository parametres;
    private final NotificationService notifications;
    private final ServiceCourriel courriels;
    private final ConversationMapper mapper;
    private final CompteurAnnuel compteur;
    private final Clock horloge;
    private final RdvRepository rendezVous;
    private final FilDuRendezVous filDuRendezVous;

    public MessagerieService(ConversationRepository conversations,
                             UtilisateurRepository membres,
                             InterventionRepository interventions,
                             ParametreAtelierRepository parametres,
                             NotificationService notifications,
                             ServiceCourriel courriels,
                             ConversationMapper mapper,
                             CompteurAnnuel compteur,
                             Clock horloge,
                             RdvRepository rendezVous,
                             FilDuRendezVous filDuRendezVous) {
        this.rendezVous = rendezVous;
        this.filDuRendezVous = filDuRendezVous;
        this.conversations = conversations;
        this.membres = membres;
        this.interventions = interventions;
        this.parametres = parametres;
        this.notifications = notifications;
        this.courriels = courriels;
        this.mapper = mapper;
        this.compteur = compteur;
        this.horloge = horloge;
    }

    // --- lecture ------------------------------------------------------------------------

    /** @param page numéro de page à partir de zéro, borné */
    public Page<ConversationVue> mesFils(String email, int page) {
        ZoneId zone = parametres.courants().zone();
        return conversations.duMembre(membre(email),
                        PageRequest.of(NumeroPage.borne(page, TAILLE_PAGE), TAILLE_PAGE))
                .map(fil -> mapper.resume(fil, RoleExpediteur.MEMBRE, zone));
    }

    public long nombreFilsNonLus(String email) {
        return membres.findByEmail(email)
                .map(conversations::nombreFilsNonLusParLeMembre)
                .orElse(0L);
    }

    /**
     * Détail d'un fil du membre. <b>Marque au passage les messages du garage comme
     * lus</b> : ouvrir le fil, c'est le lire. Une action distincte « marquer comme lu »
     * obligerait à un second geste pour un effet que la consultation vient de produire.
     */
    @Transactional
    public ConversationVue lire(String email, UUID reference) {
        Conversation fil = filDuMembre(email, reference);
        fil.marquerLuPar(RoleExpediteur.MEMBRE, horloge.instant());
        notifications.marquerLuesCellesDe(email, CibleNotification.fil(fil.getReference()));
        return mapper.detail(fil, RoleExpediteur.MEMBRE, parametres.courants().zone());
    }

    /**
     * Messages du fil postérieurs au curseur, pour le rafraîchissement du fil ouvert. Ceux du
     * garage sont lus à leur affichage, comme à l'ouverture du fil.
     *
     * <p>L'appartenance est vérifiée avant que le curseur ne serve : un curseur ne désigne
     * jamais un fil, il ne fait que filtrer celui que le membre a le droit de lire.</p>
     */
    @Transactional
    public ConversationVue suite(String email, UUID reference, long apres) {
        Conversation fil = filDuMembre(email, reference);
        fil.marquerLuPar(RoleExpediteur.MEMBRE, horloge.instant());
        return mapper.suite(fil, RoleExpediteur.MEMBRE, parametres.courants().zone(), apres);
    }

    // --- écriture -----------------------------------------------------------------------

    /**
     * Ouvre un fil et y dépose le premier message.
     *
     * @param referenceIntervention travaux concernés, ou {@code null} pour un fil libre
     * @throws RessourceIntrouvableException intervention inconnue ou d'autrui
     */
    @Transactional
    public UUID ouvrir(String email, String sujet, String corps, UUID referenceIntervention) {
        Utilisateur membre = membre(email);
        Intervention intervention = referenceIntervention == null
                ? null : interventionDuMembre(email, referenceIntervention);

        Conversation fil = new Conversation(compteur.prochainNumero(TypeCompteur.FIL), membre,
                intervention, sujet);
        fil.ajouter(membre, RoleExpediteur.MEMBRE, corps, horloge.instant());
        conversations.save(fil);
        prevenirLeGarage(fil, membre);
        return fil.getReference();
    }

    /**
     * Rendez-vous du membre dont on prépare l'échange, pour le sujet prérempli.
     *
     * @param fil fil déjà ouvert pour ce rendez-vous ou son dossier, que le même bouton rouvre
     */
    public record RendezVousDuFil(UUID reference, String numero, LocalDateTime debut, String vehicule,
                                  UUID fil) {
    }

    /**
     * Le rendez-vous dont le membre veut parler au garage, et le fil qui en parle déjà.
     *
     * @throws RessourceIntrouvableException rendez-vous inconnu ou d'autrui
     */
    @Transactional(readOnly = true)
    public RendezVousDuFil rendezVousDuFil(String email, UUID referenceRdv) {
        var rdv = rdvDuMembre(email, referenceRdv);
        UUID fil = filDuRendezVous.duRendezVous(rdv, interventions.findByRdvId(rdv.getId()))
                .map(Conversation::getReference).orElse(null);
        return new RendezVousDuFil(rdv.getReference(), rdv.getNumero(),
                LocalDateTime.ofInstant(rdv.getDebut(), parametres.courants().zone()),
                rdv.getVehicule().designation(), fil);
    }

    /**
     * Premier message du membre à propos d'un rendez-vous. Le fil se rattache au dossier du
     * rendez-vous s'il est ouvert, sinon au rendez-vous. Si un fil existe déjà, le message y
     * entre : jamais deux fils pour un rendez-vous et son dossier. Le rendez-vous est
     * verrouillé le temps du choix, deux onglets n'ouvrent pas deux fils.
     *
     * @return le fil où le message est entré
     */
    @Transactional
    public UUID ouvrirPourLeRendezVous(String email, UUID referenceRdv, String sujet, String corps) {
        var rdv = rdvDuMembre(email, referenceRdv);
        rendezVous.verrouillerParId(rdv.getId());
        var dossier = interventions.findByRdvId(rdv.getId());
        var existant = filDuRendezVous.duRendezVous(rdv, dossier);
        if (existant.isPresent()) {
            repondre(email, existant.get().getReference(), corps);
            return existant.get().getReference();
        }
        Utilisateur membre = membre(email);
        Conversation fil = dossier.isPresent()
                ? new Conversation(compteur.prochainNumero(TypeCompteur.FIL), membre, dossier.get(), sujet)
                : Conversation.duRendezVous(compteur.prochainNumero(TypeCompteur.FIL), membre, rdv, sujet);
        fil.ajouter(membre, RoleExpediteur.MEMBRE, corps, horloge.instant());
        conversations.save(fil);
        prevenirLeGarage(fil, membre);
        return fil.getReference();
    }

    private Rdv rdvDuMembre(String email, UUID referenceRdv) {
        return rendezVous.findByReference(referenceRdv)
                .filter(r -> r.getMembre().getEmail().equals(email))
                .orElseThrow(() -> new RessourceIntrouvableException("Rdv", referenceRdv));
    }

    /** Répond dans un fil du membre. */
    @Transactional
    public void repondre(String email, UUID reference, String corps) {
        Conversation fil = filDuMembre(email, reference);
        Utilisateur membre = membre(email);
        fil.ajouter(membre, RoleExpediteur.MEMBRE, corps, horloge.instant());
        prevenirLeGarage(fil, membre);
    }

    // --- helpers privées -----------------------------------------------------------------

    private Conversation filDuMembre(String email, UUID reference) {
        Conversation fil = conversations.findByReferenceAvecMessages(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Conversation", reference));
        if (!fil.appartientA(email)) {
            throw new RessourceIntrouvableException("Conversation", reference);
        }
        return fil;
    }

    private Intervention interventionDuMembre(String email, UUID reference) {
        Intervention intervention = interventions.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Intervention", reference));
        // Le titulaire, et non le membre du rendez-vous : une intervention née d'une
        // commande ou d'une entrée directe n'a pas de rendez-vous.
        Utilisateur titulaire = intervention.titulaire();
        if (titulaire == null || !titulaire.getEmail().equals(email)) {
            throw new RessourceIntrouvableException("Intervention", reference);
        }
        return intervention;
    }

    private Utilisateur membre(String email) {
        return membres.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
    }

    /**
     * Avis au garage d'un message du membre : une notification à chaque administrateur, et un
     * courriel à l'adresse de l'atelier, au plus un par fil et par quart d'heure (Q-H-13).
     *
     * <p>La notification ne porte que le numéro du fil (Q-H-27). Elle reste chez
     * l'administrateur après la suppression du compte (F23), qui efface le fil : le sujet,
     * écrit par le membre, y aurait survécu.</p>
     */
    private void prevenirLeGarage(Conversation fil, Utilisateur membre) {
        if (fil.dernierMessageAppelleUnAvis(INTERVALLE_AVIS_GARAGE)) {
            courriels.envoyerAvisMessageAuGarage(fil.getNumero(), fil.getSujet(), membre.nomComplet(),
                    fil.getReference());
        }
        notifierLesAdministrateurs(fil.getNumero(), fil.getReference());
    }

    private void notifierLesAdministrateurs(String numeroFil, UUID referenceFil) {
        List<Utilisateur> administrateurs = membres.findByTypeUtilisateurAndStatut(
                TypeUtilisateur.ADMINISTRATEUR, StatutUtilisateur.ACTIF);
        if (administrateurs.isEmpty()) {
            log.warn("Message recu sur un fil sans administrateur actif a prevenir.");
            return;
        }
        administrateurs.forEach(administrateur ->
                notifications.deposer(administrateur, TypeNotification.MESSAGE_RECU,
                        CibleNotification.fil(referenceFil), numeroFil));
    }
}
