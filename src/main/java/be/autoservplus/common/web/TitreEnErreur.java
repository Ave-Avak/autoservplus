package be.autoservplus.common.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.validation.BindingResult;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Titre de la page préfixé par « Erreur : » quand le formulaire revient avec une erreur de
 * validation, comme le recommande le GOV.UK Design System : le titre est la première chose
 * qu'un lecteur d'écran annonce au chargement, et sans préfixe la page en faute se lisait
 * comme la page d'origine (WCAG 3.3.1).
 *
 * <p>Le préfixe est posé dans le modèle ({@value #ATTRIBUT}), vide sans erreur. Chaque
 * gabarit le place devant son titre : un post-traitement du HTML rendu aurait relu toutes
 * les pages pour en changer quelques-unes.</p>
 */
@Configuration
public class TitreEnErreur implements HandlerInterceptor, WebMvcConfigurer {

    /** Attribut du modèle lu par la balise title des gabarits. */
    public static final String ATTRIBUT = "prefixeTitre";

    /**
     * Erreur de la fiche d'une prestation, posée sans BindingResult par le contrôleur du
     * panier : le choix des pièces y manque.
     */
    private static final String ERREUR_CHOIX_PIECES = "erreurChoixPieces";

    private final MessageSource messages;

    public TitreEnErreur(MessageSource messages) {
        this.messages = messages;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registre) {
        registre.addInterceptor(this);
    }

    @Override
    public void postHandle(HttpServletRequest requete, HttpServletResponse reponse, Object gestionnaire,
                           ModelAndView vue) {
        if (vue == null || (vue.getViewName() != null && vue.getViewName().startsWith("redirect:"))) {
            return;
        }
        var modele = vue.getModel();
        boolean enErreur = modele.get(ERREUR_CHOIX_PIECES) != null || modele.values().stream()
                .anyMatch(valeur -> valeur instanceof BindingResult resultat && resultat.hasErrors());
        modele.put(ATTRIBUT, enErreur
                ? messages.getMessage("titre.erreur", null, LocaleContextHolder.getLocale()) + " "
                : "");
    }
}
