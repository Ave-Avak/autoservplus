package be.autoservplus.api.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Clé d'API : portées, expiration et révocation")
class ClefApiTest {

    private static final Instant MAINTENANT = Instant.parse("2026-12-02T10:00:00Z");

    private static ClefApi clef(Set<PorteeClefApi> portees, Instant expiration) {
        return new ClefApi("Logiciel de stock", "a".repeat(64), "asp_AbCd1234", 60, portees, expiration, UUID.randomUUID());
    }

    @Test
    @DisplayName("une clé d'écriture seule n'autorise pas la suppression")
    void porteesChoisiesALaCreation() {
        ClefApi clef = clef(Set.of(PorteeClefApi.ECRITURE), null);

        assertThat(clef.autorise(PorteeClefApi.ECRITURE)).isTrue();
        assertThat(clef.autorise(PorteeClefApi.SUPPRESSION)).isFalse();
        assertThat(clef.portees()).containsExactly(PorteeClefApi.ECRITURE);
        assertThat(clef.getReference()).isNotNull();
    }

    @Test
    @DisplayName("une clé sans portée, sans libellé ou sans quota est refusée")
    void creationRefusee() {
        assertThatThrownBy(() -> clef(Set.of(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClefApi(" ", "a".repeat(64), "asp_AbCd1234", 60,
                Set.of(PorteeClefApi.ECRITURE), null, UUID.randomUUID())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClefApi("Stock", "a".repeat(64), "asp_AbCd1234", 0,
                Set.of(PorteeClefApi.ECRITURE), null, UUID.randomUUID())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("une clé expirée n'est plus utilisable, à l'instant même de l'expiration")
    void expiration() {
        ClefApi clef = clef(Set.of(PorteeClefApi.ECRITURE), MAINTENANT);

        assertThat(clef.estUtilisable(MAINTENANT.minusSeconds(1))).isTrue();
        assertThat(clef.estUtilisable(MAINTENANT)).isFalse();
    }

    @Test
    @DisplayName("révoquer deux fois garde la première date et le premier auteur")
    void revocation() {
        ClefApi clef = clef(Set.of(PorteeClefApi.ECRITURE, PorteeClefApi.SUPPRESSION), null);

        clef.revoquer(MAINTENANT, "gerant@exemple.be");
        clef.revoquer(MAINTENANT.plusSeconds(60), "autre@exemple.be");

        assertThat(clef.estUtilisable(MAINTENANT)).isFalse();
        assertThat(clef.isActif()).isFalse();
        assertThat(clef.getRevoqueeLe()).isEqualTo(MAINTENANT);
        assertThat(clef.getRevoqueePar()).isEqualTo("gerant@exemple.be");
    }
}
