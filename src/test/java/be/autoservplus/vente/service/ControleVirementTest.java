package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.vente.domain.VirementClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Contrôle du virement noté par le garage")
class ControleVirementTest {

    private static final LocalDate AUJOURDHUI = LocalDate.of(2026, 12, 8);

    @Test
    @DisplayName("un virement daté de demain est refusé : il se note une fois fait")
    void virementFutur() {
        VirementClient demain = new VirementClient(AUJOURDHUI.plusDays(1), "VIR-1", AUJOURDHUI);

        assertThatThrownBy(() -> ControleVirement.exigerPasse(demain, AUJOURDHUI))
                .isInstanceOf(RefusTraduit.class)
                .extracting(refus -> ((RefusTraduit) refus).getCleMessage())
                .isEqualTo("admin.virement.erreur.date-future");
    }

    @Test
    @DisplayName("un virement d'aujourd'hui ou d'avant passe")
    void virementPasse() {
        assertThatCode(() -> ControleVirement.exigerPasse(
                new VirementClient(AUJOURDHUI, "VIR-1", AUJOURDHUI.minusDays(1)), AUJOURDHUI))
                .doesNotThrowAnyException();
    }
}
