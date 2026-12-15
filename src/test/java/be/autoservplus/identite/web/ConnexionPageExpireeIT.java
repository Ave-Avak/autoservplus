package be.autoservplus.identite.web;

import be.autoservplus.support.SocleIntegration;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Locale;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Formulaire de connexion resté ouvert : jeton CSRF expiré (intégration)")
class ConnexionPageExpireeIT extends SocleIntegration {

    @Autowired private MockMvc mvc;

    @Test
    @DisplayName("connexion envoyée sans jeton valide : renvoi à une page de connexion neuve, pas de 403")
    void connexionSansJeton() throws Exception {
        mvc.perform(post("/connexion").param("username", "marie@exemple.be").param("password", "peu-importe"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/connexion?expiree"));
        mvc.perform(post("/connexion").with(csrf().useInvalidToken())
                        .param("username", "marie@exemple.be").param("password", "peu-importe"))
                .andExpect(redirectedUrl("/connexion?expiree"));
    }

    @Test
    @DisplayName("la page de connexion dit que la page a expiré, dans la langue de l'écran")
    void messageTraduit() throws Exception {
        mvc.perform(get("/connexion").param("expiree", "").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("La page a expiré. Reconnectez-vous.")));
        mvc.perform(get("/connexion").param("expiree", "").locale(Locale.forLanguageTag("nl")))
                .andExpect(content().string(containsString("De pagina is verlopen. Meld u opnieuw aan.")));
        mvc.perform(get("/connexion").locale(Locale.FRENCH))
                .andExpect(content().string(Matchers.not(containsString("La page a expiré"))));
    }

    @Test
    @DisplayName("la protection reste entière : un autre formulaire sans jeton garde son 403")
    void autreFormulaireSansJeton() throws Exception {
        mvc.perform(post("/mot-de-passe/oublie").param("email", "marie@exemple.be"))
                .andExpect(status().isForbidden());
    }
}
