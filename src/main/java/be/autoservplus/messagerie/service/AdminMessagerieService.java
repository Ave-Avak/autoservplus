package be.autoservplus.messagerie.service;

import be.autoservplus.notification.domain.CibleNotification;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.numerotation.CompteurAnnuel;
import be.autoservplus.common.numerotation.TypeCompteur;
import be.autoservplus.common.web.NumeroPage;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.messagerie.domain.Conversation;
import be.autoservplus.messagerie.domain.RoleExpediteur;
import be.autoservplus.messagerie.repository.ConversationRepository;
import be.autoservplus.messagerie.service.dto.ConversationVue;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.notification.service.NotificationService;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Côté garage de la messagerie (BL-5).
 *
 * <p>Aucun contrôle de propriété ici, et c'est voulu : le garage est le second
 * interlocuteur de <b>tous</b> les fils. Le cloisonnement porte sur le membre, pas sur
 * l'administration.</p>
 *
 * <p>{@code @PreAuthorize} de classe en défense en profondeur : la protection d'URL
 * {@code /admin/**} filtre déjà le rôle, le service refuse en second.</p>
 *
 * <p><b>La clôture est réversible</b> : elle ferme le fil sans effacer la trace, et le
 * garage peut rouvrir si le sujet revient. Répondre ne rouvre pas automatiquement :
 * la reouverture est un geste explicite, sans quoi une réponse malencontreuse
 * relancerait un dossier que le garage venait de clore.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMINISTRATEUR')")
public class AdminMessagerieService {

    private final ConversationRepository conversations;
    private final UtilisateurRepository membres;
    private final ConversationMapper mapper;
    private final ParametreAtelierRepository parametres;
    private final NotificationService notifications;
    private final ServiceCourriel courriels;
    private final Clock horloge;
    private final InterventionRepository interventions;
    private final FilDuRendezVous filDuRendezVous;
    private final CompteurAnnuel compteur;

    public AdminMessagerieService(ConversationRepository conversations,
                                  UtilisateurRepository membres,
                                  ConversationMapper mapper,
                                  ParametreAtelierRepository parametres,
                                  NotificationService notifications,
                                  ServiceCourriel courriels,
                                  Clock horloge,
                                  InterventionRepository interventions,
                                  FilDuRendezVous filDuRendezVous,
                                  CompteurAnnuel compteur) {
        this.interventions = interventions;
        this.filDuRendezVous = filDuRendezVous;
        this.compteur = compteur;
        this.conversations = conversations;
        this.membres = membres;
        this.mapper = mapper;
        this.parametres = parametres;
        this.notifications = notifications;
        this.courriels = courriels;
        this.horloge = horloge;
    }

    /**
     * Tous les fils, par page. Les ouverts avant les clos.
     *
     * @param page numéro de page à partir de zéro, borné
     */
    public Page<ConversationVue> tous(int page) {
        ZoneId zone = parametres.courants().zone();
        return conversations.tousPourLeGarage(
                        PageRequest.of(NumeroPage.borne(page, TAILLE_PAGE), TAILLE_PAGE))
                .map(fil -> mapper.resume(fil, RoleExpediteur.ADMINISTRATEUR, zone));
    }

    /** Fils par page au back-office. */
    public static final int TAILLE_PAGE = 50;

    /**
     * Détail d'un fil. Ouvrir vaut lecture, comme côté membre : les messages, et les
     * notifications de l'administrateur qui mènent à ce fil.
     */
    @Transactional
    public ConversationVue lire(String emailAdministrateur, UUID reference) {
        Conversation fil = charger(reference);
        fil.marquerLuPar(RoleExpediteur.ADMINISTRATEUR, horloge.instant());
        notifications.marquerLuesCellesDe(emailAdministrateur, CibleNotification.fil(fil.getReference()));
        return mapper.detail(fil, RoleExpediteur.ADMINISTRATEUR, parametres.courants().zone());
    }

    /** Messages postérieurs au curseur, pour le rafraîchissement du fil ouvert au garage. */
    @Transactional
    public ConversationVue suite(UUID reference, long apres) {
        Conversation fil = charger(reference);
        fil.marquerLuPar(RoleExpediteur.ADMINISTRATEUR, horloge.instant());
        return mapper.suite(fil, RoleExpediteur.ADMINISTRATEUR, parametres.courants().zone(), apres);
    }

    /** Fil du dossier, ou du rendez-vous qui l'a ouvert, pour le lien de sa page. */
    @Transactional(readOnly = true)
    public Optional<UUID> filDuDossier(UUID referenceIntervention) {
        return interventions.findByReference(referenceIntervention)
                .flatMap(filDuRendezVous::duDossier)
                .map(Conversation::getReference);
    }

    /**
     * Le garage écrit au client depuis le dossier. Un fil existe déjà pour ce dossier ou son
     * rendez-vous : le message y entre. Sinon un fil s'ouvre, rattaché au dossier, au nom du
     * titulaire. Le client est prévenu comme pour une réponse : notification qui mène au fil,
     * et courriel sans le corps. Le dossier est verrouillé le temps du choix.
     *
     * @return le fil où le message est entré
     */
    @Transactional
    public UUID ecrireDepuisLeDossier(String emailAdministrateur, UUID referenceIntervention,
                                      String sujet, String corps) {
        var dossier = interventions.verrouiller(referenceIntervention)
                .orElseThrow(() -> new RessourceIntrouvableException("Intervention", referenceIntervention));
        var existant = filDuRendezVous.duDossier(dossier);
        if (existant.isPresent()) {
            repondre(emailAdministrateur, existant.get().getReference(), corps);
            return existant.get().getReference();
        }
        Utilisateur titulaire = dossier.titulaire();
        if (titulaire == null) {
            throw new RessourceIntrouvableException("Intervention", referenceIntervention);
        }
        Conversation fil = new Conversation(compteur.prochainNumero(
                TypeCompteur.FIL), titulaire, dossier, sujet);
        conversations.save(fil);
        repondre(emailAdministrateur, fil.getReference(), corps);
        return fil.getReference();
    }

    @Transactional
    public void repondre(String emailAdministrateur, UUID reference, String corps) {
        Conversation fil = charger(reference);
        Utilisateur auteur = membres.findByEmail(emailAdministrateur)
                .orElseThrow(() -> new RessourceIntrouvableException(
                        "Utilisateur", emailAdministrateur));
        fil.ajouter(auteur, RoleExpediteur.ADMINISTRATEUR, corps, horloge.instant());
        notifications.deposer(fil.getMembre(), TypeNotification.MESSAGE_RECU,
                CibleNotification.fil(fil.getReference()), fil.getSujet());
        // A26 : le membre est prévenu par courriel, sans le corps du message, après validation.
        courriels.envoyerAvisReponseGarage(fil.getMembre(), fil.getNumero(), fil.getSujet(),
                fil.getReference());
    }

    @Transactional
    public void cloturer(UUID reference) {
        charger(reference).cloturer();
    }

    @Transactional
    public void rouvrir(UUID reference) {
        charger(reference).rouvrir();
    }

    private Conversation charger(UUID reference) {
        return conversations.findByReferenceAvecMessages(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Conversation", reference));
    }
}
