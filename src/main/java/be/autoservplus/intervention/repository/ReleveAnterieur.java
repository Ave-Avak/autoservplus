package be.autoservplus.intervention.repository;

import java.time.Instant;

/**
 * Kilométrage relevé à la clôture d'un dossier antérieur du même véhicule.
 *
 * @param kilometrage kilométrage relevé
 * @param le          fin des travaux de ce dossier
 */
public record ReleveAnterieur(Integer kilometrage, Instant le) {
}
