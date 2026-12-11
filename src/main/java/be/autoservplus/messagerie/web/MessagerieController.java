package be.autoservplus.messagerie.web;

import be.autoservplus.common.debit.Plafonne;
import be.autoservplus.common.web.Rafraichissement;
import be.autoservplus.messagerie.service.MessagerieService;
import be.autoservplus.messagerie.web.dto.FormulaireFil;
import be.autoservplus.messagerie.web.dto.FormulaireReponse;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * Messagerie cote membre (BL-5), sous {@code /mes-messages}.
 *
 * <p>La protection d URL exige l authentification. {@link MessagerieService} redouble
 * par {@code @PreAuthorize} de classe et porte le controle de propriete. L identite
 * vient du contexte de securite, jamais de l URL.</p>
 *
 * <p>POST-redirect-flash sur les deux ecritures. Aucun {@code try/catch} :
 * {@code RessourceIntrouvableException} porte {@code @ResponseStatus(NOT_FOUND)}, un
 * fil inconnu ou d autrui produit donc un 404 sans code supplementaire.</p>
 */
@Controller
@RequestMapping("/mes-messages")
public class MessagerieController {

    private final MessagerieService messagerie;
    private final MessageSource messages;
    private final Clock horloge;

    public MessagerieController(MessagerieService messagerie, MessageSource messages, Clock horloge) {
        this.messagerie = messagerie;
        this.messages = messages;
        this.horloge = horloge;
    }

    @GetMapping
    public String liste(@AuthenticationPrincipal UserDetails membre,
                        @RequestParam(defaultValue = "1") int page,
                        Model modele) {
        var resultats = messagerie.mesFils(membre.getUsername(), page - 1);
        modele.addAttribute("titre", msg("messagerie.titre"));
        modele.addAttribute("fils", resultats.getContent());
        modele.addAttribute("resultats", resultats);
        return "messagerie/fils";
    }

