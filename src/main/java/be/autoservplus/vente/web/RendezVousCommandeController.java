package be.autoservplus.vente.web;

import be.autoservplus.reservation.web.dto.JoursReservablesVue;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.reservation.domain.StatutRdv;
import be.autoservplus.reservation.service.CreneauIndisponibleException;
import be.autoservplus.vente.service.RendezVousCommandeService;
import be.autoservplus.vente.web.dto.RendezVousCommandeForm;
import org.springframework.context.MessageSource;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.UUID;

/**
 * Choix du rendez-vous des prestations payées en ligne, depuis le détail de la commande.
 * Écran du membre connecté, comme le reste de {@code /commandes} : la commande d'un autre
 * membre répond 404.
 */
@Controller
@RequestMapping("/commandes/{reference}/rendez-vous")
public class RendezVousCommandeController {

    /** Même borne que la réservation ordinaire ({@code RdvForm}). */
    private static final int LONGUEUR_COMMENTAIRE = 2000;

    private final RendezVousCommandeService service;
    private final MessageSource messages;

    public RendezVousCommandeController(RendezVousCommandeService service, MessageSource messages) {
        this.service = service;
        this.messages = messages;
    }

    @GetMapping
    public String afficher(@AuthenticationPrincipal UserDetails membre, @PathVariable UUID reference,
                           @ModelAttribute("formulaire") RendezVousCommandeForm formulaire,
                           Model modele, Locale langue, RedirectAttributes redirection) {
        return ecranOuDetail(membre, reference, formulaire, modele, langue, redirection);
    }

    /** Fragment HTMX : les jours réservables pour les prestations du véhicule choisi (K14). */
    @GetMapping("/jours")
    public String jours(@AuthenticationPrincipal UserDetails membre, @PathVariable UUID reference,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                        @RequestParam(required = false) UUID vehicule,
                        Model modele, Locale langue) {
        modele.addAttribute("nom", "date");
        modele.addAttribute("legende", messages.getMessage("commande.rendez-vous.date", null, langue));
        modele.addAttribute("jours", JoursReservablesVue.de(
                service.joursReservables(reference, membre.getUsername(), vehicule), date, langue));
        return "reservation/fragments/jours :: seul";
    }

    /** Fragment HTMX : les heures disponibles un jour donné pour ces prestations. */
    @GetMapping("/creneaux")
    public String creneaux(@AuthenticationPrincipal UserDetails membre, @PathVariable UUID reference,
                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                           @RequestParam(required = false) UUID vehicule,
                           Model modele) {
        modele.addAttribute("creneaux", service.creneaux(reference, membre.getUsername(), date, vehicule));
        modele.addAttribute("aucunePrestation", false);
        return "reservation/fragments/creneaux :: liste";
    }

    @PostMapping
    public String planifier(@AuthenticationPrincipal UserDetails membre, @PathVariable UUID reference,
                            @ModelAttribute("formulaire") RendezVousCommandeForm formulaire,
                            Model modele, Locale langue, RedirectAttributes redirection) {
        if (formulaire.getVehicule() == null) {
            modele.addAttribute("erreurVehicule",
                    messages.getMessage("rdv.formulaire.vehicule.obligatoire", null, langue));
            return ecranOuDetail(membre, reference, formulaire, modele, langue, redirection);
        }
        if (formulaire.getCommentaire() != null && formulaire.getCommentaire().length() > LONGUEUR_COMMENTAIRE) {
            modele.addAttribute("erreurCommentaire",
                    messages.getMessage("rdv.formulaire.commentaire.longueur", null, langue));
            return ecranOuDetail(membre, reference, formulaire, modele, langue, redirection);
        }
        Instant debut;
        try {
            debut = Instant.parse(formulaire.getDebut() == null ? "" : formulaire.getDebut());
        } catch (DateTimeParseException e) {
            modele.addAttribute("erreurHeure",
                    messages.getMessage("rdv.formulaire.heure.liste", null, langue));
            return ecranOuDetail(membre, reference, formulaire, modele, langue, redirection);
        }
        try {
            var rdv = service.planifier(reference, membre.getUsername(), formulaire.getVehicule(), debut,
                    formulaire.getCommentaire());
            String cle = rdv.getStatut() == StatutRdv.CONFIRME
                    ? "rdv.reservation.confirmee" : "rdv.reservation.en-attente";
            redirection.addFlashAttribute("message",
                    messages.getMessage(cle, new Object[]{rdv.getNumero()}, langue));
            return "redirect:/mes-rendez-vous/" + rdv.getReference();
        } catch (CreneauIndisponibleException e) {
            modele.addAttribute("erreurHeure",
                    messages.getMessage("rdv.modification.creneau-indisponible", null, langue));
            return ecranOuDetail(membre, reference, formulaire, modele, langue, redirection);
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", traduire(refus, langue));
            return "redirect:/commandes/" + reference;
        }
    }

    /**
     * Rend l'écran, ou renvoie au détail de la commande avec le motif quand plus rien n'y
     * est à planifier (page restée ouverte dans un autre onglet).
     */
    private String ecranOuDetail(UserDetails membre, UUID reference, RendezVousCommandeForm formulaire,
                                 Model modele, Locale langue, RedirectAttributes redirection) {
        try {
            var vue = service.aPlanifier(reference, membre.getUsername());
            if (formulaire.getDate() == null) {
                formulaire.setDate(vue.premierJour());
            }
            if (formulaire.getVehicule() == null && vue.vehicules().size() == 1) {
                formulaire.setVehicule(vue.vehicules().get(0).reference());
            }
            // Jours réservables du véhicule (K14) : le jour demandé reste s'il l'est, sinon le
            // premier jour réservable le remplace.
            JoursReservablesVue jours = JoursReservablesVue.de(
                    service.joursReservables(reference, membre.getUsername(), formulaire.getVehicule()),
                    formulaire.getDate(), langue);
            if (jours.jourChoisi() != null) {
                formulaire.setDate(jours.jourChoisi());
            }
            modele.addAttribute("jours", jours);
            modele.addAttribute("vue", vue);
            modele.addAttribute("formulaire", formulaire);
            modele.addAttribute("creneaux",
                    service.creneaux(reference, membre.getUsername(), formulaire.getDate(),
                            formulaire.getVehicule()));
            modele.addAttribute("aucunePrestation", false);
            return "vente/commande-rendez-vous";
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", traduire(refus, langue));
            return "redirect:/commandes/" + reference;
        }
    }

    private String traduire(RefusTraduit refus, Locale langue) {
        return messages.getMessage(refus.getCleMessage(), refus.getArguments(), refus.getMessage(), langue);
    }
}
