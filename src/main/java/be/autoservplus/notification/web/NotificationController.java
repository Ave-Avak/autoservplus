package be.autoservplus.notification.web;

import be.autoservplus.notification.service.NotificationService;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Écran « Mes notifications » (BL-6).
 *
 * <p>La protection d'URL de {@code SecuriteConfig} exige déjà une authentification
 * ({@code anyRequest().authenticated()}). {@link NotificationService} redouble par
 * {@code @PreAuthorize} en défense en profondeur, et porte le contrôle de propriété.
 * L'identité vient du contexte de sécurité, jamais d'un paramètre de requête.</p>
 *
 * <p>POST-redirect-flash sur les deux actions : un rafraîchissement après marquage ne
 * doit pas rejouer la requête. Aucun {@code try/catch} :
 * {@code RessourceIntrouvableException} porte {@code @ResponseStatus(NOT_FOUND)}, donc
 * un identifiant inconnu ou une notification d'autrui produit un 404 sans code
 * supplémentaire.</p>
 */
@Controller
@RequestMapping("/mes-notifications")
public class NotificationController {

    private static final String LISTE = "redirect:/mes-notifications";

    private final NotificationService notifications;
    private final MessageSource messages;

    public NotificationController(NotificationService notifications, MessageSource messages) {
        this.notifications = notifications;
        this.messages = messages;
    }

    @GetMapping
    public String liste(@AuthenticationPrincipal UserDetails membre,
                        @RequestParam(defaultValue = "1") int page,
                        Model modele) {
        var resultats = notifications.mesNotifications(membre.getUsername(), page - 1);
        modele.addAttribute("titre", msg("notifications.titre"));
        modele.addAttribute("notifications", resultats.getContent());
        modele.addAttribute("resultats", resultats);
        return "notification/notifications";
    }

    /**
     * Ouvre la page de l'objet de la notification, qui est alors lue. Un GET et non un POST :
     * le titre de la notification est un lien, que le lecteur peut ouvrir dans un nouvel
     * onglet. Le seul effet, marquer la notification lue, est sans conséquence et ne se
     * produit qu'une fois. Sans objet, le lecteur revient à sa liste.
     */
    @GetMapping("/{id}/ouvrir")
    public String ouvrir(@AuthenticationPrincipal UserDetails membre, @PathVariable Long id) {
        return notifications.ouvrir(membre.getUsername(), id)
                .map(chemin -> "redirect:" + chemin)
                .orElse(LISTE);
    }

    @PostMapping("/{id}/lue")
    public String marquerLue(@AuthenticationPrincipal UserDetails membre,
                             @PathVariable Long id,
                             RedirectAttributes redirection) {
        notifications.marquerLue(membre.getUsername(), id);
        redirection.addFlashAttribute("message", msg("notifications.marquee"));
        return LISTE;
    }

    @PostMapping("/tout-lu")
    public String marquerToutesLues(@AuthenticationPrincipal UserDetails membre,
                                    RedirectAttributes redirection) {
        notifications.marquerToutesLues(membre.getUsername());
        redirection.addFlashAttribute("message", msg("notifications.toutes-marquees"));
        return LISTE;
    }

    private String msg(String cle) {
        return messages.getMessage(cle, null, LocaleContextHolder.getLocale());
    }
}
