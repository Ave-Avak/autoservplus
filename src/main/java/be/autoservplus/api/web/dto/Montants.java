package be.autoservplus.api.web.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Montants de l'API, toujours à deux décimales. Le prix d'un article créé est d'abord celui de
 * la requête (39.9), puis celui de la base, en numeric(10,2) (39.90) : sans cette mise à
 * l'échelle, la réponse rejouée sur une clé d'idempotence différait de la première, alors
 * que le rejeu doit rendre la même réponse.
 */
final class Montants {

    private Montants() {
    }

    static BigDecimal deuxDecimales(BigDecimal montant) {
        return montant == null ? null : montant.setScale(2, RoundingMode.HALF_UP);
    }
}
