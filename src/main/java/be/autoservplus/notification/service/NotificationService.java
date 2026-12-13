package be.autoservplus.notification.service;

import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.web.NumeroPage;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.notification.domain.CibleNotification;
import be.autoservplus.notification.domain.Notification;
import be.autoservplus.notification.domain.StatutNotification;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.notification.repository.NotificationRepository;
import be.autoservplus.notification.service.dto.NotificationVue;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Notifications in-app du membre (BL-6) : dépôt par les événements métier, lecture et
 * marquage par le titulaire.
 *
 * <p><b>Pas de {@code @PreAuthorize} de classe, contrairement au reste du projet.</b>
 * {@link #deposer} est appelé par {@code NotificationEvenementListener} <b>après
 * commit</b>, dans une transaction neuve ou aucun contexte de sécurité n'est établi :
 * une transition de rendez-vous décidée par l'administrateur produit une notification
 * destinée au membre, et l'événement se rejoue hors requête (tâche planifiée, webhook
 * du prestataire de paiement). Une garde de classe y lèverait
 * {@code AuthenticationCredentialsNotFoundException} et ferait perdre la notification.
 * Les quatre méthodes exposées au membre portent donc leur garde individuellement,
 * comme le fait déjà {@code InterventionService} pour sa vue membre.</p>
 *
 * <p><b>Ownership.</b> Toutes les lectures et le marquage passent par le couple
 * (identifiant, membre) : la table {@code notification} n'a pas de référence UUID, son
 * identifiant est un entier séquentiel devinable. Une notification d'autrui remonte en
 * {@link RessourceIntrouvableException}, donc 404 et non 403 : même code qu'un
 * identifiant inconnu, pour ne pas confirmer l'existence de la ligne.</p>
 *
 * <p><b>Rendu à la lecture.</b> Le texte est résolu ici, dans la locale courante du
 * lecteur, depuis {@link TypeNotification} et l'argument conservé. Même patron que
 * {@code CatalogueTraitements}, qui résout déjà ses libellés en couche service.</p>
 */
@Service
@Transactional(readOnly = true)
public class NotificationService {

    private final NotificationRepository notifications;
    private final UtilisateurRepository membres;
    private final ParametreAtelierRepository parametres;
    private final MessageSource messages;
    private final Clock horloge;

    public NotificationService(NotificationRepository notifications,
                               UtilisateurRepository membres,
                               ParametreAtelierRepository parametres,
                               MessageSource messages,
                               Clock horloge) {
        this.notifications = notifications;
        this.membres = membres;
        this.parametres = parametres;
        this.messages = messages;
        this.horloge = horloge;
    }

    // --- dépôt (appele hors contexte de sécurité, après commit) -----------------------

    /**
     * Dépose une notification applicative pour un membre.
     *
     * <p>Sans garde de sécurité : voir le Javadoc de classe. L'appelant est un listener
     * {@code AFTER_COMMIT}, jamais un contrôleur.</p>
     *
     * @param argument numéro métier affiche au membre. Jamais de donnée sensible
     */
    @Transactional
    public void deposer(Utilisateur membre, TypeNotification type, String argument) {
        deposer(membre, type, null, argument);
    }

    /**
     * Dépose une notification qui mène à son objet.
     *
     * @param cible   objet dont elle parle, nul s'il n'y a rien à ouvrir
     * @param valeurs valeurs du texte, une à trois, dans l'ordre des arguments du message
     */
    @Transactional
    public void deposer(Utilisateur membre, TypeNotification type, CibleNotification cible, String... valeurs) {
        String traceFr = messages.getMessage(type.cleTitre(), null, Locale.FRENCH);
        notifications.save(new Notification(membre, type, traceFr, cible, List.of(valeurs), horloge.instant()));
    }

    /**
     * Dépose la notification chez chaque administrateur actif, et rend leur nombre.
     * Aucun administrateur actif n'est pas une erreur : une base de démonstration peut
     * n'en porter aucun, et l'événement qui notifie ne doit pas échouer faute de lecteur.
     */
    @Transactional
    public int deposerAuxAdministrateurs(TypeNotification type, String argument) {
        return deposerAuxAdministrateurs(type, null, argument);
    }

    /** Même dépôt chez chaque administrateur actif, avec l'objet de la notification. */
    @Transactional
    public int deposerAuxAdministrateurs(TypeNotification type, CibleNotification cible, String... valeurs) {
        List<Utilisateur> administrateurs = membres.findByTypeUtilisateurAndStatut(
                TypeUtilisateur.ADMINISTRATEUR, StatutUtilisateur.ACTIF);
        administrateurs.forEach(administrateur -> deposer(administrateur, type, cible, valeurs));
        return administrateurs.size();
    }

