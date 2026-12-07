package be.autoservplus.identite.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.session.SessionInformationExpiredStrategy;

import java.io.IOException;

/**
 * Renvoi à la connexion d'une requête qui n'a plus de session valable, qu'elle demande une page
 * ou un fragment HTMX.
 *
 * <p>HTMX suit une redirection sans rien dire et place la réponse, ici la page de connexion
 * entière avec son en-tête et son pied, dans la zone qu'il devait rafraîchir. Une requête HTMX
 * reçoit donc l'en-tête {@code HX-Redirect}, que HTMX lit avant tout remplacement, et le
 * navigateur quitte la page pour la connexion. Le statut 401 dit à tout autre client que la
 * requête n'a pas abouti.</p>
 *
 * <p>La page où l'on était est gardée pour le retour après connexion : la requête est mise de
 * côté comme le fait Spring Security pour une page protégée, et
 * {@link DestinationApresConnexion} en tire la page, jamais le fragment.</p>
 */
public final class RenvoiALaConnexion {

    static final String EN_TETE_HTMX = "HX-Request";

    private static final String CONNEXION = "/connexion";

    /**
     * Session fermée par le registre : suspension, mot de passe changé, second facteur activé,
     * compte supprimé ailleurs. Le message ne dit pas la cause, la session fermée pouvant être
     * celle d'un tiers resté connecté sur un poste partagé.
     */
    private static final String SESSION_FERMEE = CONNEXION + "?session-fermee";

    private RenvoiALaConnexion() {
    }

    public static boolean estHtmx(HttpServletRequest requete) {
        return requete.getHeader(EN_TETE_HTMX) != null;
    }

    /**
     * Point d'entrée de la chaîne web : la redirection de toujours vers la connexion pour une
     * page, l'en-tête {@code HX-Redirect} pour un fragment. La requête est déjà mise de côté
     * par Spring Security quand il est appelé.
     */
    public static AuthenticationEntryPoint pointDEntree() {
        AuthenticationEntryPoint versLaConnexion = new LoginUrlAuthenticationEntryPoint(CONNEXION);
        return (requete, reponse, refus) -> {
            if (estHtmx(requete)) {
                versLaConnexionHtmx(requete, reponse, CONNEXION);
            } else {
                versLaConnexion.commence(requete, reponse, refus);
            }
        };
    }

    /**
     * Stratégie appelée sur une session que le registre a marquée fermée, après sa
     * déconnexion. La requête est mise de côté dans une session neuve, pour revenir à la page
     * après la connexion.
     */
    public static SessionInformationExpiredStrategy sessionFermee() {
        RequestCache requetes = new HttpSessionRequestCache();
        return evenement -> {
            HttpServletRequest requete = evenement.getRequest();
            HttpServletResponse reponse = evenement.getResponse();
            requetes.saveRequest(requete, reponse);
            if (estHtmx(requete)) {
                versLaConnexionHtmx(requete, reponse, SESSION_FERMEE);
            } else {
                reponse.sendRedirect(requete.getContextPath() + SESSION_FERMEE);
            }
        };
    }

    /** Renvoi d'une requête HTMX dont la session a disparu, quel que soit le refus qui l'a arrêtée. */
    public static void versLaConnexionHtmx(HttpServletRequest requete, HttpServletResponse reponse,
                                           String chemin) throws IOException {
        reponse.setHeader("HX-Redirect", requete.getContextPath() + chemin);
        reponse.setStatus(HttpStatus.UNAUTHORIZED.value());
        reponse.flushBuffer();
    }
}
