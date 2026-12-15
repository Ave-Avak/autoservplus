package be.autoservplus.api.service;

import be.autoservplus.api.domain.ClefApi;
import be.autoservplus.api.domain.PorteeClefApi;
import be.autoservplus.api.repository.ClefApiRepository;
import be.autoservplus.api.service.dto.ClefCreee;
import be.autoservplus.support.FuseauxDeTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Clés d'API : création et révocation")
class ClefsApiServiceTest {

    private static final Instant MAINTENANT = Instant.parse("2026-12-02T10:00:00Z");

    private ClefApiRepository clefs;
    private ClefsApiService service;

    @BeforeEach
    void preparer() {
        clefs = mock(ClefApiRepository.class);
        when(clefs.saveAndFlush(any(ClefApi.class))).thenAnswer(appel -> appel.getArgument(0));
        service = new ClefsApiService(clefs, Clock.fixed(MAINTENANT, ZoneOffset.UTC), FuseauxDeTest.bruxelles());
    }

    @Test
    @DisplayName("la clé en clair n'est rendue qu'au retour de la création, la ligne n'en garde que l'empreinte et le début")
    void creation() throws Exception {
        UUID jeton = UUID.randomUUID();
        ClefCreee creee = service.creer("  Logiciel de stock ", Set.of(PorteeClefApi.ECRITURE), jeton);

        ArgumentCaptor<ClefApi> enregistree = ArgumentCaptor.forClass(ClefApi.class);
        verify(clefs).saveAndFlush(enregistree.capture());
        String enClair = creee.clefEnClair();
        assertThat(enClair).startsWith("asp_").hasSize(47).matches("asp_[A-Za-z0-9_-]{43}");
        assertThat(enregistree.getValue().getEmpreinte()).isEqualTo(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(enClair.getBytes(StandardCharsets.UTF_8))));
        assertThat(enregistree.getValue().getPrefixe()).isEqualTo(enClair.substring(0, 12));
        assertThat(enregistree.getValue().getLibelle()).isEqualTo("Logiciel de stock");
        assertThat(enregistree.getValue().getJetonCreation()).isEqualTo(jeton);
        assertThat(creee.clef().portees()).containsExactly(PorteeClefApi.ECRITURE);
        assertThat(creee.toString()).doesNotContain(enClair);
    }

    @Test
    @DisplayName("deux créations donnent deux clés différentes")
    void clesDistinctes() {
        String premiere = service.creer("A", Set.of(PorteeClefApi.ECRITURE), UUID.randomUUID()).clefEnClair();
        String seconde = service.creer("B", Set.of(PorteeClefApi.ECRITURE), UUID.randomUUID()).clefEnClair();

        assertThat(premiere).isNotEqualTo(seconde);
    }

    @Test
    @DisplayName("un jeton déjà utilisé ne crée aucune clé")
    void jetonDejaUtilise() {
        UUID jeton = UUID.randomUUID();
        when(clefs.existsByJetonCreation(jeton)).thenReturn(true);

        assertThatThrownBy(() -> service.creer("Stock", Set.of(PorteeClefApi.ECRITURE), jeton))
                .isInstanceOf(ClefDejaCreeeException.class);
        verify(clefs, never()).saveAndFlush(any(ClefApi.class));
    }

    @Test
    @DisplayName("deux envois simultanés du même jeton : la contrainte d'unicité donne le même refus")
    void jetonEnDoubleALInsertion() {
        when(clefs.saveAndFlush(any(ClefApi.class))).thenThrow(new DataIntegrityViolationException(
                "duplicate key value violates unique constraint \"uq_clef_api_jeton_creation\""));

        assertThatThrownBy(() -> service.creer("Stock", Set.of(PorteeClefApi.ECRITURE), UUID.randomUUID()))
                .isInstanceOf(ClefDejaCreeeException.class);
    }

    @Test
    @DisplayName("une autre violation d'intégrité n'est pas prise pour un second envoi")
    void autreViolation() {
        when(clefs.saveAndFlush(any(ClefApi.class))).thenThrow(new DataIntegrityViolationException(
                "duplicate key value violates unique constraint \"uq_clef_api_hachee\""));

        assertThatThrownBy(() -> service.creer("Stock", Set.of(PorteeClefApi.ECRITURE), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("la révocation date la clé à l'horloge du service, la signe et la rend inutilisable")
    void revocation() {
        ClefApi clef = new ClefApi("Stock", "a".repeat(64), "asp_AbCd1234", 60, Set.of(PorteeClefApi.ECRITURE), null,
                UUID.randomUUID());
        when(clefs.findByReference(clef.getReference())).thenReturn(Optional.of(clef));

        var vue = service.revoquer(clef.getReference(), "gerant@exemple.be");

        assertThat(clef.getRevoqueeLe()).isEqualTo(MAINTENANT);
        assertThat(clef.getRevoqueePar()).isEqualTo("gerant@exemple.be");
        assertThat(vue.utilisable()).isFalse();
        assertThat(vue.revoqueeLe()).isEqualTo(FuseauxDeTest.bruxelles().heureLocale(MAINTENANT));
    }
}
