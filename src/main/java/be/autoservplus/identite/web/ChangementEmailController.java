package be.autoservplus.identite.web;

import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.identite.service.ChangementEmailRefuseException;
import be.autoservplus.identite.service.ChangementEmailService;
import be.autoservplus.identite.web.dto.ChangementEmailForm;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Changement d'adresse de courriel, en deux temps (CdC 5.2.2).
 *
 * <p>La demande est authentifiée, la confirmation ne l'est pas : le lien arrive dans
 * la NOUVELLE boîte, souvent ouverte dans un autre navigateur, et exiger une session
 * y renverrait vers un formulaire de connexion portant l'ancienne adresse. Le jeton
 * porte à lui seul l'autorisation, comme pour l'activation de compte.</p>
 */
@Controller
public class ChangementEmailController {

    /** Message unique des liens reçus par courriel refusés, quel que soit le motif. */
    private static final String CLE_LIEN_INVALIDE = "lien-courriel.invalide";

    private final ChangementEmailService service;
    private final MessageSource messages;

    public ChangementEmailController(ChangementEmailService service, MessageSource messages) {
        this.service = service;
        this.messages = messages;
    }

    @GetMapping("/mon-profil/adresse")
    public String formulaire(@AuthenticationPrincipal UserDetails membre, Model modele) {
        modele.addAttribute("formulaire", new ChangementEmailForm());
        modele.addAttribute("email", membre.getUsername());
        return "identite/changement-email";
    }

    @PostMapping("/mon-profil/adresse")
    public String demander(@AuthenticationPrincipal UserDetails membre,
                           @Valid @ModelAttribute("formulaire") ChangementEmailForm formulaire,
                           BindingResult erreurs,
                           HttpServletRequest requete,
                           Model modele,
                           RedirectAttributes redirection) {

        if (!erreurs.hasErrors()) {
            try {
                service.demander(membre.getUsername(), formulaire.getNouvelleAdresse(),
                        formulaire.getMotDePasse(), requete.getRemoteAddr());
            } catch (ChangementEmailRefuseException refus) {
                erreurs.reject(refus.getCleMessage(), traduire(refus));
            }
        }

        if (erreurs.hasErrors()) {
            modele.addAttribute("email", membre.getUsername());
            return "identite/changement-email";
        }

        // Message NEUTRE, et volontairement le même que l'adresse visée soit libre ou
        // déjà prise : le distinguer ferait de ce formulaire un oracle d'existence de
        // compte, que le service s'emploie précisément à taire.
        redirection.addFlashAttribute("demandeEnregistree", true);
        return "redirect:/mon-profil";
    }

    /**
     * Applique le changement puis <b>coupe la session</b>.
     *
     * <p>Le nom d'utilisateur EST l'adresse de courriel : après la bascule, le
     * principal en session désigne une adresse que plus aucune ligne ne porte. Le
     * laisser vivre donnerait une session dont l'identité ne se résout plus : mieux
     * vaut une reconnexion explicite, qui a le mérite de prouver que le membre connaît
     * toujours son mot de passe. Même geste qu'à la suppression de compte (F23).</p>
     */
    @GetMapping("/changement-adresse/confirmation")
    public String confirmer(@RequestParam("jeton") String jeton,
                            HttpServletRequest requete, HttpServletResponse reponse,
                            Model modele) {
        try {
            service.confirmer(jeton);
        } catch (RessourceIntrouvableException | ChangementEmailRefuseException refus) {
            return lienInutilisable(modele, reponse);
        }

        Authentication session = SecurityContextHolder.getContext().getAuthentication();
        if (session != null) {
            new SecurityContextLogoutHandler().logout(requete, reponse, session);
        }
        modele.addAttribute("echec", null);
        return "identite/changement-email-resultat";
    }

    /**
     * Lien inconnu, expiré ou devenu inutilisable : la page du résultat, en 404, avec un
     * seul message, comme les trois autres liens reçus par courriel. Un statut ou un
     * message par cas dirait qu'un jeton a existé. Le motif exact reste aux journaux.
     */
    private String lienInutilisable(Model modele, HttpServletResponse reponse) {
        reponse.setStatus(HttpServletResponse.SC_NOT_FOUND);
        modele.addAttribute("echec", messages.getMessage(CLE_LIEN_INVALIDE, null, LocaleContextHolder.getLocale()));
        return "identite/changement-email-resultat";
    }

    private String traduire(ChangementEmailRefuseException refus) {
        return messages.getMessage(refus.getCleMessage(), null, LocaleContextHolder.getLocale());
    }
}
