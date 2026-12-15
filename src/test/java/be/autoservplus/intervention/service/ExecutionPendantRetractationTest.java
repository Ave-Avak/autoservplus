package be.autoservplus.intervention.service;

import be.autoservplus.common.exception.TransitionRefusee;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.support.FuseauxDeTest;
import be.autoservplus.vente.domain.Commande;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("ExecutionPendantRetractation : démarrage pendant le délai de rétractation")
class ExecutionPendantRetractationTest {

    /** Commande conclue le lundi 7 décembre 2026 à 10:00 à Bruxelles. */
    private static final Instant CONCLUSION = Instant.parse("2026-12-07T09:00:00Z");

    private static ExecutionPendantRetractation le(String instant) {
        return new ExecutionPendantRetractation(FuseauxDeTest.bruxelles(),
                Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    private static Intervention dossier(boolean renonciation) {
        Commande commande = mock(Commande.class);
        when(commande.getDateCommande()).thenReturn(CONCLUSION);
        when(commande.isRenonciationVi53()).thenReturn(renonciation);
        Intervention intervention = mock(Intervention.class);
        when(intervention.getCommande()).thenReturn(commande);
        return intervention;
    }

    @Test
    @DisplayName("dossier né d'un rendez-vous : aucun délai, aucune confirmation")
    void sansCommande() {
        ExecutionPendantRetractation regle = le("2026-12-08T09:00:00Z");
        Intervention intervention = mock(Intervention.class);

        assertThat(regle.delai(intervention)).isEmpty();
        assertThat(regle.confirmationRequise(intervention)).isFalse();
    }

    @Test
    @DisplayName("sans demande expresse : exécution permise le lendemain du quatorzième jour")
    void datePermise() {
        // Délai du 8 au 21 décembre (lundi ouvrable) : exécution permise le mardi 22.
        assertThat(le("2026-12-08T09:00:00Z").delai(dossier(false)))
                .hasValueSatisfying(delai -> {
                    assertThat(delai.renonciation()).isFalse();
                    assertThat(delai.permiseLe()).isEqualTo(LocalDate.of(2026, 12, 22));
                });
    }

    @Test
    @DisplayName("sans demande expresse, avant la date : démarrage refusé sans confirmation, accepté avec")
    void avantLaDate() {
        ExecutionPendantRetractation regle = le("2026-12-21T16:00:00Z");
        Intervention intervention = dossier(false);

        assertThat(regle.confirmationRequise(intervention)).isTrue();
        assertThatThrownBy(() -> regle.exigerConfirmation(intervention, false))
                .isInstanceOf(TransitionRefusee.class)
                .extracting(e -> ((TransitionRefusee) e).getCleMessage())
                .isEqualTo("admin.intervention.erreur.demarrage-avant-delai");
        assertThatCode(() -> regle.exigerConfirmation(intervention, true)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("à la date permise, ou avec la demande expresse : rien à confirmer")
    void rienAConfirmer() {
        assertThat(le("2026-12-21T23:30:00Z").confirmationRequise(dossier(false))).isFalse();
        assertThat(le("2026-12-08T09:00:00Z").confirmationRequise(dossier(true))).isFalse();
    }
}