    // --- lecture et marquage par le titulaire -----------------------------------------

    /** Notifications par page dans l'espace membre. */
    public static final int TAILLE_PAGE = 20;

    /**
     * Notifications du membre connecte, par page, la plus récente d'abord.
     *
     * @param page numéro de page à partir de zéro, borné
     */
    @PreAuthorize("isAuthenticated()")
    public Page<NotificationVue> mesNotifications(String email, int page) {
        Utilisateur membre = membre(email);
        Locale langue = LocaleContextHolder.getLocale();
        ZoneId zone = parametres.courants().zone();
        return notifications.findByMembreOrderByDateEnvoiDescIdDesc(membre,
                        PageRequest.of(NumeroPage.borne(page, TAILLE_PAGE), TAILLE_PAGE))
                .map(notification -> vue(notification, membre.getTypeUtilisateur(), langue, zone));
    }

    /** Compteur affiché dans la navigation. */
    @PreAuthorize("isAuthenticated()")
    public long nombreNonLues(String email) {
        return membres.findByEmail(email)
                .map(membre -> notifications.countByMembreAndStatut(membre, StatutNotification.NON_LUE))
                .orElse(0L);
    }

    /**
     * Marque une notification du membre comme lue.
     *
     * @throws RessourceIntrouvableException identifiant inconnu, ou notification d'autrui
     */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public void marquerLue(String email, Long id) {
        Notification notification = notifications.findByIdAndMembre(id, membre(email))
                .orElseThrow(() -> new RessourceIntrouvableException("Notification", id));
        notification.marquerLue(horloge.instant());
    }

    /**
     * Ouvre une notification : elle est marquée lue, et l'adresse de la page de son objet est
     * rendue. Vide pour une notification sans objet, que la liste garde sans lien. L'adresse
     * se construit ici, d'après le type de l'objet et le lecteur, jamais depuis une valeur
     * stockée. La page ouverte garde son propre contrôle d'accès.
     *
     * @throws RessourceIntrouvableException identifiant inconnu, ou notification d'autrui
     */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public Optional<String> ouvrir(String email, Long id) {
        Utilisateur lecteur = membre(email);
        Notification notification = notifications.findByIdAndMembre(id, lecteur)
                .orElseThrow(() -> new RessourceIntrouvableException("Notification", id));
        notification.marquerLue(horloge.instant());
        return notification.cible()
                .map(cible -> cible.chemin(lecteur.getTypeUtilisateur() != TypeUtilisateur.MEMBRE));
    }

    /**
     * Le lecteur vient d'ouvrir l'objet : ses notifications non lues qui y mènent passent à
     * lues, comme s'il les avait ouvertes. Sans cela, la cloche annonçait encore un message
     * que le fil ouvert venait de montrer.
     */
    @Transactional
    public void marquerLuesCellesDe(String email, CibleNotification cible) {
        var maintenant = horloge.instant();
        notifications.findByMembreAndStatutAndCibleTypeAndCibleReference(membre(email), StatutNotification.NON_LUE,
                        cible.objet(), cible.reference())
                .forEach(notification -> notification.marquerLue(maintenant));
    }

    /** Marque toutes les notifications non lues du membre comme lues. */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public void marquerToutesLues(String email) {
        var maintenant = horloge.instant();
        notifications.findByMembreAndStatut(membre(email), StatutNotification.NON_LUE)
                .forEach(notification -> notification.marquerLue(maintenant));
    }

    // --- helpers privées ---------------------------------------------------------------

    private Utilisateur membre(String email) {
        return membres.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
    }

    private NotificationVue vue(Notification notification, TypeUtilisateur lecteur, Locale langue,
                                ZoneId zone) {
        TypeNotification type = notification.getType();
        return new NotificationVue(
                notification.getId(),
                messages.getMessage(type.cleTitre(), null, langue),
                messages.getMessage(type.cleCorps(lecteur), valeursAffichees(notification, langue), langue),
                !notification.estNonLue(),
                LocalDateTime.ofInstant(notification.getDateEnvoi(), zone),
                notification.cible().isPresent());
    }

    private static final Pattern DATE_ISO = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    /**
     * Une date se garde au format ISO et s'écrit à la lecture dans la langue du lecteur, comme
     * le texte : écrite au dépôt, elle resterait dans la langue de l'événement. Même forme que
     * le détail de la commande. Aucun numéro métier n'a cette forme.
     */
    private static Object[] valeursAffichees(Notification notification, Locale langue) {
        DateTimeFormatter jour = DateTimeFormatter.ofPattern("d MMMM yyyy", langue);
        return notification.valeurs().stream()
                .map(valeur -> DATE_ISO.matcher(valeur).matches() ? LocalDate.parse(valeur).format(jour) : valeur)
                .toArray();
    }
}
