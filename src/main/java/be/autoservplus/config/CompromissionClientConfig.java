package be.autoservplus.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Client HTTP de la vérification des mots de passe compromis.
 *
 * <p>Un {@code RestClient} déjà arme plutôt qu'un {@code Builder}, comme pour Mollie :
 * l'adresse et les délais sont décidés ici, une fois, et le service appelant ne peut
 * pas les contredire.</p>
 *
 * <p><b>Deux secondes</b>, et non les cinq de la passerelle de paiement : le visiteur
 * attend devant un formulaire, et cette vérification est un supplément. Elle doit
 * renoncer vite plutôt que de faire patienter.</p>
 *
 * <p>Aucune clé d'API : l'interface de plage de Have I Been Pwned est ouverte. Rien a
 * configurer, rien à protéger, rien à faire fuiter.</p>
 */
@Configuration
@ConditionalOnProperty(name = "autoservplus.securite.compromission.activee",
        havingValue = "true", matchIfMissing = true)
public class CompromissionClientConfig {

    private static final String URL_API = "https://api.pwnedpasswords.com";

    /** Délai au-delà duquel la vérification est abandonnée sans refuser le mot de passe. */
    public static final Duration DELAI_MAXIMUM = Duration.ofSeconds(2);

    @Bean
    public RestClient clientCompromission() {
        return RestClient.builder()
                .baseUrl(URL_API)
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        .build(ClientHttpRequestFactorySettings.defaults()
                                .withConnectTimeout(DELAI_MAXIMUM)
                                .withReadTimeout(DELAI_MAXIMUM)))
                // Demande au service de ne pas compléter sa réponse par du bruit : le
                // k-anonymat protège déjà, cet en-tête évite d'avoir à trier.
                .defaultHeader("Add-Padding", "false")
                .defaultHeader(HttpHeaders.USER_AGENT, "AutoServPlus")
                .build();
    }
}
