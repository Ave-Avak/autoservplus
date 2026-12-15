package be.autoservplus.cookies.web;

import be.autoservplus.common.web.FormulairePublic;
import be.autoservplus.cookies.domain.PreferencesCookies;
import be.autoservplus.cookies.service.PreferencesCookiesService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.regex.Pattern;

/**
 * Bandeau de consentement aux cookies et gestion permanente des préférences (F25).
 *
 * <p><b>Aucun JavaScript.</b> Le bandeau est un formulaire, l'écran « Personnaliser »
 * un élément {@code <details>} natif. Ce choix répond à trois contraintes à la fois :
 * la politique de sécurité du contenu n'autorise que {@code 'self'} pour les scripts
 * et interdit tout script en ligne. Un bandeau pilote par JavaScript disparaît pour
 * qui le desactive, alors que le consentement doit pouvoir être exprimé par tous. Et
 * {@code <details>}/{@code <summary>} est nativement navigable au clavier, là où une
 * boîte de dialogue maison demanderait de réimplémenter la gestion du focus. La
 * politique de sécurité n'a donc pas eu à être assouplie.</p>
 *
 * <p><b>Le cookie est posé par le serveur</b>, jamais par le navigateur : c'est ce qui
 * garantit que ses attributs (durée, portée, {@code SameSite}) sont ceux decrits
 * ici et pas ceux d'un script qu'on aurait oublié de mettre à jour.</p>
 */
@Controller
public class PreferencesCookiesController {

    private static final String ACTION_ACCEPTER = "accepter";
    private static final String ACTION_REFUSER = "refuser";

    /**
     * Adresses de retour acceptées : un chemin local, rien d'autre. Sans ce filtre,
     * le champ caché {@code retour} offrirait une redirection ouverte : un lien
     * fabriqué renverrait le visiteur vers un site tiers depuis une adresse
     * AutoServ+, ce qui est le point de départ classique d'un hameconnage.
     */
    private static final Pattern RETOUR_LOCAL = Pattern.compile("/[A-Za-z0-9._~!$&'()*+,;=:@%/?-]*");

    private static final String DESTINATION_PAR_DEFAUT = "/";

    private final PreferencesCookiesService service;
    private final MessageSource messages;

    public PreferencesCookiesController(PreferencesCookiesService service, MessageSource messages) {
        this.service = service;
        this.messages = messages;
    }

    /**
     * Écran « Gérer mes cookies », atteignable en permanence depuis le pied de page.
     * Une page plutôt qu'une boîte reouverte par script : elle reste accessible sans
     * JavaScript, se met en favori et se cite dans la politique de confidentialité.
     */
    @FormulairePublic
    @GetMapping("/cookies")
    public String preferences(@RequestParam(name = "enregistre", required = false) String enregistre,
                              Model modele) {
        modele.addAttribute("titre", msg("cookies.page.titre"));
        modele.addAttribute("choixEnregistre", enregistre != null);
        return "cookies/preferences";
    }

    /**
     * Enregistre le choix : cookie de préférence dans tous les cas, preuve en base
     * si le visiteur est connecté.
     *
     * <p>Les trois actions du bandeau arrivent ici. « Tout accepter » et « Tout
     * refuser » sont symetriques (même chemin, même coût, une seule pression)
     * parce que refuser doit être aussi simple qu'accepter.</p>
     */
    @PostMapping("/cookies/preferences")
    public String enregistrer(@RequestParam(name = "action", required = false) String action,
                              @RequestParam(name = "analytique", defaultValue = "false") boolean analytique,
                              @RequestParam(name = "marketing", defaultValue = "false") boolean marketing,
                              @RequestParam(name = "retour", required = false) String retour,
                              @AuthenticationPrincipal UserDetails membre,
                              HttpServletRequest requete,
                              HttpServletResponse reponse) {
        PreferencesCookies choix = choix(action, analytique, marketing);
        deposerCookie(choix, requete, reponse);
        service.enregistrer(membre == null ? null : membre.getUsername(), choix,
                requete.getRemoteAddr());
        return "redirect:" + destination(retour);
    }

    private PreferencesCookies choix(String action, boolean analytique, boolean marketing) {
        return switch (action == null ? "" : action) {
            case ACTION_ACCEPTER -> PreferencesCookies.acceptationTotale();
            case ACTION_REFUSER -> PreferencesCookies.refusTotal();
            // « Personnaliser », et tout envoi dont l'action est absente ou inconnue :
            // seules les cases effectivement cochées sont retenues. Une action que le
            // serveur ne reconnaît pas ne doit jamais accorder plus que ce qui a été
            // demande explicitement.
            default -> new PreferencesCookies(analytique, marketing);
        };
    }

    /**
     * Dépose le cookie de préférence.
     *
     * <p>{@code HttpOnly} est actif : aucun script n'a besoin de lire ce cookie,
     * puisque c'est le serveur qui décide du rendu du bandeau, et, le jour où des
     * traceurs existeront, qui decidera aussi de les servir ou non. Un cookie
     * inaccessible au JavaScript est hors de portée d'une injection de script.</p>
     *
     * <p>{@code Secure} suit le protocole réel de la requête au lieu d'être forcé :
     * un cookie {@code Secure} émis en HTTP simple est ignoré par le navigateur, le
     * choix ne serait jamais memorise et le bandeau reviendrait à chaque page sur le
     * poste de développement. En production, derrière HTTPS, l'attribut est posé.</p>
     *
     * <p><b>{@code SameSite=Lax} et non {@code Strict}.</b> {@code Strict} n'envoie
     * pas le cookie lors d'une navigation entrante depuis un autre site : un résultat
     * de moteur de recherche, un lien dans un courriel. Le serveur ne verrait alors
     * aucune préférence et réafficherait le bandeau à quelqu'un qui a déjà répondu, y
     * compris à quelqu'un qui a <b>refusé</b> : redemander sans fin à qui a dit non
     * est précisément le procede que l'Autorité de Protection des Données qualifie de
     * pratique manipulatrice. {@code Lax} accompagne la navigation de premier niveau
     * et reste bloqué en contexte tiers, ce qui est le réglage attendu d'un cookie de
     * préférence : {@code Strict} relève du cookie de session, dont l'enjeu est
     * l'usurpation, pas la mémoire d'un choix.</p>
     */
    private void deposerCookie(PreferencesCookies choix, HttpServletRequest requete,
                               HttpServletResponse reponse) {
        ResponseCookie cookie = ResponseCookie.from(PreferencesCookies.NOM_COOKIE,
                        choix.versValeurCookie())
                .path("/")
                .maxAge(service.dureeDeMemorisation())
                .httpOnly(true)
                .secure(requete.isSecure())
                .sameSite("Lax")
                .build();
        reponse.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String destination(String retour) {
        if (retour == null || retour.startsWith("//") || retour.startsWith("/\\")
                || !RETOUR_LOCAL.matcher(retour).matches()) {
            return DESTINATION_PAR_DEFAUT;
        }
        return retour;
    }

    private String msg(String cle) {
        return messages.getMessage(cle, null, LocaleContextHolder.getLocale());
    }
}
