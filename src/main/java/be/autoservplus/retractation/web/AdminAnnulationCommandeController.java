package be.autoservplus.retractation.web;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.retractation.service.AdminRetractationService;
import be.autoservplus.vente.service.PrestataireIndisponibleException;
import be.autoservplus.vente.service.PrestataireRefusException;
import be.autoservplus.vente.web.FormulaireVirement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Locale;
import java.util.UUID;

/**
 * Annulation d'une commande payée par le garage, sous /admin/commandes/{référence}/annuler :
 * une page de confirmation avec le motif, obligatoire, puis l'annulation et le remboursement.
 *
 * <p>Dans le module de rétractation et non dans celui de la vente : l'annulation émet une
 * note de crédit et rembourse, ce que la vente ne sait pas faire sans dépendre de la
 * facturation ({@code AdminRetractationService}).</p>
 */
@Controller
@RequestMapping("/admin/commandes/{reference}/annuler")
public class AdminAnnulationCommandeController {

    private static final Logger JOURNAL = LoggerFactory.getLogger(AdminAnnulationCommandeController.class);
    private static final int LONGUEUR_MOTIF = 500;

    private final AdminRetractationService service;
    private final MessageSource messages;

    public AdminAnnulationCommandeController(AdminRetractationService service, MessageSource messages) {
        this.service = service;
        this.messages = messages;
    }

    @GetMapping
    public String afficher(@PathVariable UUID reference, Model modele, Locale langue,
                           RedirectAttributes redirection) {
        try {
            modele.addAttribute("annulation", service.annulationProposee(reference));
            modele.addAttribute("virementPossible", service.virementPossible(reference));
            return "admin/commande-annuler";
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", traduire(refus, langue));
            return "redirect:/admin/commandes/" + reference;
        }
    }

    @PostMapping
    public String annuler(@PathVariable UUID reference, @RequestParam(required = false) String motif,
                          @AuthenticationPrincipal UserDetails administrateur, Model modele, Locale langue,
                          RedirectAttributes redirection) {
        try {
            if (motif == null || motif.isBlank() || motif.length() > LONGUEUR_MOTIF) {
                return reafficher(reference, motif, "erreurMotif", "admin.commande.annulation.validation.motif",
                        modele, langue);
            }
            try {
                var annulation = service.annulerParLeGarage(reference, motif, administrateur.getUsername());
                redirection.addFlashAttribute("message",
                        messages.getMessage("admin.commande.annulation.message.faite", new Object[]{
                                annulation.getCommande().getNumero(), annulation.getAvoir().getNumero()}, langue));
            } catch (PrestataireRefusException refus) {
                // Mollie a répondu non : réessayer ne changera rien tant que la cause demeure
                // (paiement trop ancien, déjà remboursé chez lui, montant). Le garage lit où
                // trouver la raison et ce qu'il peut faire, et le journal le signale en erreur.
                JOURNAL.error("Annulation de la commande {} refusée par le prestataire : {}", reference,
                        refus.getMessage(), refus);
                // Le refus est noté à part : c'est lui qui ouvre le remboursement par virement.
                service.noterRefusDuRemboursement(reference);
                return reafficher(reference, motif, "erreur", "admin.commande.annulation.erreur.prestataire-refus",
                        modele, langue);
            } catch (PrestataireIndisponibleException panne) {
                // Le remboursement est le dernier appel de la transaction : son refus a tout défait,
                // note de crédit comprise. Le garage retrouve la page et son motif pour recommencer,
                // au lieu d'une page d'erreur qui laisserait croire à une annulation à moitié faite.
                // Le détail va au journal, pas à l'écran, il peut porter des éléments du prestataire.
                JOURNAL.warn("Annulation de la commande {} impossible : {}", reference, panne.getMessage(), panne);
                return reafficher(reference, motif, "erreur", "admin.commande.annulation.erreur.prestataire",
                        modele, langue);
            }
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", traduire(refus, langue));
        }
        return "redirect:/admin/commandes/" + reference;
    }

    /**
     * Annulation après un refus de Mollie : le garage a remboursé le client par virement, avec son
     * accord exprès, et le note. La note de crédit dit le virement (V1003).
     */
    @PostMapping("/virement")
    public String annulerParVirement(@PathVariable UUID reference, @RequestParam(required = false) String motif,
                                     @ModelAttribute("virement") FormulaireVirement virement,
                                     @AuthenticationPrincipal UserDetails administrateur, Model modele,
                                     Locale langue, RedirectAttributes redirection) {
        try {
            if (motif == null || motif.isBlank() || motif.length() > LONGUEUR_MOTIF) {
                return reafficher(reference, motif, "erreurMotif", "admin.commande.annulation.validation.motif",
                        modele, langue);
            }
            var annulation = service.annulerParLeGarageParVirement(reference, motif, virement.lire(),
                    administrateur.getUsername());
            redirection.addFlashAttribute("message",
                    messages.getMessage("admin.commande.annulation.message.faite-virement", new Object[]{
                            annulation.getCommande().getNumero(), annulation.getAvoir().getNumero()}, langue));
            return "redirect:/admin/commandes/" + reference;
        } catch (RefusTraduit refus) {
            boolean virementPossible = service.virementPossible(reference);
            modele.addAttribute("annulation", service.annulationProposee(reference));
            modele.addAttribute("virementPossible", virementPossible);
            modele.addAttribute("motif", motif);
            // Le message va là où le garage agit : sous le formulaire du virement s'il est
            // affiché, en tête de page sinon (aucun refus de Mollie constaté).
            modele.addAttribute(virementPossible ? "erreurVirement" : "erreur", traduire(refus, langue));
            return "admin/commande-annuler";
        }
    }

    /** La page de confirmation, avec le motif saisi et le message à montrer sous {@code attribut}. */
    private String reafficher(UUID reference, String motif, String attribut, String cle, Model modele,
                              Locale langue) {
        modele.addAttribute("annulation", service.annulationProposee(reference));
        modele.addAttribute("virementPossible", service.virementPossible(reference));
        modele.addAttribute("motif", motif);
        modele.addAttribute(attribut, messages.getMessage(cle, null, langue));
        return "admin/commande-annuler";
    }

    private String traduire(RefusTraduit refus, Locale langue) {
        return messages.getMessage(refus.getCleMessage(), refus.getArguments(), refus.getMessage(), langue);
    }
}
