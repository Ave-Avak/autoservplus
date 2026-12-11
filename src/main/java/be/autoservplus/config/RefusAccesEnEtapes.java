package be.autoservplus.config;

import be.autoservplus.identite.web.AuthentificationPartielle;
import be.autoservplus.identite.web.EtapeConnexion;
import be.autoservplus.identite.web.RenvoiALaConnexion;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;

import java.io.IOException;

/**
 * Un refus d'accès pendant une connexion partielle renvoie à l'étape en cours.
 *
 * <p>Le refus lui-même est déjà acquis : la connexion partielle n'a aucune autorité, et
 * {@code AuthentificationAboutie} l'ecarte des routes authentifiées. Ce gestionnaire ne
 * décide rien, il oriente : un 403 brut laisserait l'utilisateur devant une page
 * d'erreur, sans savoir qu'il lui reste un code à saisir. Tout autre refus suit le
 * comportement par défaut.</p>
 */
public class RefusAccesEnEtapes implements AccessDeniedHandler {

    private static final String CONNEXION = "/connexion";

    private final AccessDeniedHandler parDefaut = new AccessDeniedHandlerImpl();

    @Override
    public void handle(HttpServletRequest requete, HttpServletResponse reponse,
                       AccessDeniedException refus) throws IOException, ServletException {
        Authentication authentification = SecurityContextHolder.getContext().getAuthentication();
        if (authentification instanceof AuthentificationPartielle) {
            reponse.sendRedirect(requete.getContextPath() + EtapeConnexion.PREFIXE);
            return;
        }
        // Envoi HTMX après l'expiration de la session : le jeton CSRF est parti avec elle, et
        // le 403 qui suivrait ne s'affiche pas, HTMX ne remplaçant rien sur une erreur. Le
        // navigateur est renvoyé à la connexion, le refus restant entier.
        if (refus instanceof CsrfException && RenvoiALaConnexion.estHtmx(requete)
                && (authentification == null || authentification instanceof AnonymousAuthenticationToken)) {
            RenvoiALaConnexion.versLaConnexionHtmx(requete, reponse, CONNEXION);
            return;
        }
        // Formulaire de connexion resté ouvert : la session qui portait son jeton CSRF a
        // expiré, et l'envoi est refusé. La protection reste entière, le jeton n'est ni
        // ignoré ni rejoué : le visiteur est renvoyé à une page de connexion neuve, qui lui
        // dit pourquoi, au lieu d'un 403 sans explication. Tout autre envoi sans jeton
        // valide garde son 403.
        if (refus instanceof CsrfException && "POST".equals(requete.getMethod())
                && (requete.getContextPath() + CONNEXION).equals(requete.getRequestURI())) {
            reponse.sendRedirect(requete.getContextPath() + CONNEXION + "?expiree");
            return;
        }
        parDefaut.handle(requete, reponse, refus);
    }
}
