package be.autoservplus.i18n.web;

import be.autoservplus.common.web.PageCourante;
import be.autoservplus.config.InternationalisationConfig;
import be.autoservplus.i18n.LanguesSupportees;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Locale;

/**
 * Expose à toutes les vues les liens du sélecteur de langue (F6).
 *
 * <p>Un {@code @ControllerAdvice} <b>sans restriction de type</b>, contrairement aux
 * compteurs de panier et de notifications qui sont volontairement bornés : ceux-là
 * n'ont de sens que dans un parcours, alors que le choix de la langue doit être
 * offert sur chaque page. Un écran oublie serait un cul-de-sac linguistique. On
 * pourrait y arriver en néerlandais et ne plus pouvoir en changer.</p>
 *
 * <p>Les adresses sont construites <b>au serveur</b> et non écrites dans le gabarit,
 * pour une raison que le bandeau cookies a déjà rencontrée : la chaîne de requête
 * doit être conservée. Un lien écrit {@code href="?lang=nl"} depuis une liste
 * filtrée ou paginée renverrait sur la première page non filtrée, changer de langue
 * ferait perdre sa place au visiteur.</p>
 *
 * <p>Aucun risque de redirection ouverte : ces adresses ne servent pas de cible de
 * redirection, elles pointent la page courante, et elles sont dérivées de la requête
 * elle-même et non d'un paramètre recopié.</p>
 */
@ControllerAdvice
public class SelecteurLangueAdvice {

    /**
     * Une langue proposée au sélecteur.
     *
     * @param code    etiquette de langue, employée pour {@code lang} et la clé i18n
     * @param cle     clé du libellé, écrit dans sa propre langue et non traduit
     * @param adresse page courante, dans cette langue
     * @param active  vrai pour la langue actuellement rendue
     */
    public record ChoixLangue(String code, String cle, String adresse, boolean active) {
    }

    @ModelAttribute
    public void exposerLeSelecteur(HttpServletRequest requete, Model modele) {
        Locale active = LocaleContextHolder.getLocale();
        modele.addAttribute("langueActive", active.getLanguage());
        modele.addAttribute("languesDisponibles", LanguesSupportees.admises().stream()
                .map(langue -> new ChoixLangue(
                        langue.getLanguage(),
                        "langue." + langue.getLanguage(),
                        pageCouranteEn(requete, langue.getLanguage()),
                        LanguesSupportees.estActive(active, langue)))
                .toList());
    }

    /**
     * Page courante avec le paramètre de langue remplacé. Le paramètre est
     * <b>remplacé</b> et non ajouté : sans cela, trois clics successifs produiraient
     * {@code ?lang=fr&lang=nl&lang=en}, dont seule la première valeur serait lue.
     * Le sélecteur cesserait de fonctionner après le premier usage.
     */
    private String pageCouranteEn(HttpServletRequest requete, String code) {
        try {
            return UriComponentsBuilder.fromPath(PageCourante.chemin(requete))
                    .query(PageCourante.parametres(requete))
                    .replaceQueryParam(InternationalisationConfig.PARAMETRE_LANGUE, code)
                    .build()
                    .toUriString();
        } catch (IllegalArgumentException chaineIllisible) {
            // La chaîne de requête vient du client : une valeur mal encodée ne doit
            // pas faire échouer le rendu de TOUTES les pages. Le lien perd alors les
            // paramètres, ce qui dégrade le confort sans casser la fonction.
            return PageCourante.chemin(requete)
                    + "?" + InternationalisationConfig.PARAMETRE_LANGUE + "=" + code;
        }
    }
}
