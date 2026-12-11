package be.autoservplus.intervention.web;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.reservation.service.CreneauIndisponibleException;
import be.autoservplus.vente.service.RendezVousCommandeService;
import org.springframework.format.annotation.DateTimeFormat;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.intervention.service.InterventionService;
import be.autoservplus.intervention.service.dto.CommandeAPlanifierVue;
import be.autoservplus.intervention.service.PlanificationCommandeService;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

/**
 * Ouverture d'un dossier d'atelier depuis une commande de services payée (F12-b).
 *
 * <p>Écran <b>minimal et volontairement séparé</b> de {@code AdminInterventionController} :
 * celui-ci pilote le cycle de vie d'une intervention existante, celui-ci en crée une
 * depuis une autre origine. Les mélanger ferait grossir un contrôleur déjà chargé de
 * dix routes.</p>
 *
 * <p>La protection d'URL {@code /admin/**} filtre le rôle ADMINISTRATEUR.
 * {@link InterventionService} redoublé par {@code @PreAuthorize} de classe.
 * POST-redirect-flash : la création est idempotente côté service, mais un
 * rafraîchissement ne doit pas rejouer la requête.</p>
 */
@Controller
@RequestMapping("/admin/commandes-a-planifier")
public class AdminInterventionDepuisCommandeController {


    private final PlanificationCommandeService planification;
    private final InterventionService interventions;
    private final MessageSource messages;
    private final RendezVousCommandeService rendezVous;

    public AdminInterventionDepuisCommandeController(PlanificationCommandeService planification,
                                                     InterventionService interventions,
                                                     MessageSource messages,
                                                     RendezVousCommandeService rendezVous) {
        this.planification = planification;
        this.interventions = interventions;
        this.messages = messages;
        this.rendezVous = rendezVous;
    }

    /**
     * Par défaut, les seules commandes dont une prestation reste à planifier : la liste portait
     * toutes les commandes payées sous un titre « à planifier » (K36). « Toutes » les rend, pour
     * vérifier qu'aucune n'a été oubliée.
     */
    @GetMapping
    public String liste(@RequestParam(defaultValue = "false") boolean toutes, Model modele) {
        modele.addAttribute("titre", msg("admin.planification.titre"));
        modele.addAttribute("toutes", toutes);
        modele.addAttribute("commandes", planification.commandesAPlanifier().stream()
                .filter(commande -> toutes || commande.resteAPlanifier())
                .toList());
        return "admin/commandes-a-planifier";
    }

    /**
     * Détail de la commande. Le garage y fixe le rendez-vous des prestations encore à
     * planifier (véhicule, jour, heure libre), ou ouvre un dossier sans rendez-vous. Sans
     * JavaScript, le choix du véhicule et du jour recharge la page avec ses heures libres.
     */
    @GetMapping("/{reference}")
    public String detail(@PathVariable UUID reference,
                         @RequestParam(required = false) UUID vehicule,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                         Model modele) {
        CommandeAPlanifierVue vue = planification.detail(reference);
        modele.addAttribute("titre", msg("admin.planification.detail.titre", vue.numero()));
        modele.addAttribute("commande", vue);
        try {
            var plan = rendezVous.aPlanifierParLeGarage(reference);
            UUID choisi = vehicule != null || plan.vehicules().size() != 1
                    ? vehicule : plan.vehicules().get(0).reference();
            LocalDate jour = date != null ? date : plan.premierJour();
            modele.addAttribute("planificationRdv", plan);
            modele.addAttribute("vehiculeChoisi", choisi);
            modele.addAttribute("jour", jour);
            modele.addAttribute("creneaux", choisi == null ? List.of()
                    : rendezVous.creneauxParLeGarage(reference, jour, choisi));
        } catch (RefusTraduit rienAPlanifier) {
            // Toutes les prestations ont déjà leur rendez-vous ou leur dossier : la section
            // de planification n'apparaît pas, le reste de la page est inchangé.
        }
        return "admin/commande-a-planifier";
    }

    /** Le garage fixe le rendez-vous : confirmé d'emblée, le client prévenu. */
    @PostMapping("/{reference}/rendez-vous")
    public String fixerRendezVous(@PathVariable UUID reference,
                                  @RequestParam UUID vehicule,
                                  @RequestParam(required = false) String debut,
                                  @RequestParam(required = false) String date,
                                  RedirectAttributes redirection) {
        String retour = "redirect:/admin/commandes-a-planifier/" + reference + "?vehicule=" + vehicule
                + (date == null ? "" : "&date=" + date);
        Instant instant;
        try {
            instant = Instant.parse(debut == null ? "" : debut);
        } catch (DateTimeParseException e) {
            redirection.addFlashAttribute("erreur", msg("rdv.formulaire.heure.liste"));
            return retour;
        }
        try {
            var rdv = rendezVous.planifierParLeGarage(reference, vehicule, instant);
            redirection.addFlashAttribute("message", msg("admin.planification.rdv.fixe", rdv.getNumero()));
            return "redirect:/admin/rendez-vous/" + rdv.getReference();
        } catch (CreneauIndisponibleException e) {
            redirection.addFlashAttribute("erreur", msg("rdv.modification.creneau-indisponible"));
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", messages.getMessage(refus.getCleMessage(),
                    refus.getArguments(), refus.getMessage(), LocaleContextHolder.getLocale()));
        }
        return retour;
    }

    @PostMapping("/{reference}")
    public String planifier(@PathVariable UUID reference,
                            @RequestParam UUID vehicule,
                            RedirectAttributes redirection) {
        try {
            var creee = interventions.creerDepuisCommande(reference, vehicule);
            redirection.addFlashAttribute("message",
                    msg("admin.planification.creee", creee.getNumero()));
            // Le garage arrive sur le dossier qu'il vient d'ouvrir, la suite de son geste.
            return "redirect:/admin/interventions/" + creee.getReference();
        } catch (RegleMetierException | RessourceIntrouvableException e) {
            redirection.addFlashAttribute("erreur", e.getMessage());
            return "redirect:/admin/commandes-a-planifier/" + reference;
        }
    }

    private String msg(String cle, Object... args) {
        return messages.getMessage(cle, args, LocaleContextHolder.getLocale());
    }
}
