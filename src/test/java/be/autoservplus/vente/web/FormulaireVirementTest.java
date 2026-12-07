package be.autoservplus.vente.web;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.vente.domain.VirementClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Formulaire du remboursement par virement")
class FormulaireVirementTest {

    private static FormulaireVirement rempli() {
        FormulaireVirement formulaire = new FormulaireVirement();
        formulaire.setDate("2026-12-09");
        formulaire.setReference("VIR-2026-0042");
        formulaire.setAccord(true);
        formulaire.setDateAccord("2026-12-08");
        return formulaire;
    }

    @Test
    @DisplayName("rempli, il rend le virement tel que noté")
    void rempli_rendLeVirement() {
        VirementClient virement = rempli().lire();

        assertThat(virement.le()).isEqualTo(LocalDate.of(2026, 12, 9));
        assertThat(virement.reference()).isEqualTo("VIR-2026-0042");
        assertThat(virement.accordLe()).isEqualTo(LocalDate.of(2026, 12, 8));
    }

    @Test
    @DisplayName("sans l'accord exprès du client, refusé avec sa raison")
    void sansAccord() {
        FormulaireVirement formulaire = rempli();
        formulaire.setAccord(false);

        assertThatThrownBy(formulaire::lire).isInstanceOf(RefusTraduit.class)
                .extracting(refus -> ((RefusTraduit) refus).getCleMessage()).isEqualTo("admin.virement.erreur.accord");
    }

    @Test
    @DisplayName("date absente, référence vide, accord après le virement : chacun sa raison")
    void champsManquants() {
        FormulaireVirement sansDate = rempli();
        sansDate.setDate("");
        assertThatThrownBy(sansDate::lire).extracting(refus -> ((RefusTraduit) refus).getCleMessage())
                .isEqualTo("admin.virement.erreur.date");

        FormulaireVirement sansReference = rempli();
        sansReference.setReference("  ");
        assertThatThrownBy(sansReference::lire).extracting(refus -> ((RefusTraduit) refus).getCleMessage())
                .isEqualTo("admin.virement.erreur.reference");

        FormulaireVirement accordTardif = rempli();
        accordTardif.setDateAccord("2026-12-10");
        assertThatThrownBy(accordTardif::lire).extracting(refus -> ((RefusTraduit) refus).getCleMessage())
                .isEqualTo("admin.virement.erreur.date-accord");
    }
}
