package be.autoservplus.identite.web;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.web.FormulairePublic;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.identite.service.InscriptionService;
import be.autoservplus.identite.service.LimiteurDemandesCourriel;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.service.VersionsDocumentsService;
import be.autoservplus.identite.service.PiegeAntiBot;
import be.autoservplus.identite.service.VerificateurTurnstile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;

import java.util.Arrays;
import java.util.Optional;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import be.autoservplus.identite.web.dto.InscriptionForm;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Parcours d'inscription et de vérification d'adresse.
 *
 * <p>Le contrôleur ne porte aucune règle métier : il valide la forme des données,
 * délègue au service, et traduit le résultat en vue. Toute logique reste dans
 * {@link InscriptionService}.</p>
 */
@Controller
public class InscriptionController {

    private static final Logger JOURNAL = LoggerFactory.getLogger(InscriptionController.class);

    private final InscriptionService service;
    private final LimiteurDemandesCourriel limiteur;
    private final MessageSource messages;
    private final PiegeAntiBot pieges;
    /** Absent quand aucune clé secrète n'est configurée : voir TurnstileClientConfig. */
    private final Optional<VerificateurTurnstile> turnstile;
    private final String cleTurnstile;
    private final VersionsDocumentsService versionsDocuments;

    public InscriptionController(InscriptionService service,
                                 LimiteurDemandesCourriel limiteur,
                                 MessageSource messages,
                                 PiegeAntiBot pieges,
                                 Optional<VerificateurTurnstile> turnstile,
                                 @Value("${autoservplus.securite.turnstile.cle-site:}")
                                 String cleTurnstile,
                                 VersionsDocumentsService versionsDocuments) {
        this.versionsDocuments = versionsDocuments;
        this.service = service;
        this.limiteur = limiteur;
        this.messages = messages;
        this.pieges = pieges;
        this.turnstile = turnstile;
        this.cleTurnstile = cleTurnstile;
    }

    /**
     * Jeton refusé, ou absent alors que Turnstile est configuré. Rend {@code false}
     * quand Turnstile n'est pas configuré : les trois autres couches suffisent alors.
     */
    private boolean turnstileRefuse(String jeton, HttpServletRequest requete) {
        return turnstile.isPresent()
                && !turnstile.get().jetonValide(jeton, requete.getRemoteAddr());
    }

    /**
     * Pose de quoi rendre le widget, vide si Turnstile n'est pas configuré, et le numéro des
     * CGV en vigueur, affiché à côté de la case.
     */
    private void armerFormulaire(Model modele) {
        modele.addAttribute("versionCgv", versionsDocuments.versionCourante(TypeDocumentVersionne.CGV));
        modele.addAttribute("horodatageAntiBot", pieges.horodatageActuel());
        modele.addAttribute("cleTurnstile", cleTurnstile);
    }

    @FormulairePublic
    @GetMapping("/inscription")
    public String afficherFormulaire(Model modele) {
        InscriptionForm formulaire = new InscriptionForm();
        formulaire.setLangue(langueAffichee());
        modele.addAttribute("formulaire", formulaire);
        armerFormulaire(modele);
        return "identite/inscription";
    }

    /**
     * Langue de la page, proposée comme langue du compte. Une langue d'affichage que le
     * compte ne connaît pas laisse le français, langue par défaut du formulaire.
     */
    private static Langue langueAffichee() {
        String code = LocaleContextHolder.getLocale().getLanguage();
        return Arrays.stream(Langue.values())
                .filter(langue -> langue.name().equals(code))
                .findFirst()
                .orElse(Langue.fr);
    }

    /**
     * Traite l'inscription.
     *
     * <p>Le plafond est consommé <b>avant</b> la validation et avant tout accès à la
     * base : un formulaire rejeté pour saisie invalide coûte donc autant qu'un autre,
     * sans quoi il suffirait d'envoyer des saisies fautives pour sonder sans limite.</p>
     */
    @PostMapping("/inscription")
    public String traiterFormulaire(@Valid @ModelAttribute("formulaire") InscriptionForm formulaire,
                                    BindingResult erreurs,
                                    Model modele,
                                    RedirectAttributes redirection,
                                    HttpServletRequest requete,
                                    @RequestParam(name = PiegeAntiBot.CHAMP_PIEGE,
                                            required = false) String piege,
                                    @RequestParam(name = PiegeAntiBot.CHAMP_HORODATAGE,
                                            required = false) String horodatage,
                                    @RequestParam(name = VerificateurTurnstile.CHAMP_JETON,
                                            required = false) String jetonTurnstile) {

        // Écarté en silence : dire au robot ce qui l'a trahi, c'est lui dire quoi
        // corriger. Un visiteur légitime ne peut pas atteindre ce cas.
        if (pieges.soumissionAutomatique(piege, horodatage)
                || turnstileRefuse(jetonTurnstile, requete)) {
            return versConfirmation(formulaire, erreurs, redirection);
        }

        if (!limiteur.autoriserParIp(requete.getRemoteAddr())) {
            erreurs.reject("securite.debit.trop-de-demandes",
                    messages.getMessage("securite.debit.trop-de-demandes", null,
                            LocaleContextHolder.getLocale()));
            armerFormulaire(modele);
            return "identite/inscription";
        }

        if (!formulaire.motsDePasseConcordent()) {
            erreurs.rejectValue("confirmationMotDePasse", "inscription.erreur.differents",
                    "Les deux mots de passe ne correspondent pas.");
        }

        if (erreurs.hasErrors()) {
            armerFormulaire(modele);
            return "identite/inscription";
        }

        try {
            // Compte créé ou titulaire prévenu : la même page dans les deux cas.
            service.inscrire(formulaire.getEmail(), formulaire.getMotDePasse(),
                    formulaire.getNom(), formulaire.getPrenom(), formulaire.getLangue(),
                    formulaire.isCgv(), requete.getRemoteAddr());
        } catch (RegleMetierException e) {
            erreurs.addError(refusSousLeChamp(e));
            armerFormulaire(modele);
            return "identite/inscription";
        }

        return versConfirmation(formulaire, erreurs, redirection);
    }

