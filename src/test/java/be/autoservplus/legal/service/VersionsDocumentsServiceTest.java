package be.autoservplus.legal.service;

import be.autoservplus.identite.domain.Langue;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.domain.VersionDocument;
import be.autoservplus.legal.repository.VersionDocumentRepository;
import be.autoservplus.support.FuseauxDeTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Resolution des versions de documents (F24)")
class VersionsDocumentsServiceTest {

    private static final Instant MAINTENANT = Instant.parse("2026-08-24T10:00:00Z");

    @Mock private VersionDocumentRepository versions;

    private VersionsDocumentsService service;

    @BeforeEach
    void construire() {
        // Horloge figée et non système : la résolution filtre sur date_effet, donc elle
        // dépend du temps. Un test qui laisserait l'heure courante s'y glisser passerait
        // ou échouerait selon le jour.
        service = new VersionsDocumentsService(versions, Clock.fixed(MAINTENANT, ZoneOffset.UTC),
                FuseauxDeTest.bruxelles());
    }

    @Test
    @DisplayName("l absence de version en vigueur echoue franchement au lieu d ecrire une preuve muette")
    void absenceDeVersion() {
        when(versions.versionsEnVigueur(eq(TypeDocumentVersionne.CGV), any(), any(Pageable.class)))
                .thenReturn(List.of());

        // Une preuve sans version enregistrerait que le membre a accepté « quelque chose ».
        // Mieux vaut refuser la commande que produire une preuve qui ne prouve rien :
        // l'absence ne peut venir que d'une base incompletement migrée, jamais d'une
        // saisie utilisateur, donc aucun parcours legitime ne bute ici.
        assertThatThrownBy(() -> service.versionCourante(TypeDocumentVersionne.CGV))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("version_document");

        assertThat(service.versionEnVigueur(TypeDocumentVersionne.CGV)).isEmpty();
    }

    @Test
    @DisplayName("une version inconnue ne rend aucun texte plutot qu un texte approchant")
    void archiveInconnue() {
        when(versions.findByTypeDocumentAndVersionOrderByLangue(TypeDocumentVersionne.COOKIES, "X"))
                .thenReturn(List.of());

        assertThat(service.archive(TypeDocumentVersionne.COOKIES, "X", Locale.FRENCH)).isEmpty();
    }

    @Test
    @DisplayName("une version entrée en vigueur à 0 h 30 à Bruxelles est datée de ce jour, pas de la veille en UTC")
    void jourDEffetAuGarage() {
        // 23 h 30 UTC le 10 décembre, soit 0 h 30 le 11 à Bruxelles : formaté dans le fuseau
        // du serveur, le jour affiché sur /cgv et sur l'archive était le 10.
        VersionDocument ligne = mock(VersionDocument.class);
        when(ligne.getVersion()).thenReturn("CGV-2026-05");
        when(ligne.getDateEffet()).thenReturn(Instant.parse("2026-12-10T23:30:00Z"));
        when(ligne.getLangue()).thenReturn(Langue.fr);
        when(ligne.getContenu()).thenReturn("Conditions générales de vente");
        when(versions.versionsEnVigueur(eq(TypeDocumentVersionne.CGV), any(), any(Pageable.class)))
                .thenReturn(List.of("CGV-2026-05"));
        when(versions.findByTypeDocumentAndVersionAndLangue(TypeDocumentVersionne.CGV, "CGV-2026-05", Langue.fr))
                .thenReturn(Optional.of(ligne));
        when(versions.findByTypeDocumentAndVersionOrderByLangue(TypeDocumentVersionne.CGV, "CGV-2026-05"))
                .thenReturn(List.of(ligne));

        LocalDate onzeDecembre = LocalDate.of(2026, 12, 11);
        assertThat(service.versionEnVigueur(TypeDocumentVersionne.CGV).orElseThrow().dateEffet())
                .isEqualTo(onzeDecembre);
        assertThat(service.archive(TypeDocumentVersionne.CGV, "CGV-2026-05", Locale.FRENCH).orElseThrow()
                .dateEffet()).isEqualTo(onzeDecembre);
    }
}
