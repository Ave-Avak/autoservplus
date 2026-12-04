package be.autoservplus.avis.service;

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
 * Depot et consultation des avis (BL-4), cote membre et cote public.
 *
 * <p><b>Trois conditions au depot</b>, toutes verifiees avant la premiere ecriture :
 * l intervention appartient au demandeur, elle est TERMINEE, et elle n a pas deja son
 * avis. La derniere est doublee par {@code uq_avis_intervention} en base. Le controle
 * applicatif donne un message utile, l index empeche la course entre deux onglets.</p>
 *
 * <p><b>L intervention d autrui remonte en {@link RessourceIntrouvableException}</b>,
 * donc 404 et non 403 : repondre « interdit » confirmerait que la reference existe.</p>
 *
 * <p><b>La consultation publique n est pas gardee</b> : la fiche prestation est
 * accessible sans compte ({@code /services/**} est en {@code permitAll}), et ses avis
 * en font partie. Seules les methodes qui engagent un membre portent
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

    /** Note moyenne et volume d avis publies d une prestation. */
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

    /** Avis publies d une prestation, du plus recent au plus ancien. */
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

    // --- depot par le membre -----------------------------------------------------------

    /**
     * Indique si le membre peut encore deposer un avis sur cette intervention. Sert a
     * n afficher le lien que lorsqu il menera quelque part : le controle reel reste
     * fait au depot, un bouton absent n etant pas une securite.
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
     * Charge l intervention notable du membre, en refusant tout ce qui ne l est pas.
     *
     * @throws RessourceIntrouvableException reference inconnue ou intervention d autrui
     * @throws RegleMetierException          travaux non termines, ou avis deja depose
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
     * Depose l avis du membre sur son intervention terminee.
     *
     * <p>Le garage est prevenu par une notification in-app (BL-6) : un avis appelle une
     * reaction, et sans signalement il ne serait decouvert qu au hasard d une
     * consultation. La notification part <b>dans la meme transaction</b>, contrairement
     * aux notifications d evenement : il n y a pas d evenement ici, le depot est
     * l action elle-meme, et un echec doit annuler l ensemble plutot que laisser un
     * avis silencieux.</p>
     */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public Avis deposer(String email, UUID referenceIntervention, short note, String commentaire) {
        Utilisateur membre = membre(email);
        Intervention intervention = interventionNotable(email, referenceIntervention);

        Avis depose = avis.save(
                new Avis(membre, intervention, note, commentaire, horloge.instant()));
        prevenirLeGarage(intervention.getNumero(), intervention.getReference());
        return depose;
    }

    // --- helpers privees ---------------------------------------------------------------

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
     * Notifie chaque administrateur actif. Aucun destinataire n est une situation
     * normale en demonstration (base sans administrateur) : on journalise sans lever,
     * un avis depose ne doit pas echouer faute de lecteur.
     */
    private void prevenirLeGarage(String numeroIntervention, java.util.UUID referenceIntervention) {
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
