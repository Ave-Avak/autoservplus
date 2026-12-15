package be.autoservplus.vente.service;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.vente.domain.VirementClient;

import java.time.LocalDate;

/**
 * Contrôle commun aux trois écrans qui notent un remboursement par virement : un virement se note
 * une fois fait, jamais par avance.
 */
public final class ControleVirement {

    private ControleVirement() {
    }

    /** @throws RefusTraduit si le virement ou l'accord du client est daté d'après aujourd'hui */
    public static void exigerPasse(VirementClient virement, LocalDate aujourdhui) {
        if (virement.le().isAfter(aujourdhui)) {
            throw new RefusTraduit("admin.virement.erreur.date-future",
                    "Un virement se note une fois fait : sa date ne peut pas être après aujourd'hui.");
        }
    }
}
