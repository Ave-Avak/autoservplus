package be.autoservplus.vente.domain;

import java.util.Objects;

/**
 * Ce qu'une ligne de prestation retient du véhicule que le membre a désigné : sa plaque,
 * et son numéro de châssis s'il est connu. La commande les fige à sa conclusion, pour que
 * sa facture nomme le véhicule sans plus dépendre de lui.
 *
 * @param plaque        plaque d'immatriculation, jamais nulle
 * @param numeroChassis numéro de châssis, ou {@code null} quand le membre ne l'a pas saisi
 */
public record VehiculeDesigne(String plaque, String numeroChassis) {

    public VehiculeDesigne {
        Objects.requireNonNull(plaque, "plaque");
    }
}
