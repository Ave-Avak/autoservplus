package be.autoservplus.common.web;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.util.HtmlUtils;

import java.util.regex.Pattern;

/**
 * Un identifiant ne se coupe jamais à la ligne : numéro de commande, de dossier ou de
 * rendez-vous (« CMD-2026-0001 »), plaque (« 1-ABC-123 »). À 320 px, un titre coupait le
 * numéro à son tiret, « CMD- » sur une ligne et « 2026-0001 » sur la suivante.
 *
 * <p>Le texte est échappé, puis chaque identifiant entouré d'un élément {@code identifiant}
 * que la feuille de style garde sur une ligne. Les gabarits l'emploient en
 * {@code th:utext="${identifiants.html(...)}"} : l'échappement vient d'abord, une valeur
 * saisie par un client (marque, modèle) ne peut donc pas injecter de balise. Tiret insécable
 * écarté : le numéro copié depuis la page ne se retrouvait plus dans une recherche.</p>
 *
 * <p>Fourni à chaque page comme attribut du modèle : Thymeleaf 3.1 refuse la référence à un
 * composant ({@code @identifiants}) dans {@code th:utext}.</p>
 *
 * <p>Est un identifiant une suite de majuscules et de chiffres reliés par des tirets, qui
 * contient au moins un chiffre. Les mots composés en minuscules (« rendez-vous ») ne le sont
 * pas : ils peuvent se couper à leur tiret.</p>
 */
@ControllerAdvice
public class IdentifiantsInsecables {

    private static final Pattern IDENTIFIANT = Pattern.compile(
            "(?<![\\p{L}\\p{N}-])(?=[A-Z0-9-]*\\d)[A-Z0-9]+(?:-[A-Z0-9]+)+(?![\\p{L}\\p{N}-])");

    @ModelAttribute("identifiants")
    public IdentifiantsInsecables pourLesGabarits() {
        return this;
    }

    /** Le texte échappé pour le HTML, chaque identifiant dans un élément qui ne se coupe pas. */
    public String html(String texte) {
        if (texte == null) {
            return "";
        }
        return IDENTIFIANT.matcher(HtmlUtils.htmlEscape(texte, "UTF-8"))
                .replaceAll("<span class=\"identifiant\">$0</span>");
    }
}
