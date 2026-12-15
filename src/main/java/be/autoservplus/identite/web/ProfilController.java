package be.autoservplus.identite.web;

import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.web.RetourInterne;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.service.ProfilService;
import be.autoservplus.identite.web.dto.ProfilForm;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Locale;

/**
 * Modification du profil par le membre (CdC §5.2.2).
 *
 * <p>{@code /mon-compte} était en lecture seule et n'affichait que l'adresse de
 * courriel : ni nom, ni prénom, ni téléphone, ni adresse, ni langue n'étaient
 * modifiables.</p>
 *
 * <p><b>La langue solde la dette F6.</b> La colonne {@code utilisateur.langue} était
 * lue (à la connexion, et par les documents PDF) mais <b>aucun écran ne l'écrivait
 * jamais</b> : elle valait {@code fr} pour tout le monde. Un membre néerlandophone
 * devait donc recliquer « NL » à chaque session.</p>
 */
@Controller
@RequestMapping("/mon-profil")
public class ProfilController {

    private final ProfilService service;
    private final MessageSource messages;
    private final LocaleResolver resolveurLangue;

    public ProfilController(ProfilService service, MessageSource messages,
                            LocaleResolver resolveurLangue) {
        this.service = service;
        this.messages = messages;
        this.resolveurLangue = resolveurLangue;
    }

    @GetMapping
    public String afficher(@AuthenticationPrincipal UserDetails membre,
                           @RequestParam(required = false) String retour, Model modele) {
        RetourInterne.permis(retour).ifPresent(adresse -> modele.addAttribute("retour", adresse));
        Utilisateur profil = service.profilDe(membre.getUsername());
        modele.addAttribute("formulaire", ProfilForm.de(profil));
        preparer(modele, profil);
        return "identite/profil";
    }

    @PostMapping
    public String enregistrer(@AuthenticationPrincipal UserDetails membre,
                              @Valid @ModelAttribute("formulaire") ProfilForm formulaire,
                              BindingResult erreurs,
                              @RequestParam(required = false) String retour,
                              Model modele,
                              HttpServletRequest requete,
                              HttpServletResponse reponse,
                              RedirectAttributes redirection) {

        RetourInterne.permis(retour).ifPresent(adresse -> modele.addAttribute("retour", adresse));
        // Erreur GLOBALE et non portée par un champ : la règle lie trois champs, et
        // l'accrocher à l'un d'eux désignerait arbitrairement un coupable.
        if (!formulaire.adresseCoherente()) {
            erreurs.reject("adresse.incomplete",
                    msg("profil.erreur.adresse-incomplete"));
        }

        if (erreurs.hasErrors()) {
            preparer(modele, service.profilDe(membre.getUsername()));
            return "identite/profil";
        }

        try {
            service.enregistrer(membre.getUsername(), formulaire.getPrenom(),
                    formulaire.getNom(), formulaire.getTelephone(), formulaire.getRue(),
                    formulaire.getNumeroRue(), formulaire.getCodePostal(),
                    formulaire.getLocalite(), formulaire.getPays(), formulaire.getLangue());
        } catch (RegleMetierException refus) {
            // Code d'erreur SPRING, pas un code RM : le premier argument de reject sert
            // à la résolution de message côté framework. Il valait jusqu'ici
            // getCodeRegle(), devenu nul : le refus ne correspond à aucune exigence du
            // CdC. Le texte affiche reste la clé i18n, pour suivre la langue de session.
            erreurs.reject("adresse.requise.facture", msg("profil.erreur.adresse-facture"));
            preparer(modele, service.profilDe(membre.getUsername()));
            return "identite/profil";
        }

        appliquerLangue(requete, reponse, formulaire.getLangue());

        // Post/Redirect/Get, et non un rendu direct. Deux raisons, dont une découverte
        // en ecrivant le test : la langue posée ci-dessus vit en SESSION, alors que la
        // locale de la requête courante est déjà résolue quand le gestionnaire
        // s'exécute. Rendre ici servirait la page de confirmation dans l'ANCIENNE
        // langue, et le membre croirait son choix perdu. Le détour par une redirection
        // fait résoudre la locale à neuf. Il évite par ailleurs qu'un rafraîchissement
        // rejoue l'enregistrement.
        redirection.addFlashAttribute("enregistre", true);
        // Adresse complétée depuis le récapitulatif : retour à la commande qu'elle bloquait.
        return "redirect:" + RetourInterne.permis(retour).orElse("/mon-profil");
    }

    private void appliquerLangue(HttpServletRequest requete, HttpServletResponse reponse,
                                 Langue langue) {
        resolveurLangue.setLocale(requete, reponse, Locale.forLanguageTag(langue.name()));
    }

    private void preparer(Model modele, Utilisateur profil) {
        modele.addAttribute("titre", msg("profil.titre"));
        modele.addAttribute("email", profil.getEmail());
        modele.addAttribute("langues", Langue.values());
    }

    private String msg(String cle) {
        return messages.getMessage(cle, null, LocaleContextHolder.getLocale());
    }
}
