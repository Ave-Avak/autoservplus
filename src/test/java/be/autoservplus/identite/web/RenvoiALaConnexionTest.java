package be.autoservplus.identite.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.web.session.SessionInformationExpiredEvent;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Renvoi à la connexion d'une page ou d'un fragment HTMX")
class RenvoiALaConnexionTest {

    private static MockHttpServletRequest htmx(String chemin) {
        MockHttpServletRequest requete = new MockHttpServletRequest("GET", chemin);
        requete.addHeader("HX-Request", "true");
        return requete;
    }

    private static SessionInformationExpiredEvent fermeture(MockHttpServletRequest requete,
                                                           MockHttpServletResponse reponse) {
        return new SessionInformationExpiredEvent(new SessionInformation("membre", "s1", new Date()), requete, reponse);
    }

    @Test
    @DisplayName("session fermée, page : redirection vers la connexion avec le message, la page mise de côté")
    void sessionFermeePage() throws Exception {
        MockHttpServletRequest requete = new MockHttpServletRequest("GET", "/commandes");
        MockHttpServletResponse reponse = new MockHttpServletResponse();

        RenvoiALaConnexion.sessionFermee().onExpiredSessionDetected(fermeture(requete, reponse));

        assertThat(reponse.getRedirectedUrl()).isEqualTo("/connexion?session-fermee");
        assertThat(reponse.getHeader("HX-Redirect")).isNull();
        assertThat(requete.getSession(false)).as("requête mise de côté dans une session neuve").isNotNull();
    }

    @Test
    @DisplayName("session fermée, fragment HTMX : 401 et HX-Redirect, aucune redirection que HTMX suivrait")
    void sessionFermeeHtmx() throws Exception {
        MockHttpServletRequest requete = htmx("/notifications/compteur");
        requete.setContextPath("/garage");
        requete.setRequestURI("/garage/notifications/compteur");
        MockHttpServletResponse reponse = new MockHttpServletResponse();

        RenvoiALaConnexion.sessionFermee().onExpiredSessionDetected(fermeture(requete, reponse));

        assertThat(reponse.getStatus()).isEqualTo(401);
        assertThat(reponse.getHeader("HX-Redirect")).isEqualTo("/garage/connexion?session-fermee");
        assertThat(reponse.getRedirectedUrl()).isNull();
    }

    @Test
    @DisplayName("point d'entrée : HX-Redirect pour HTMX, la redirection habituelle pour une page")
    void pointDEntree() throws Exception {
        MockHttpServletResponse fragment = new MockHttpServletResponse();
        RenvoiALaConnexion.pointDEntree().commence(htmx("/commandes"), fragment,
                new InsufficientAuthenticationException("anonyme"));
        assertThat(fragment.getStatus()).isEqualTo(401);
        assertThat(fragment.getHeader("HX-Redirect")).isEqualTo("/connexion");
        assertThat(fragment.getRedirectedUrl()).isNull();

        MockHttpServletResponse page = new MockHttpServletResponse();
        RenvoiALaConnexion.pointDEntree().commence(new MockHttpServletRequest("GET", "/commandes"), page,
                new InsufficientAuthenticationException("anonyme"));
        assertThat(page.getRedirectedUrl()).endsWith("/connexion");
        assertThat(page.getHeader("HX-Redirect")).isNull();
    }
}
