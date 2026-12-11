package be.autoservplus.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Fournit une horloge injectable plutôt que des appels directs a Instant.now().
 *
 * <p>Les services qui dépendent du temps peuvent ainsi être testes de façon
 * déterministe, en substituant une horloge figée.</p>
 */
@Configuration
public class HorlogeConfig {

    @Bean
    public Clock horloge() {
        return Clock.systemUTC();
    }
}
