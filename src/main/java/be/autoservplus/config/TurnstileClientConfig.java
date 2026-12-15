package be.autoservplus.config;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Client HTTP de la vérification Turnstile.
 *
 * <p>Même forme que pour Mollie et la vérification de compromission : un
 * {@code RestClient} déjà armé, adresse et délais décidés une fois.</p>
 *
 * <p>La configuration entière dépend de {@code cle-secrete}. Sans elle, ni ce client
 * ni {@code VerificateurTurnstile} n'existent, et le widget n'est pas rendu : le site
 * fonctionne sur ses trois autres couches. Une clé absente est un déploiement sans
 * Turnstile, pas un déploiement casse.</p>
 */
@Configuration
@SiTurnstileConfigure
public class TurnstileClientConfig {

    private static final String URL_VERIFICATION =
            "https://challenges.cloudflare.com/turnstile/v0/siteverify";

    /**
     * Trois secondes. Plus court que les cinq du paiement (le visiteur attend devant
     * un formulaire) mais plus long que les deux de la vérification de compromission,
     * celle-ci étant un supplément quand Turnstile est une étape du parcours.
     */
    public static final Duration DELAI_MAXIMUM = Duration.ofSeconds(3);

    @Bean
    public RestClient clientTurnstile() {
        return RestClient.builder()
                .baseUrl(URL_VERIFICATION)
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        .build(ClientHttpRequestFactorySettings.defaults()
                                .withConnectTimeout(DELAI_MAXIMUM)
                                .withReadTimeout(DELAI_MAXIMUM)))
                .build();
    }
}
