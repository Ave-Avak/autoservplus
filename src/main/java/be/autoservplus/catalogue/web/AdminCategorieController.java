package be.autoservplus.catalogue.web;

import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.service.AdminCatalogueService;
import be.autoservplus.catalogue.service.DoublonCatalogueException;
import be.autoservplus.catalogue.service.dto.CategorieVueAdmin;
import be.autoservplus.catalogue.web.dto.CategorieForm;
import be.autoservplus.common.exception.RefusTraduit;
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

/**
 * Écran des catégories du catalogue sous /admin/catalogue/categories.
 *
 * <p>Même patron que {@link AdminPrestationController} : protection d'URL
 * {@code /admin/**}, {@code @PreAuthorize} de classe sur {@link AdminCatalogueService},
 * PRG avec message flash. Une catégorie s'adresse par son code, unique et immuable, faute
 * de référence UUID sur la table.</p>
 *
 * <p>La suppression passe par une page de confirmation qui dit combien d'articles la
 * catégorie porte (RM-29) : suppression proposée seulement si aucun, désactivation sinon.
 * Les refus du service (désactivation avec des articles actifs, suppression d'une
 * catégorie occupée) reviennent à la liste avec leur message, jamais en page d'erreur.</p>
 */
@Controller
@RequestMapping("/admin/catalogue/categories")
public class AdminCategorieController {

    private static final String LISTE = "redirect:/admin/catalogue/categories";
    private static final String FORMULAIRE = "admin/catalogue/categorie-formulaire";

    private final AdminCatalogueService service;
    private final MessageSource messages;

    public AdminCategorieController(AdminCatalogueService service, MessageSource messages) {
        this.service = service;
        this.messages = messages;
    }

    @GetMapping
    public String liste(Model modele) {
        modele.addAttribute("categories", service.categoriesPourAdmin());
        return "admin/catalogue/categories";
    }

    @GetMapping("/nouvelle")
    public String afficherCreation(Model modele) {
        return preparerFormulaire(new CategorieForm(), false, modele);
    }

    @PostMapping
    public String creer(@Valid @ModelAttribute("formulaire") CategorieForm formulaire, BindingResult erreurs,
                        Model modele, RedirectAttributes redirection) {
        if (erreurs.hasErrors()) {
            return preparerFormulaire(formulaire, false, modele);
        }
        try {
            service.creerCategorie(formulaire.versDonnees());
            redirection.addFlashAttribute("message", msg("admin.categories.message.creee", formulaire.getLibelle()));
            return LISTE;
        } catch (DoublonCatalogueException e) {
            erreurs.rejectValue("code", "admin.catalogue.erreur.doublon");
        } catch (RefusTraduit e) {
            erreurs.rejectValue("rayon", e.getCleMessage());
        }
        return preparerFormulaire(formulaire, false, modele);
    }

    @GetMapping("/{code}/modifier")
    public String afficherModification(@PathVariable String code, Model modele) {
        return preparerFormulaire(CategorieForm.depuis(service.vueCategorie(code)), true, modele);
    }

    @PostMapping("/{code}/modifier")
    public String modifier(@PathVariable String code,
                           @Valid @ModelAttribute("formulaire") CategorieForm formulaire, BindingResult erreurs,
                           Model modele, RedirectAttributes redirection) {
        // Code et type viennent de l'adresse et de la base, jamais des champs cachés.
        CategorieVueAdmin actuelle = service.vueCategorie(code);
        formulaire.setCode(actuelle.code());
        formulaire.setType(actuelle.type());
        if (erreurs.hasErrors()) {
            return preparerFormulaire(formulaire, true, modele);
        }
        try {
            service.modifierCategorie(code, formulaire.versDonnees());
            redirection.addFlashAttribute("message", msg("admin.categories.message.modifiee", formulaire.getLibelle()));
            return LISTE;
        } catch (RefusTraduit e) {
            erreurs.rejectValue("rayon", e.getCleMessage());
        }
        return preparerFormulaire(formulaire, true, modele);
    }

    @PostMapping("/{code}/desactiver")
    public String desactiver(@PathVariable String code, RedirectAttributes redirection) {
        CategorieVueAdmin vue = service.vueCategorie(code);
        try {
            service.desactiverCategorie(code);
            redirection.addFlashAttribute("message", msg("admin.categories.message.desactivee", vue.libelle()));
        } catch (RefusTraduit e) {
            redirection.addFlashAttribute("erreur", msg(e.getCleMessage(), e.getArguments()));
        }
        return LISTE;
    }

    @PostMapping("/{code}/activer")
    public String activer(@PathVariable String code, RedirectAttributes redirection) {
        CategorieVueAdmin vue = service.vueCategorie(code);
        service.activerCategorie(code);
        redirection.addFlashAttribute("message", msg("admin.categories.message.activee", vue.libelle()));
        return LISTE;
    }

    /** Page de confirmation : le nombre d'articles décide de l'action proposée (RM-29). */
    @GetMapping("/{code}/supprimer")
    public String afficherSuppression(@PathVariable String code, Model modele) {
        modele.addAttribute("categorie", service.vueCategorie(code));
        return "admin/catalogue/categorie-supprimer";
    }

    @PostMapping("/{code}/supprimer")
    public String supprimer(@PathVariable String code, RedirectAttributes redirection) {
        CategorieVueAdmin vue = service.vueCategorie(code);
        try {
            service.supprimerCategorie(code);
            redirection.addFlashAttribute("message", msg("admin.categories.message.supprimee", vue.libelle()));
        } catch (RefusTraduit e) {
            redirection.addFlashAttribute("erreur", msg(e.getCleMessage(), e.getArguments()));
        }
        return LISTE;
    }

    private String preparerFormulaire(CategorieForm formulaire, boolean edition, Model modele) {
        modele.addAttribute("formulaire", formulaire);
        modele.addAttribute("edition", edition);
        modele.addAttribute("types", TypeCategorie.values());
        modele.addAttribute("rayons", Rayon.values());
        return FORMULAIRE;
    }

    private String msg(String cle, Object... arguments) {
        return messages.getMessage(cle, arguments, LocaleContextHolder.getLocale());
    }
}
