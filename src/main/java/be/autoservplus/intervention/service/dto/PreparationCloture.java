package be.autoservplus.intervention.service.dto;

/**
 * Ce que l'écran de clôture montre avant la saisie du relevé.
 *
 * @param chassisConnu       numéro de châssis déjà enregistré sur le véhicule, ou {@code null}
 * @param dernierKilometrage dernier kilométrage connu du véhicule, ou {@code null}
 * @param mentionsExigees    une ligne est à facturer : la clôture refusera sans kilométrage
 *                           ni numéro de châssis
 */
public record PreparationCloture(String chassisConnu, Integer dernierKilometrage, boolean mentionsExigees) {
}
