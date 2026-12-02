package be.autoservplus.cookies.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@DisplayName("Bandeau des cookies : rien pour une réponse sans page, donc aucune session ouverte par un appel d'API")
class BandeauCookiesAdviceTest {

    private final BandeauCookiesAdvice conseil = new BandeauCookiesAdvice();

    @Controller
    static class Pages {
        public String page() {
            return "page";
        }

        @ResponseBody
        public String corps() {
            return "{}";
        }

        public ResponseEntity<String> entite() {
            return ResponseEntity.ok("{}");
        }
    }

    @RestController
    static class Api {
        public String ressource() {
            return "{}";
        }
    }

    /** Requête sans cookie de préférence, avec le jeton CSRF différé que pose la chaîne du site. */
    private static MockHttpServletRequest requete(Object controleur, String methode, CsrfToken jeton)
            throws NoSuchMethodException {
        MockHttpServletRequest requete = new MockHttpServletRequest("GET", "/quelque-part");
        requete.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
                new HandlerMethod(controleur, controleur.getClass().getMethod(methode)));
        requete.setAttribute(CsrfToken.class.getName(), jeton);
        return requete;
    }

    @Test
    @DisplayName("une page sans choix exprimé charge le jeton CSRF du bandeau")
    void pageAvecBandeau() throws Exception {
        CsrfToken jeton = mock(CsrfToken.class);
        Model modele = new ExtendedModelMap();

        conseil.exposerEtatDesCookies(requete(new Pages(), "page", jeton), modele);

        verify(jeton).getToken();
        assertThat(modele.getAttribute(BandeauCookiesAdvice.ATTRIBUT_CHOIX_EXPRIME)).isEqualTo(false);
    }

    @Test
    @DisplayName("une réponse @ResponseBody, d'un @RestController ou en ResponseEntity ne charge aucun jeton : aucune session")
    void reponseSansPage() throws Exception {
        CsrfToken jeton = mock(CsrfToken.class);
        Model modele = new ExtendedModelMap();

        conseil.exposerEtatDesCookies(requete(new Pages(), "corps", jeton), modele);
        conseil.exposerEtatDesCookies(requete(new Pages(), "entite", jeton), modele);
        conseil.exposerEtatDesCookies(requete(new Api(), "ressource", jeton), modele);

        verify(jeton, never()).getToken();
        assertThat(modele.asMap()).isEmpty();
    }
}