    /**
     * Nouveau fil. Avec un rendez-vous : le fil qui en parle déjà s'ouvre, sinon le sujet est
     * prérempli avec le rendez-vous et le véhicule, que le membre n'a pas à réécrire.
     */
    @GetMapping("/nouveau")
    public String formulaire(@AuthenticationPrincipal UserDetails membre,
                             @ModelAttribute("formulaire") FormulaireFil formulaire, Model modele) {
        if (formulaire.getRendezVous() != null) {
            var rdv = messagerie.rendezVousDuFil(membre.getUsername(), formulaire.getRendezVous());
            if (rdv.fil() != null) {
                return "redirect:/mes-messages/" + rdv.fil();
            }
            if (formulaire.getSujet() == null || formulaire.getSujet().isBlank()) {
                formulaire.setSujet(msg("messagerie.sujet.rendez-vous", rdv.numero(),
                        rdv.debut().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")), rdv.vehicule()));
            }
        }
        modele.addAttribute("titre", msg("messagerie.nouveau.titre"));
        return "messagerie/nouveau";
    }

    @Plafonne("message-membre")
    @PostMapping("/nouveau")
    public String ouvrir(@AuthenticationPrincipal UserDetails membre,
                         @Valid @ModelAttribute("formulaire") FormulaireFil formulaire,
                         BindingResult resultat,
                         Model modele,
                         RedirectAttributes redirection) {
        if (resultat.hasErrors()) {
            modele.addAttribute("titre", msg("messagerie.nouveau.titre"));
            return "messagerie/nouveau";
        }
        UUID reference = formulaire.getRendezVous() != null
                ? messagerie.ouvrirPourLeRendezVous(membre.getUsername(), formulaire.getRendezVous(),
                        formulaire.getSujet(), formulaire.getCorps())
                : messagerie.ouvrir(membre.getUsername(), formulaire.getSujet(),
                        formulaire.getCorps(), formulaire.getIntervention());
        redirection.addFlashAttribute("message", msg("messagerie.envoye"));
        return "redirect:/mes-messages/" + reference;
    }

    @GetMapping("/{reference}")
    public String fil(@AuthenticationPrincipal UserDetails membre,
                      @PathVariable UUID reference,
                      @ModelAttribute("formulaire") FormulaireReponse formulaire,
                      Model modele) {
        var vue = messagerie.lire(membre.getUsername(), reference);
        modele.addAttribute("titre", vue.sujet());
        modele.addAttribute("fil", vue);
        return "messagerie/fil";
    }

    /**
     * Messages arrivés depuis le dernier affiché, rendus à la suite du fil ouvert. 204 quand
     * il n'y a rien de neuf, {@link Rafraichissement#ARRET} quinze minutes après l'affichage.
     * Un fil d'autrui répond 404 avant que le curseur ne serve.
     */
    @GetMapping("/{reference}/messages")
    public String suite(@AuthenticationPrincipal UserDetails membre,
                        @PathVariable UUID reference,
                        @RequestParam long apres,
                        @RequestParam(required = false) Long depuis,
                        Model modele,
                        HttpServletResponse reponse) {
        if (Rafraichissement.expire(depuis, horloge.instant())) {
            reponse.setStatus(Rafraichissement.ARRET);
            return null;
        }
        var vue = messagerie.suite(membre.getUsername(), reference, apres);
        if (vue.messages().isEmpty()) {
            reponse.setStatus(HttpServletResponse.SC_NO_CONTENT);
            return null;
        }
        modele.addAttribute("fil", vue);
        if (depuis != null) {
            modele.addAttribute("instantPage", depuis);
        }
        return "messagerie/fil :: suite";
    }

    /**
     * Compteur des fils non lus de l'en-tête, interrogé toutes les 30 secondes. 204 quand il
     * n'a pas changé : la page garde le sien sans rien recevoir.
     */
    @GetMapping("/compteur")
    public String compteur(@AuthenticationPrincipal UserDetails membre,
                           @RequestParam(required = false) Long actuel,
                           @RequestParam(required = false) Long depuis,
                           Model modele,
                           HttpServletResponse reponse) {
        if (Rafraichissement.expire(depuis, horloge.instant())) {
            reponse.setStatus(Rafraichissement.ARRET);
            return null;
        }
        long nombre = messagerie.nombreFilsNonLus(membre.getUsername());
        if (actuel != null && actuel == nombre) {
            reponse.setStatus(HttpServletResponse.SC_NO_CONTENT);
            return null;
        }
        modele.addAttribute("nombreFilsNonLus", nombre);
        if (depuis != null) {
            modele.addAttribute("instantPage", depuis);
        }
        return "fragments/site :: compteurMessages";
    }

    @Plafonne("message-membre")
    @PostMapping("/{reference}")
    public String repondre(@AuthenticationPrincipal UserDetails membre,
                           @PathVariable UUID reference,
                           @Valid @ModelAttribute("formulaire") FormulaireReponse formulaire,
                           BindingResult resultat,
                           Model modele,
                           RedirectAttributes redirection) {
        if (resultat.hasErrors()) {
            var vue = messagerie.lire(membre.getUsername(), reference);
            modele.addAttribute("titre", vue.sujet());
            modele.addAttribute("fil", vue);
            return "messagerie/fil";
        }
        try {
            messagerie.repondre(membre.getUsername(), reference, formulaire.getCorps());
        } catch (IllegalStateException e) {
            // Fil cloture entre l'affichage et l'envoi : cas metier, pas une panne.
            redirection.addFlashAttribute("erreur", msg("messagerie.cloture.refus"));
            return "redirect:/mes-messages/" + reference;
        }
        redirection.addFlashAttribute("message", msg("messagerie.envoye"));
        return "redirect:/mes-messages/" + reference;
    }

    private String msg(String cle) {
        return messages.getMessage(cle, null, LocaleContextHolder.getLocale());
    }

    private String msg(String cle, Object... arguments) {
        return messages.getMessage(cle, arguments, LocaleContextHolder.getLocale());
    }
}
