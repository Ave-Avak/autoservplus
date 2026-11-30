package be.autoservplus.reservation.web;

import be.autoservplus.reservation.service.AbonnementAgendaService;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.charset.StandardCharsets;

/**
 * Abonnement à l'agenda des rendez-vous (F38) : l'adresse lue par le calendrier, et sa
 * gestion par le membre.
 *
 * <p>L'adresse créée est rendue dans la réponse au formulaire, sans redirection. Une
 * redirection l'aurait fait passer par un attribut flash, donc par la session, alors que
 * le jeton ne doit exister nulle part côté serveur. Recharger la page renvoie le
 * formulaire et crée une autre adresse, qui révoque la précédente : sans dommage.</p>
 */
@Controller
public class AbonnementAgendaController {

    static final String PAGE = "/mes-rendez-vous/abonnement";

    private final AbonnementAgendaService abonnements;
    private final MessageSource messages;

    public AbonnementAgendaController(AbonnementAgendaService abonnements, MessageSource messages) {
        this.abonnements = abonnements;
        this.messages = messages;
    }

    /**
     * Calendrier de l'abonnement, sans session : le jeton du chemin tient lieu
     * d'authentification. 404 pour tout jeton qui ne mène pas à un abonnement actif.
     *
     * <p>{@code no-store} parce que le contenu est personnel et que l'adresse peut passer
     * par un relais. {@code X-Robots-Tag} pour qu'une adresse publiée par mégarde ne soit
     * pas indexée.</p>
     */
    @GetMapping(value = "/agenda/{jeton}.ics", produces = "text/calendar;charset=UTF-8")
    public ResponseEntity<byte[]> calendrier(@PathVariable String jeton) {
        byte[] corps = abonnements.calendrier(jeton).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Robots-Tag", "noindex, nofollow")
                .body(corps);
    }

    @GetMapping(PAGE)
    public String afficher(@AuthenticationPrincipal UserDetails membre, Model modele) {
        modele.addAttribute("abonnement", abonnements.actif(membre.getUsername()).orElse(null));
        return "reservation/abonnement-agenda";
    }

    @PostMapping(PAGE)
    public String creer(@AuthenticationPrincipal UserDetails membre, Model modele) {
        modele.addAttribute("adresse", abonnements.creer(membre.getUsername()));
        modele.addAttribute("abonnement", abonnements.actif(membre.getUsername()).orElse(null));
        return "reservation/abonnement-agenda";
    }

    @PostMapping(PAGE + "/revoquer")
    public String revoquer(@AuthenticationPrincipal UserDetails membre, RedirectAttributes redirection) {
        if (abonnements.revoquer(membre.getUsername())) {
            redirection.addFlashAttribute("message", messages.getMessage("rdv.abonnement.revoque", null,
                    LocaleContextHolder.getLocale()));
        }
        return "redirect:" + PAGE;
    }
}
