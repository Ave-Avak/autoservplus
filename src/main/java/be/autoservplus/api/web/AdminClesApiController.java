package be.autoservplus.api.web;

import be.autoservplus.api.domain.PorteeClefApi;
import be.autoservplus.api.service.ClefsApiService;
import be.autoservplus.api.service.dto.ClefCreee;
import be.autoservplus.api.web.dto.ClefApiForm;
import jakarta.validation.Valid;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * Clés d'API sous /admin/cles-api (D1, Q-S-8), réservé à ADMINISTRATEUR par le matcher
 * {@code /admin/**}.
 *
 * <p>La clé créée est rendue dans la réponse même du POST, sans redirection. Un attribut
 * de redirection passerait par la session HTTP, et la clé y resterait jusqu'à la requête
 * suivante. Contrepartie assumée : recharger la page propose de renvoyer le formulaire,
 * ce qui créerait une seconde clé, visible et révocable dans la liste.</p>
 */
@Controller
@RequestMapping("/admin/cles-api")
public class AdminClesApiController {

    private static final String LISTE = "redirect:/admin/cles-api";
    private static final String FORMULAIRE = "admin/cle-api-nouvelle";

    private final ClefsApiService service;
    private final MessageSource messages;

    public AdminClesApiController(ClefsApiService service, MessageSource messages) {
        this.service = service;
        this.messages = messages;
    }

    @GetMapping
    public String liste(Model modele) {
        modele.addAttribute("clefs", service.clefs());
        return "admin/cles-api";
    }

    @GetMapping("/nouvelle")
    public String afficherCreation(Model modele) {
        ClefApiForm formulaire = new ClefApiForm();
        formulaire.setEcriture(true);
        modele.addAttribute("formulaire", formulaire);
        return FORMULAIRE;
    }

    @PostMapping
    public String creer(@Valid @ModelAttribute("formulaire") ClefApiForm formulaire,
                        BindingResult erreurs,
                        Model modele) {
        if (erreurs.hasErrors()) {
            return FORMULAIRE;
        }
        ClefCreee creee = service.creer(formulaire.getLibelle(), portees(formulaire));
        modele.addAttribute("creee", creee);
        return "admin/cle-api-creee";
    }

    @GetMapping("/{reference}/revoquer")
    public String afficherRevocation(@PathVariable UUID reference, Model modele) {
        modele.addAttribute("clef", service.clef(reference));
        return "admin/cle-api-revoquer";
    }

    @PostMapping("/{reference}/revoquer")
    public String revoquer(@PathVariable UUID reference, RedirectAttributes redirection) {
        String libelle = service.revoquer(reference).libelle();
        redirection.addFlashAttribute("message", msg("admin.cles-api.message.revoquee", libelle));
        return LISTE;
    }

    private static Set<PorteeClefApi> portees(ClefApiForm formulaire) {
        Set<PorteeClefApi> portees = EnumSet.noneOf(PorteeClefApi.class);
        if (formulaire.isEcriture()) {
            portees.add(PorteeClefApi.ECRITURE);
        }
        if (formulaire.isSuppression()) {
            portees.add(PorteeClefApi.SUPPRESSION);
        }
        return portees;
    }

    private String msg(String cle, Object... arguments) {
        return messages.getMessage(cle, arguments, LocaleContextHolder.getLocale());
    }
}
