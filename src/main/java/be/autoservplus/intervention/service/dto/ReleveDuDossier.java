package be.autoservplus.intervention.service.dto;

/**
 * Relevé d'un dossier clos, pour son détail au back-office.
 *
 * @param kilometrage          kilométrage relevé à la clôture
 * @param inferieurConfirmePar administrateur qui a confirmé un relevé inférieur au précédent,
 *                             ou {@code null}
 * @param chassis              numéro de châssis relevé à la clôture, celui des documents remis
 * @param chassisRemplace      numéro de châssis du véhicule remplacé par celui saisi à la
 *                             clôture, confirmé par le garage, ou {@code null}
 */
public record ReleveDuDossier(Integer kilometrage, String inferieurConfirmePar, String chassis,
                              String chassisRemplace) {
}
