package be.autoservplus.avis.service;

import be.autoservplus.i18n.LanguesSupportees;
import be.autoservplus.notification.domain.CibleNotification;
import be.autoservplus.avis.domain.Avis;
import be.autoservplus.avis.repository.AvisRepository;
import be.autoservplus.avis.service.dto.AvisVue;
import be.autoservplus.avis.service.dto.NotePrestation;
import be.autoservplus.avis.service.dto.SyntheseAvis;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.domain.StatutIntervention;
import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.notification.service.NotificationService;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Dépôt et consultation des avis, côté membre et côté public.
 *
 * <p><b>Trois conditions au dépôt</b>, toutes vérifiées avant la première écriture :
 * l'intervention appartient au demandeur, elle est TERMINEE, et elle n'a pas déjà son
 * avis. La dernière est doublée par {@code uq_avis_intervention} en base. Le contrôle
 * applicatif donne un message utile, l'index empêche la course entre deux onglets.</p>
 *
 * <p><b>L'intervention d'autrui remonte en {@link RessourceIntrouvableException}</b>,
 * donc 404 et non 403 : répondre « interdit » confirmerait que la référence existe.</p>
 *
 * <p><b>La consultation publique n'est pas gardée</b> : la fiche prestation est
 * accessible sans compte ({@code /services/**} est en {@code permitAll}), et ses avis
 * en font partie. Seules les méthodes qui engagent un membre portent
 * {@code @PreAuthorize}.</p>
 */
@Service
@Transactional(readOnly = true)
public class AvisService {

    private static final Logger log = LoggerFactory.getLogger(AvisService.class);

    private final AvisRepository avis;
    private final InterventionRepository interventions;
    private final UtilisateurRepository membres;
    private final ParametreAtelierRepository parametres;
    private final NotificationService notifications;
    private final Clock horloge;

    public AvisService(AvisRepository avis,
                       InterventionRepository interventions,
                       UtilisateurRepository membres,
                       ParametreAtelierRepository parametres,
                       NotificationService notifications,
                       Clock horloge) {
        this.avis = avis;
        this.interventions = interventions;
        this.membres = membres;
        this.parametres = parametres;
        this.notifications = notifications;
        this.horloge = horloge;
    }

    // --- consultation publique ---------------------------------------------------------

    /** Note moyenne et volume d'avis publiés d'une prestation. */
    public SyntheseAvis synthese(UUID referencePrestation) {
        SyntheseAvis synthese = avis.syntheseParPrestation(referencePrestation);
        return synthese == null ? SyntheseAvis.vide() : synthese;
    }

    /**
     * Notes à montrer sur les cartes de la liste des prestations : seules celles qui ont
     * atteint le seuil de {@link SyntheseAvis#noteAffichable()}. Une prestation absente de
     * la table n'affiche pas de note.
     */
    public Map<UUID, SyntheseAvis> notesAffichables(Collection<UUID> referencesPrestations) {
        if (referencesPrestations.isEmpty()) {
            return Map.of();
        }
        return avis.notesParPrestation(referencesPrestations).stream()
                .filter(note -> note.synthese().noteAffichable())
                .collect(Collectors.toUnmodifiableMap(NotePrestation::reference, NotePrestation::synthese));
    }

    /** Avis publies d'une prestation, du plus récent au plus ancien. */
    public List<AvisVue> publiesPour(UUID referencePrestation) {
        ZoneId zone = parametres.courants().zone();
        return avis.publiesPourPrestation(referencePrestation).stream()
                .map(a -> AvisVue.de(a, a.getDateDepot().atZone(zone).toLocalDate()))
                .toList();
    }

    /** Note moyenne et nombre de tous les avis publiés du garage. */
    public SyntheseAvis syntheseGenerale() {
        SyntheseAvis synthese = avis.syntheseGenerale();
        return synthese == null ? SyntheseAvis.vide() : synthese;
    }

    /** Les derniers avis publiés avec un commentaire, du plus récent au plus ancien. */
    public List<AvisVue> derniersPublies(int nombre) {
        ZoneId zone = parametres.courants().zone();
        return avis.derniersPubliesCommentes(PageRequest.of(0, nombre)).stream()
                .map(a -> AvisVue.de(a, a.getDateDepot().atZone(zone).toLocalDate()))
                .toList();
    }

    // --- dépôt par le membre -----------------------------------------------------------

    /**
     * Indique si le membre peut encore déposer un avis sur cette intervention. Sert a
     * n'afficher le lien que lorsqu'il mènera quelque part : le contrôle réel reste
     * fait au dépôt, un bouton absent n'étant pas une sécurité.
     */
    @PreAuthorize("isAuthenticated()")
    public boolean peutDeposer(String email, UUID referenceIntervention) {
        Intervention intervention = interventions.findByReference(referenceIntervention)
                .orElse(null);
        return intervention != null
                && appartientA(intervention, email)
                && intervention.getStatut() == StatutIntervention.TERMINEE
                && !avis.existsByIntervention(intervention);
    }

    /**
     * Charge l'intervention notable du membre, en refusant tout ce qui ne l'est pas.
     *
     * @throws RessourceIntrouvableException référence inconnue ou intervention d'autrui
     * @throws RegleMetierException          travaux non termines, ou avis déjà depose
     */
    @PreAuthorize("isAuthenticated()")
    public Intervention interventionNotable(String email, UUID referenceIntervention) {
        Intervention intervention = interventions.findByReference(referenceIntervention)
                .orElseThrow(() -> new RessourceIntrouvableException(
                        "Intervention", referenceIntervention));
        if (!appartientA(intervention, email)) {
            throw new RessourceIntrouvableException("Intervention", referenceIntervention);
        }
        if (intervention.getStatut() != StatutIntervention.TERMINEE) {
            throw new RegleMetierException(
                    "Un avis ne peut être déposé que sur une intervention terminée.");
        }
        if (avis.existsByIntervention(intervention)) {
            throw new RegleMetierException("Vous avez déjà déposé un avis sur cette intervention.");
        }
        return intervention;
    }

    /**
     * Depose l'avis du membre sur son intervention terminée.
     *
     * <p>Le garage est prévenu par une notification in-app : un avis appelle une
     * reaction, et sans signalement il ne serait découvert qu'au hasard d'une
     * consultation. La notification part <b>dans la même transaction</b>, contrairement
     * aux notifications d'événement : il n'y a pas d'événement ici, le dépôt est
     * l'action elle-même, et un échec doit annuler l'ensemble plutôt que laisser un
     * avis silencieux.</p>
     */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public Avis deposer(String email, UUID referenceIntervention, short note, String commentaire) {
        Utilisateur membre = membre(email);
        Intervention intervention = interventionNotable(email, referenceIntervention);

        // La langue de l'interface au dépôt est celle dans laquelle le membre vient d'écrire.
        Avis depose = avis.save(new Avis(membre, intervention, note, commentaire,
                LanguesSupportees.deLEcran().getLanguage(), horloge.instant()));
        prevenirLeGarage(intervention.getNumero(), intervention.getReference());
        return depose;
    }

    // --- helpers privées ---------------------------------------------------------------

    /**
     * Le titulaire est celui que désigne {@link Intervention#titulaire()}, pour les trois
     * origines : rendez-vous, commande de prestations et entrée directe. Le courriel de
     * clôture invite ce même titulaire à noter les travaux, l'avis lui est donc ouvert
     * quelle que soit l'origine. Sans titulaire (véhicule d'un compte anonymisé),
     * personne ne peut noter.
     */
    private boolean appartientA(Intervention intervention, String email) {
        Utilisateur titulaire = intervention.titulaire();
        return titulaire != null && titulaire.getEmail().equals(email);
    }

    private Utilisateur membre(String email) {
        return membres.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
    }

    /**
     * Notifie chaque administrateur actif. Aucun destinataire n'est une situation
     * normale en démonstration (base sans administrateur) : on journalise sans lever,
     * un avis depose ne doit pas échouer faute de lecteur.
     */
    private void prevenirLeGarage(String numeroIntervention, UUID referenceIntervention) {
        List<Utilisateur> administrateurs = membres.findByTypeUtilisateurAndStatut(
                TypeUtilisateur.ADMINISTRATEUR, StatutUtilisateur.ACTIF);
        if (administrateurs.isEmpty()) {
            log.warn("Avis depose sur l intervention {} : aucun administrateur actif a prevenir.",
                    numeroIntervention);
            return;
        }
        administrateurs.forEach(administrateur -> notifications.deposer(
                administrateur, TypeNotification.AVIS_DEPOSE,
                CibleNotification.intervention(referenceIntervention), numeroIntervention));
    }
}
