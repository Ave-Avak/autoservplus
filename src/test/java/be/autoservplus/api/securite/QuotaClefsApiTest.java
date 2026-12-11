package be.autoservplus.api.securite;

import be.autoservplus.api.domain.PorteeClefApi;
import be.autoservplus.common.debit.PlafondDepasseException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Quota par clé d'API")
class QuotaClefsApiTest {

    /** Horloge que le test avance à la main. */
    private static final class HorlogeReglable extends Clock {
        private Instant instant = Instant.parse("2026-12-02T10:00:00Z");

        void avancer(Duration duree) {
            instant = instant.plus(duree);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    private final HorlogeReglable horloge = new HorlogeReglable();
    private final QuotaClefsApi quota = new QuotaClefsApi(horloge);

    private static ClefReconnue clef(int quotaMinute) {
        return new ClefReconnue(UUID.randomUUID(), "asp_AbCd1234", Set.of(PorteeClefApi.ECRITURE), quotaMinute);
    }

    @Test
    @DisplayName("une clé épuise son quota de la minute, puis le retrouve")
    void quotaDeLaClef() {
        ClefReconnue clef = clef(2);
        quota.consommer(clef);
        quota.consommer(clef);

        assertThatThrownBy(() -> quota.consommer(clef))
                .isInstanceOfSatisfying(PlafondDepasseException.class, refus ->
                        Assertions.assertThat(refus.secondesAvantNouvelEssai()).isBetween(1L, 60L));

        horloge.avancer(Duration.ofMinutes(1));
        assertThatCode(() -> quota.consommer(clef)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("chaque clé a son seau et son quota")
    void clefsIndependantes() {
        ClefReconnue petite = clef(1);
        ClefReconnue grande = clef(3);
        quota.consommer(petite);

        assertThatThrownBy(() -> quota.consommer(petite)).isInstanceOf(PlafondDepasseException.class);
        assertThatCode(() -> {
            quota.consommer(grande);
            quota.consommer(grande);
            quota.consommer(grande);
        }).doesNotThrowAnyException();
    }
}
