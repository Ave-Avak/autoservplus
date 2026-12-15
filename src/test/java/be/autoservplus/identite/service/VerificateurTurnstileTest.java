package be.autoservplus.identite.service;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Verdict de Cloudflare et comportement en panne, sur serveur simulé.
 *
 * <p>Ce que le test d'intégration ne peut pas montrer : avec les clés de test, la
 * frontière rend le même résultat que Cloudflare réponde ou non, elle accepte dans
 * les deux cas. Seul un serveur simulé permet de distinguer « Cloudflare a validé » de
 * « Cloudflare n'a pas répondu ».</p>
 */
@DisplayName("Verification Turnstile")
class VerificateurTurnstileTest {

    private static final String SECRET = "1x0000000000000000000000000000000AA";
    private static final String JETON = "XXXX.DUMMY.TOKEN.XXXX";

    private MockRestServiceServer serveur;
    private VerificateurTurnstile verificateur;

    private void avecServeur() {
        RestClient.Builder constructeur = RestClient.builder()
                .baseUrl("https://challenges.cloudflare.com/turnstile/v0/siteverify");
        serveur = MockRestServiceServer.bindTo(constructeur).build();
        verificateur = new VerificateurTurnstile(constructeur.build(), SECRET);
    }

    @Test
    @DisplayName("réponse success=true : jeton accepté")
    void succes() {
        avecServeur();
        serveur.expect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"success\":true}", MediaType.APPLICATION_JSON));

        assertThat(verificateur.jetonValide(JETON, "203.0.113.9")).isTrue();
    }

    /**
     * Le cas qui compte : un jeton refusé doit être refusé. Sans ce test, une
     * implémentation qui accepterait tout passerait tous les autres.
     */
    @Test
    @DisplayName("réponse success=false : jeton refusé")
    void refus() {
        avecServeur();
        serveur.expect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"success\":false,\"error-codes\":[\"invalid-input-response\"]}",
                        MediaType.APPLICATION_JSON));

        assertThat(verificateur.jetonValide(JETON, null)).isFalse();
    }

    @Test
    @DisplayName("le secret et le jeton sont transmis, l'IP aussi quand elle est connue")
    void corpsDeLaRequete() {
        avecServeur();
        serveur.expect(method(HttpMethod.POST))
                .andExpect(content().string(Matchers.allOf(
                        Matchers.containsString("secret=" + SECRET),
                        Matchers.containsString("remoteip=203.0.113.9"))))
                .andRespond(withSuccess("{\"success\":true}", MediaType.APPLICATION_JSON));

        verificateur.jetonValide(JETON, "203.0.113.9");

        serveur.verify();
    }

    /**
     * Une panne de Cloudflare ne bloque pas l'inscription : les trois autres couches
     * restent en vigueur, et lui confier la disponibilité du site serait un choix,
     * pas une conséquence.
     */
    @Test
    @DisplayName("Cloudflare injoignable : la soumission passe")
    void panneAccepte() {
        avecServeur();
        serveur.expect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThat(verificateur.jetonValide(JETON, null)).isTrue();
    }

    /**
     * Un jeton absent signale un formulaire posté hors du navigateur, pas une panne :
     * il est refusé <b>sans appel</b>. Aucune attente n'est posée sur le serveur, donc
     * tout appel ferait échouer ce test.
     */
    @Test
    @DisplayName("jeton absent : refusé sans aucun appel")
    void absentSansAppel() {
        avecServeur();

        assertThat(verificateur.jetonValide(null, null)).isFalse();
        assertThat(verificateur.jetonValide("  ", null)).isFalse();

        serveur.verify();
    }
}
