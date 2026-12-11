package be.autoservplus.intervention.web;

import be.autoservplus.avis.service.AvisService;
import be.autoservplus.common.exception.ConflitConcurrenceException;
import be.autoservplus.common.web.Rafraichissement;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.service.InterventionService;
import be.autoservplus.intervention.web.dto.DemandeValidationVue;
import be.autoservplus.intervention.web.dto.InterventionVueMembre;
import jakarta.servlet.http.HttpServletResponse;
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

import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Suivi de l'intervention par le membre propriétaire, sous /mes-interventions.
 *
 * <p>La page complète est rendue par {@link #suivi}. Le fragment de statut,
 * rafraîchi par polling HTMX toutes les 10 secondes, est rendu par
 * {@link #blocStatut} : même méthode de chargement, même service,
 * même contrôle d'ownership.</p>
 */
@Controller
@RequestMapping("/mes-interventions")
public class InterventionController {

    private final InterventionService service;
    private final AvisService avis;
    private final MessageSource messages;
    private final Clock horloge;

    public InterventionController(InterventionService service, AvisService avis, MessageSource messages,
                                  Clock horloge) {
        this.service = service;
        this.avis = avis;
        this.messages = messages;
        this.horloge = horloge;
    }

    @GetMapping("/{reference}")
    public String suivi(@AuthenticationPrincipal UserDetails membre,
                        @PathVariable UUID reference,
                        @RequestParam(required = false) String depuis,
                        Model modele) {
        // Une seule valeur reconnue, jamais une adresse : le lien de retour ne suit pas un
        // paramètre libre.
        modele.addAttribute("retourDocuments", "documents".equals(depuis));
        InterventionVueMembre vue = service.interventionDuMembre(reference, membre.getUsername());
        // BL-4 : le lien de dépôt n'apparaît que si le dépôt aboutirait, travaux
        // terminés et aucun avis déjà déposé. Le contrôle réel reste fait au dépôt,
        // un lien absent n'étant pas une sécurité.
        modele.addAttribute("peutDeposerAvis", avis.peutDeposer(membre.getUsername(), reference));
        modele.addAttribute("intervention", vue);
        // Facture d'atelier, son statut et son PDF au suivi (Q-H-48).
        modele.addAttribute("facture",
                service.factureAtelierDuMembre(reference, membre.getUsername()).orElse(null));
        modele.addAttribute("documentDeCloture",
                service.documentDeClotureDuMembre(reference, membre.getUsername()));
        return "intervention/suivi";
    }

    /**
     * Fragment rafraîchi par polling HTMX toutes les 10 secondes. Ne renvoie que le
     * bloc statut, injecté à la place de son homologue dans la page complète via
     * {@code hx-swap="outerHTML"}.
     */
    @GetMapping("/{reference}/statut")
    public String blocStatut(@AuthenticationPrincipal UserDetails membre,
                             @PathVariable UUID reference,
                             @RequestParam(required = false) Long depuis,
                             Model modele,
                             HttpServletResponse reponse) {
        // Quinze minutes après l'affichage de la page, le rafraîchissement s'arrête.
        if (Rafraichissement.expire(depuis, horloge.instant())) {
            reponse.setStatus(Rafraichissement.ARRET);
            return null;
        }
        InterventionVueMembre vue = service.interventionDuMembre(reference, membre.getUsername());
        modele.addAttribute("intervention", vue);
        if (depuis != null) {
            modele.addAttribute("instantPage", depuis);
        }
        return "intervention/suivi :: blocStatut";
    }

    /**
     * Résolution RDV -> intervention pour le lien « Suivre l'intervention »
     * depuis la fiche RDV. Redirige vers /mes-interventions/{ref} si trouvée,
     * 404 sinon (via {@code RessourceIntrouvableException}).
     */
    @GetMapping("/depuis-rdv/{rdvReference}")
    public String depuisRdv(@AuthenticationPrincipal UserDetails membre,
                            @PathVariable UUID rdvReference) {
        UUID interventionRef = service.referenceParRdvDuMembre(rdvReference, membre.getUsername());
        return "redirect:/mes-interventions/" + interventionRef;
    }

    // --- RM-15 : accord du membre sur un dépassement de devis ------------------------

    /**
     * Écran de décision. L'identité vient du contexte de sécurité, jamais de l'URL :
     * la référence seule ne suffit pas à accéder au dossier d'un autre membre.
     */
    @GetMapping("/{reference}/validation")
    public String validation(@AuthenticationPrincipal UserDetails membre,
                             @PathVariable UUID reference,
                             Model modele) {
        DemandeValidationVue vue = service.demandeValidation(reference, membre.getUsername());
        modele.addAttribute("demande", vue);
        return "intervention/validation";
    }

    @PostMapping("/{reference}/valider")
    public String valider(@AuthenticationPrincipal UserDetails membre,
                          @PathVariable UUID reference,
                          RedirectAttributes redirection) {
        return repondre(reference, redirection,
                () -> service.validerDepassement(reference, membre.getUsername()),
                "intervention.validation.acceptee");
    }

    @PostMapping("/{reference}/refuser")
    public String refuser(@AuthenticationPrincipal UserDetails membre,
                          @PathVariable UUID reference,
                          RedirectAttributes redirection) {
        return repondre(reference, redirection,
                () -> service.refuserDepassement(reference, membre.getUsername()),
                "intervention.validation.refusee");
    }

    /**
     * Pattern PRG commun aux deux réponses. {@link IllegalStateException} couvre le
     * double envoi (le membre revient en arrière et re-soumet alors que la demande est
     * déjà tranchée) : le domaine refuse, le membre reçoit un message, pas une 500.
     *
     * <p>{@link RessourceIntrouvableException} n'est volontairement PAS catchée : elle
     * doit remonter en 404, comme sur les GET. La rattraper en message d'erreur ferait
     * répondre 302 à un membre qui vise le dossier d'autrui : un canal qui distingue
     * « référence inexistante » de « référence existante mais pas à vous ».</p>
     */
    private String repondre(UUID reference, RedirectAttributes redirection,
                            Supplier<Intervention> action, String cleSucces) {
        try {
            action.get();
            redirection.addFlashAttribute("message", msg(cleSucces));
        } catch (ConflitConcurrenceException e) {
            redirection.addFlashAttribute("erreur", msg("erreur.409.message"));
        } catch (IllegalStateException e) {
            redirection.addFlashAttribute("erreur", msg("intervention.validation.deja-traitee"));
        }
        return "redirect:/mes-interventions/" + reference;
    }

    private String msg(String cle) {
        return messages.getMessage(cle, null, LocaleContextHolder.getLocale());
    }
}
