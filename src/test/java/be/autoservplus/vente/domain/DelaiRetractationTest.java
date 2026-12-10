package be.autoservplus.vente.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Délai de rétractation d'un bien, depuis sa remise")
class DelaiRetractationTest {

    @Test
    @DisplayName("quatorzième jour ouvrable : le délai y expire, le jour de remise ne compte pas")
    void quatorziemeJourOuvrable() {
        // Remise le lundi 2 novembre 2026 : le délai court du 3 au lundi 16.
        assertThat(DelaiRetractation.dernierJour(LocalDate.of(2026, 11, 2)))
                .isEqualTo(LocalDate.of(2026, 11, 16));
    }

    @Test
    @DisplayName("quatorze jours font deux semaines : remise un jeudi, dernier jour un jeudi")
    void memeJourDeLaSemaine() {
        // Le quatorzième jour tombe toujours le même jour de la semaine que la remise :
        // seul un samedi de remise donne un dernier jour un samedi.
        assertThat(DelaiRetractation.dernierJour(LocalDate.of(2026, 11, 5)))
                .isEqualTo(LocalDate.of(2026, 11, 19));
    }

    @Test
    @DisplayName("quatorzième jour un samedi : prolongé au lundi")
    void samedi() {
        assertThat(DelaiRetractation.dernierJour(LocalDate.of(2026, 10, 31)))
                .isEqualTo(LocalDate.of(2026, 11, 16));
    }

    @Test
    @DisplayName("quatorzième jour férié (11 novembre) : prolongé au lendemain ouvrable")
    void jourFerie() {
        assertThat(DelaiRetractation.dernierJour(LocalDate.of(2026, 10, 28)))
                .isEqualTo(LocalDate.of(2026, 11, 12));
    }

    @Test
    @DisplayName("Noël un vendredi puis le week-end : prolongé au lundi 28 décembre")
    void ferieSuiviDuWeekEnd() {
        assertThat(DelaiRetractation.dernierJour(LocalDate.of(2026, 12, 11)))
                .isEqualTo(LocalDate.of(2026, 12, 28));
    }

    @Test
    @DisplayName("remboursement d'une rétractation demandée un dimanche : quatorzième jour un dimanche, dû le lundi")
    void remboursementDemandeUnDimanche() {
        // Demandée le dimanche 6 décembre 2026 : l'échéance n'est pas le dimanche 20.
        assertThat(DelaiRetractation.dernierJourDuRemboursement(LocalDate.of(2026, 12, 6)))
                .isEqualTo(LocalDate.of(2026, 12, 21));
    }

    @Test
    @DisplayName("remboursement dont le quatorzième jour est férié : dû le lendemain ouvrable")
    void remboursementJourFerie() {
        // Demandée le vendredi 11 décembre 2026 : Noël, puis le week-end.
        assertThat(DelaiRetractation.dernierJourDuRemboursement(LocalDate.of(2026, 12, 11)))
                .isEqualTo(LocalDate.of(2026, 12, 28));
    }

    @Test
    @DisplayName("échu le lendemain du dernier jour, pas avant")
    void echeance() {
        LocalDate remise = LocalDate.of(2026, 11, 2);

        assertThat(DelaiRetractation.expire(remise, LocalDate.of(2026, 11, 16))).isFalse();
        assertThat(DelaiRetractation.expire(remise, LocalDate.of(2026, 11, 17))).isTrue();
    }
}
