package be.autoservplus.reservation.web;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.web.RetourInterne;
import be.autoservplus.intervention.service.HistoriqueEntretienService;
import be.autoservplus.intervention.service.dto.CarnetEntretien;
import be.autoservplus.intervention.web.CarnetEntretienJsonLd;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.service.VehiculeService;
import be.autoservplus.reservation.web.dto.VehiculeForm;
import be.autoservplus.reservation.web.dto.VehiculeVue;
import jakarta.validation.Valid;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Locale;
import java.util.UUID;

/**
 * Gestion du parc de vehicules par le membre.
 *
 * <p>Toutes les routes sont derriere authentification. L identite du membre provient du
 * contexte de securite, jamais d un parametre de requete : sans cela, il suffirait de
 * modifier un champ cache pour agir au nom d autrui.</p>
 */
@Controller
@RequestMapping("/mes-vehicules")
public class VehiculeController {

    private final VehiculeService service;
    private final HistoriqueEntretienService historiques;
    private final CarnetEntretienJsonLd carnets;
    private final MessageSource messages;

    public VehiculeController(VehiculeService service, HistoriqueEntretienService historiques,
                              CarnetEntretienJsonLd carnets, MessageSource messages) {
        this.service = service;
        this.historiques = historiques;
        this.carnets = carnets;
        this.messages = messages;
    }

    @GetMapping
    public String lister(@AuthenticationPrincipal UserDetails membre, Model modele) {
        modele.addAttribute("vehicules", service.vuesDuMembre(membre.getUsername()));
        modele.addAttribute("retraitsImpossibles", service.retraitsImpossibles(membre.getUsername()));
        return "reservation/vehicules";
    }

    /** Historique d'entretien du véhicule (F21). Véhicule d'autrui : 404, jamais 403. */
    @GetMapping("/{reference}/historique")
    public String historique(@AuthenticationPrincipal UserDetails membre,
                             @PathVariable UUID reference,
                             Model modele) {
        modele.addAttribute("historique", historiques.pourMembre(reference, membre.getUsername()));
        return "reservation/vehicule-historique";
    }