    /**
     * Après l'envoi, redirection vers une page lue en GET : actualiser la page n'envoie plus
     * le formulaire une seconde fois. L'adresse saisie passe en attribut flash, lu une fois,
     * si elle a passé la validation du formulaire. Un envoi automatique écarté peut porter
     * une adresse vide ou mal formée : la page prend alors sa version générique.
     */
    private static String versConfirmation(InscriptionForm formulaire, BindingResult erreurs,
                                           RedirectAttributes redirection) {
        if (!erreurs.hasFieldErrors("email")) {
            redirection.addFlashAttribute("adresse", formulaire.getEmail());
        }
        return "redirect:/inscription/confirmee";
    }

    /**
     * Confirmation de l'envoi. Sans attribut flash, page ouverte directement ou actualisée
     * une seconde fois, la version générique s'affiche, sans adresse et sans erreur.
     */
    @GetMapping("/inscription/confirmee")
    public String afficherConfirmation() {
        return "identite/inscription-confirmee";
    }

    /**
     * Refus du service sous son champ : la case pour les CGV, l'adresse sinon. Un
     * {@link RefusTraduit} s'affiche par sa clé, dans la langue de la page. La phrase
     * française du refus reste le texte de repli.
     */
    private static FieldError refusSousLeChamp(RegleMetierException refus) {
        String[] codes = refus instanceof RefusTraduit traduit
                ? new String[] {traduit.getCleMessage()}
                : null;
        String champ = refus instanceof RefusTraduit traduit
                && InscriptionService.CLE_CGV_OBLIGATOIRES.equals(traduit.getCleMessage())
                ? "cgv" : "email";
        return new FieldError("formulaire", champ, null, false, codes, null, refus.getMessage());
    }

    /**
     * Formulaire public de renvoi du courriel de vérification.
     *
     * <p>La route vit sous /inscription, déjà ouverte à l'anonyme par
     * SecuriteConfig : c'est la suite du parcours d'inscription, et la placer ailleurs
     * obligerait à élargir la surface publique pour un écran qui n'en a pas besoin.</p>
     */
    @FormulairePublic
    @GetMapping("/inscription/renvoyer-verification")
    public String afficherRenvoiVerification(Model modele) {
        armerFormulaire(modele);
        return "identite/renvoyer-verification";
    }

    /**
     * Traite la demande de renvoi.
     *
     * <p>Rend TOUJOURS la même vue, sans exposer l'adresse saisie ni le sort réel de la
     * demande : le service ne remonte rien qui permettrait de les distinguer. C'est le
     * courriel, et lui seul, qui renseigne le titulaire du compte.</p>
     */
    @PostMapping("/inscription/renvoyer-verification")
    public String traiterRenvoiVerification(@RequestParam String email, Model modele,
                                            HttpServletRequest requete,
                                            @RequestParam(name = PiegeAntiBot.CHAMP_PIEGE,
                                                    required = false) String piege,
                                            @RequestParam(name = PiegeAntiBot.CHAMP_HORODATAGE,
                                                    required = false) String horodatage,
                                            @RequestParam(name = VerificateurTurnstile.CHAMP_JETON,
                                                    required = false) String jetonTurnstile) {
        // Même page que le cas nominal : la neutralité de cet écran vaut aussi face à
        // un robot, qui ne doit pas apprendre qu'il a été repéré.
        if (pieges.soumissionAutomatique(piege, horodatage)
                || turnstileRefuse(jetonTurnstile, requete)) {
            return "identite/renvoyer-verification-envoye";
        }
        // Décompte AVANT le service, donc avant toute recherche en base : le compteur
        // monte pareil pour une adresse inconnue, ce qui est la condition pour que le
        // plafond n'introduise pas l'oracle que cet écran est fait pour taire.
        if (limiteur.autoriser(email, requete.getRemoteAddr())) {
            service.demanderRenvoiVerification(email);
        } else {
            modele.addAttribute("debitDepasse", true);
        }
        return "identite/renvoyer-verification-envoye";
    }

    /**
     * Un lien refusé, expiré, déjà servi ou inconnu, répond 404 avec sa page : le même
     * statut et le même message dans les trois cas, pour qu'il ne dise pas qu'un jeton a
     * existé. Le motif exact reste aux journaux. La page dit aussi au membre qui rouvre un
     * lien déjà suivi que son compte est actif, sans lui dire si c'est son cas.
     */
    @GetMapping("/inscription/verification")
    public String verifierAdresse(@RequestParam String jeton, Model modele, HttpServletResponse reponse) {
        try {
            service.confirmerAdresse(jeton);
            modele.addAttribute("succes", true);
        } catch (RessourceIntrouvableException | RegleMetierException e) {
            // Le message nomme le motif (inconnu, expiré), jamais le jeton.
            JOURNAL.info("Vérification d'adresse refusée : {}", e.getMessage());
            reponse.setStatus(HttpServletResponse.SC_NOT_FOUND);
            modele.addAttribute("succes", false);
        }
        return "identite/verification";
    }
}