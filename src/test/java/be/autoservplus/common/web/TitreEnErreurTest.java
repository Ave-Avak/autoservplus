package be.autoservplus.common.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Le préfixe « Erreur : » du titre n'entre jamais dans une adresse. Un contrôleur Spring MVC
 * redirige par un nom « redirect:... » ou par une vue objet : les deux formes sont rendues
 * ici comme le fait le DispatcherServlet, et l'adresse produite est lue. Les redirections
 * écrites par response.sendRedirect, dans les filtres de connexion, ne passent pas par un
 * modèle.
 */
class TitreEnErreurTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final TitreEnErreur intercepteur = new TitreEnErreur(messages);

    @ParameterizedTest(name = "RedirectView en {0}")
    @EnumSource(value = HttpStatus.class, names = {"MOVED_PERMANENTLY", "FOUND", "SEE_OTHER"})
    @DisplayName("une vue de redirection objet part sans prefixeTitre dans l'adresse")
    void vueDeRedirection(HttpStatus statut) throws Exception {
        RedirectView redirection = new RedirectView("/accessoires/ref", true);
        redirection.setStatusCode(statut);
        ModelAndView vue = new ModelAndView(redirection);

        intercepteur.postHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), null, vue);

        assertThat(vue.getModel()).doesNotContainKey(TitreEnErreur.ATTRIBUT);
        assertThat(adresseRendue(redirection, vue)).isEqualTo("/accessoires/ref");
    }

    @Test
    @DisplayName("un nom redirect: part sans prefixeTitre dans l'adresse, même avec une erreur de formulaire")
    void nomDeRedirection() throws Exception {
        ModelAndView vue = new ModelAndView("redirect:/mes-rendez-vous");
        vue.addObject(BindingResult.MODEL_KEY_PREFIX + "rdv", resultatEnErreur());

        intercepteur.postHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), null, vue);

        assertThat(vue.getModel()).doesNotContainKey(TitreEnErreur.ATTRIBUT);
        // Le résolveur des vues fait d'un nom redirect: un RedirectView relatif au contexte.
        assertThat(adresseRendue(new RedirectView("/mes-rendez-vous", true), vue)).isEqualTo("/mes-rendez-vous");
    }

    @Test
    @DisplayName("une page rendue reçoit un préfixe vide sans erreur, « Erreur : » avec une erreur")
    void pageRendue() {
        when(messages.getMessage(eq("titre.erreur"), isNull(), any(Locale.class))).thenReturn("Erreur :");
        ModelAndView sansErreur = new ModelAndView("rendez-vous/rdv-formulaire");
        ModelAndView enErreur = new ModelAndView("rendez-vous/rdv-formulaire");
        enErreur.addObject(BindingResult.MODEL_KEY_PREFIX + "rdv", resultatEnErreur());

        intercepteur.postHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), null, sansErreur);
        intercepteur.postHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), null, enErreur);

        assertThat(sansErreur.getModel()).containsEntry(TitreEnErreur.ATTRIBUT, "");
        assertThat(enErreur.getModel()).containsEntry(TitreEnErreur.ATTRIBUT, "Erreur : ");
    }

    private static BindingResult resultatEnErreur() {
        BindingResult resultat = new BeanPropertyBindingResult(new Object(), "rdv");
        resultat.reject("obligatoire");
        return resultat;
    }

    private static String adresseRendue(RedirectView redirection, ModelAndView vue) throws Exception {
        MockHttpServletResponse reponse = new MockHttpServletResponse();
        redirection.render(vue.getModel(), new MockHttpServletRequest(), reponse);
        return reponse.getHeader(HttpHeaders.LOCATION);
    }
}