    /**
     * Carnet d'entretien du véhicule en JSON-LD (F42), en pièce jointe : le fichier est fait
     * pour être remis à une autre application, pas lu dans le navigateur. Même règle d'accès
     * que l'historique, 404 pour un véhicule d'autrui.
     */
    @GetMapping("/{reference}/carnet.jsonld")
    public ResponseEntity<byte[]> carnet(@AuthenticationPrincipal UserDetails membre,
                                         @PathVariable UUID reference,
                                         Locale langue) {
        CarnetEntretien carnet = historiques.carnetPourMembre(reference, membre.getUsername());
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/ld+json;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(CarnetEntretienJsonLd.nomFichier(carnet)).build().toString())
                .body(carnets.rediger(carnet, langue));
    }

    @GetMapping("/nouveau")
    public String afficherAjout(@RequestParam(required = false) String retour, Model modele) {
        RetourInterne.permis(retour).ifPresent(adresse -> modele.addAttribute("retour", adresse));
        modele.addAttribute("formulaire", new VehiculeForm());
        modele.addAttribute("motorisations", Motorisation.values());
        modele.addAttribute("modeAjout", true);
        return "reservation/vehicule-formulaire";
    }

    @PostMapping("/nouveau")
    public String ajouter(@AuthenticationPrincipal UserDetails membre,
                          @Valid @ModelAttribute("formulaire") VehiculeForm formulaire,
                          BindingResult erreurs,
                          @RequestParam(required = false) String retour,
                          Model modele,
                          RedirectAttributes redirection) {

        RetourInterne.permis(retour).ifPresent(adresse -> modele.addAttribute("retour", adresse));
        if (erreurs.hasErrors()) {
            return retourFormulaire(modele, true);
        }

        try {
            service.ajouter(membre.getUsername(), formulaire.getPlaque(), formulaire.getMarque(),
                    formulaire.getModele(), formulaire.getMotorisation(),
                    formulaire.getAnnee(), formulaire.getKilometrage(), formulaire.getNumeroChassis());
        } catch (RefusTraduit refus) {
            // Plaque déjà enregistrée (RM-12) ou parc complet (RM-13) : sous la plaque,
            // le champ qui identifie le véhicule refusé.
            erreurs.rejectValue("plaque", refus.getCleMessage(), refus.getArguments(), refus.getMessage());
            return retourFormulaire(modele, true);
        }

        redirection.addFlashAttribute("message", msg("vehicule.message.ajoute"));
        // Ajout fait en plein rendez-vous ou en plein devis : retour au parcours quitté.
        return "redirect:" + RetourInterne.permis(retour).orElse("/mes-vehicules");
    }

    @GetMapping("/{reference}/modifier")
    public String afficherModification(@AuthenticationPrincipal UserDetails membre,
                                       @PathVariable UUID reference,
                                       Model modele) {
        VehiculeVue vehicule = service.vue(reference, membre.getUsername());

        VehiculeForm formulaire = new VehiculeForm();
        formulaire.setPlaque(vehicule.plaque());
        formulaire.setMarque(vehicule.marque());
        formulaire.setModele(vehicule.modele());
        formulaire.setMotorisation(Motorisation.valueOf(vehicule.motorisation()));
        formulaire.setAnnee(vehicule.annee());
        formulaire.setKilometrage(vehicule.kilometrage());
        formulaire.setNumeroChassis(vehicule.numeroChassis());

        modele.addAttribute("formulaire", formulaire);
        modele.addAttribute("motorisations", Motorisation.values());
        modele.addAttribute("reference", reference);
        modele.addAttribute("modeAjout", false);
        return "reservation/vehicule-formulaire";
    }

    @PostMapping("/{reference}/modifier")
    public String modifier(@AuthenticationPrincipal UserDetails membre,
                           @PathVariable UUID reference,
                           @Valid @ModelAttribute("formulaire") VehiculeForm formulaire,
                           BindingResult erreurs,
                           Model modele,
                           RedirectAttributes redirection) {

        if (erreurs.hasErrors()) {
            modele.addAttribute("reference", reference);
            return retourFormulaire(modele, false);
        }

        service.modifier(reference, membre.getUsername(), formulaire.getMarque(),
                formulaire.getModele(), formulaire.getMotorisation(),
                formulaire.getAnnee(), formulaire.getNumeroChassis());

        if (formulaire.getKilometrage() != null) {
            try {
                service.releverKilometrage(reference, membre.getUsername(), formulaire.getKilometrage());
            } catch (IllegalArgumentException e) {
                // Le seul refus restant : un compteur qui recule. Un kilométrage négatif
                // est arrêté plus tôt par la validation du formulaire. L'aide du champ
                // énonce déjà la règle : l'erreur dit le fait, avec le dernier relevé.
                Integer dernierReleve = service.vue(reference, membre.getUsername()).kilometrage();
                erreurs.rejectValue("kilometrage", "vehicule.erreur.kilometrage-diminue",
                        new Object[]{dernierReleve}, e.getMessage());
                modele.addAttribute("reference", reference);
                return retourFormulaire(modele, false);
            }
        }

        redirection.addFlashAttribute("message", msg("vehicule.message.modifie"));
        return "redirect:/mes-vehicules";
    }

    @PostMapping("/{reference}/supprimer")
    public String supprimer(@AuthenticationPrincipal UserDetails membre,
                            @PathVariable UUID reference,
                            RedirectAttributes redirection) {
        try {
            service.supprimer(reference, membre.getUsername());
            redirection.addFlashAttribute("message", msg("vehicule.message.retire"));
        } catch (RefusTraduit refus) {
            // Rendez-vous à venir ou dossier ouvert : l'écran masque déjà le bouton, le refus
            // reste pour une page restée ouverte pendant qu'un rendez-vous se prenait.
            redirection.addFlashAttribute("erreur", msg(refus.getCleMessage()));
        }
        return "redirect:/mes-vehicules";
    }

    private String retourFormulaire(Model modele, boolean modeAjout) {
        modele.addAttribute("motorisations", Motorisation.values());
        modele.addAttribute("modeAjout", modeAjout);
        return "reservation/vehicule-formulaire";
    }

    private String msg(String cle) {
        return messages.getMessage(cle, null, LocaleContextHolder.getLocale());
    }
}