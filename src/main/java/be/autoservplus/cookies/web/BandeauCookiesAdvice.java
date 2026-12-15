package be.autoservplus.cookies.web;

import be.autoservplus.common.web.FormulairePublic;
import be.autoservplus.common.web.PageCourante;
import be.autoservplus.cookies.domain.PreferencesCookies;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.WebUtils;

import java.util.Optional;

/**
 * Expose à toutes les vues l'état du choix cookies (F25).
 *
 * <p><b>La décision d'afficher le bandeau se prend au rendu, côté serveur.</b> Un
 * masquage effectue après coup en JavaScript ferait apparaître le bandeau une
 * fraction de seconde à chaque page, y compris pour un visiteur ayant déjà
 * répondu. L'afficher au serveur ou pas du tout supprime ce clignotement au lieu
 * de le corriger. C'est aussi ce qui permet à l'ensemble de fonctionner sans une
 * ligne de JavaScript.</p>
 *
 * <p>Passer par un {@code @ControllerAdvice} évite d'ajouter l'attribut dans chacun
 * des contrôleurs : le bandeau doit apparaître sur toutes les pages, publiques
 * comme authentifiées, et un contrôleur oublie serait une page sans bandeau,
 * défaut invisible en développement et fautif en production.</p>
 */
@ControllerAdvice
public class BandeauCookiesAdvice {

    static final String ATTRIBUT_CHOIX_EXPRIME = "choixCookiesExprime";
    static final String ATTRIBUT_PREFERENCES = "preferencesCookies";
    static final String ATTRIBUT_RETOUR = "uriRetourCookies";

    @ModelAttribute
    public void exposerEtatDesCookies(HttpServletRequest requete, Model modele) {
        if (ecritSaReponse(requete)) {
            return;
        }
        Optional<PreferencesCookies> choix = choixExprime(requete);
        modele.addAttribute(ATTRIBUT_CHOIX_EXPRIME, choix.isPresent());
        // Aucun choix connu : les finalités optionnelles sont presentées refusées.
        // Une case pre-cochée vaudrait consentement implicite, ce que l'Autorité de
        // Protection des Données refuse expressément.
        modele.addAttribute(ATTRIBUT_PREFERENCES, choix.orElseGet(PreferencesCookies::refusTotal));
        modele.addAttribute(ATTRIBUT_RETOUR, uriCourante(requete));
        if (choix.isEmpty() || porteUnFormulairePublic(requete)) {
            chargerLeJetonCsrf(requete);
        }
    }

    /**
     * La méthode retenue écrit sa réponse elle-même, JSON ou fichier, sans gabarit : aucun
     * bandeau à préparer, et surtout aucun jeton CSRF à charger. Le charger ouvrait une
     * session à chaque appel sans cookie de préférence, c'est-à-dire à chaque appel d'un
     * logiciel : une erreur JSON de l'API rendue par {@code /error}, une notification du
     * prestataire de paiement.
     */
    private static boolean ecritSaReponse(HttpServletRequest requete) {
        return requete.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod methode
                && (methode.hasMethodAnnotation(ResponseBody.class)
                || AnnotatedElementUtils.hasAnnotation(methode.getBeanType(), ResponseBody.class)
                || HttpEntity.class.isAssignableFrom(methode.getMethod().getReturnType()));
    }

    /** La méthode de contrôleur retenue pour la requête est marquée {@link FormulairePublic}. */
    private static boolean porteUnFormulairePublic(HttpServletRequest requete) {
        return requete.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod methode
                && methode.hasMethodAnnotation(FormulairePublic.class);
    }

    /**
     * Le jeton CSRF d'un formulaire n'est calculé qu'à sa première lecture. Pour un
     * visiteur sans session, cette lecture en crée une, ce que le conteneur refuse dès
     * que la réponse a commencé à partir : une page dont le premier formulaire venait
     * après 8 ko sortait tronquée, sans fin de document. Le jeton est donc lu ici, avant
     * le rendu, tant que la session peut encore naître. Seulement quand la page va
     * rendre un formulaire à ce visiteur : le bandeau, pour qui n'a pas encore choisi,
     * ou le formulaire d'une page marquée {@link FormulairePublic}. Une page de simple
     * lecture ne donne pas de session à qui a déjà choisi.
     */
    private static void chargerLeJetonCsrf(HttpServletRequest requete) {
        if (requete.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken jeton) {
            jeton.getToken();
        }
    }

    private Optional<PreferencesCookies> choixExprime(HttpServletRequest requete) {
        return Optional.ofNullable(WebUtils.getCookie(requete, PreferencesCookies.NOM_COOKIE))
                .flatMap(cookie -> PreferencesCookies.depuisValeurCookie(cookie.getValue()));
    }

    /**
     * Adresse à laquelle ramener le visiteur après son choix, pour qu'il reprenne sa
     * lecture où il l'avait laissée : le bandeau ne doit rien interrompre. La chaîne
     * de requête est conservée : sans elle, un choix exprime depuis une page de
     * résultats filtres renverrait sur la liste non filtrée.
     */
    private String uriCourante(HttpServletRequest requete) {
        String chemin = PageCourante.chemin(requete);
        String parametres = PageCourante.parametres(requete);
        return parametres == null ? chemin : chemin + "?" + parametres;
    }
}
