package be.autoservplus.api.securite;

import be.autoservplus.api.domain.ClefApi;
import be.autoservplus.api.domain.PorteeClefApi;
import be.autoservplus.api.repository.ClefApiRepository;
import be.autoservplus.api.service.ClefsApiService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Reconnaissance d'une clé d'API : forme, révocation, expiration, dernière utilisation")
class ReconnaissanceClefsApiTest {

    private static final Instant MAINTENANT = Instant.parse("2026-12-02T10:00:00Z");
    private static final String CLEF = "asp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8S9t0U1v";

    private ClefApiRepository depot;
    private ReconnaissanceClefsApi reconnaissance;

    @BeforeEach
    void preparer() {
        depot = mock(ClefApiRepository.class);
        reconnaissance = new ReconnaissanceClefsApi(depot, Clock.fixed(MAINTENANT, ZoneOffset.UTC));
    }

    private ClefApi enBase(Instant expiration) {
        ClefApi clef = new ClefApi("Stock", ClefsApiService.empreinte(CLEF), CLEF.substring(0, 12), 60,
                Set.of(PorteeClefApi.ECRITURE), expiration, UUID.randomUUID());
        when(depot.findByEmpreinte(ClefsApiService.empreinte(CLEF))).thenReturn(Optional.of(clef));
        return clef;
    }

    @Test
    @DisplayName("une chaîne qui n'a pas la forme d'une clé est refusée sans lecture en base")
    void formeRefusee() {
        for (String candidate : new String[]{null, "", "asp_court", CLEF + "x", "ghp_" + CLEF.substring(4),
                CLEF.replace('A', '!')}) {
            assertThat(reconnaissance.reconnaitre(candidate)).as(String.valueOf(candidate)).isEmpty();
        }
        verify(depot, never()).findByEmpreinte(anyString());
    }

    @Test
    @DisplayName("une clé active est reconnue par son empreinte, avec ses portées et son quota")
    void clefActive() {
        ClefApi clef = enBase(null);

        Optional<ClefReconnue> reconnue = reconnaissance.reconnaitre(CLEF);

        assertThat(reconnue).contains(new ClefReconnue(clef.getReference(), CLEF.substring(0, 12),
                Set.of(PorteeClefApi.ECRITURE), 60));
    }

    @Test
    @DisplayName("une clé inconnue, révoquée ou expirée n'est pas reconnue, et rien n'est écrit")
    void clefRefusee() {
        assertThat(reconnaissance.reconnaitre(CLEF)).as("inconnue").isEmpty();

        enBase(null).revoquer(MAINTENANT.minusSeconds(1), "gerant@exemple.be");
        assertThat(reconnaissance.reconnaitre(CLEF)).as("révoquée").isEmpty();

        enBase(MAINTENANT);
        assertThat(reconnaissance.reconnaitre(CLEF)).as("expirée").isEmpty();

        verify(depot, never()).noterUtilisation(any(), any(), any());
    }

    @Test
    @DisplayName("la dernière utilisation s'écrit à la première requête, puis au plus une fois par minute")
    void derniereUtilisationParMinute() {
        ClefApi clef = enBase(null);

        reconnaissance.reconnaitre(CLEF);
        verify(depot).noterUtilisation(any(), eq(MAINTENANT), eq(MAINTENANT.minusSeconds(60)));

        ReflectionTestUtils.setField(clef, "derniereUtilisation", MAINTENANT.minusSeconds(59));
        reconnaissance.reconnaitre(CLEF);
        verify(depot).noterUtilisation(any(), any(), any());

        ReflectionTestUtils.setField(clef, "derniereUtilisation", MAINTENANT.minusSeconds(60));
        reconnaissance.reconnaitre(CLEF);
        verify(depot, Mockito.times(2)).noterUtilisation(any(), any(), any());
    }

    @Test
    @DisplayName("l'échec de l'écriture de la dernière utilisation ne refuse pas la clé")
    void ecritureEnEchec() {
        enBase(null);
        when(depot.noterUtilisation(any(), any(), any())).thenThrow(new QueryTimeoutException("base lente"));

        assertThat(reconnaissance.reconnaitre(CLEF)).isPresent();
    }
}
