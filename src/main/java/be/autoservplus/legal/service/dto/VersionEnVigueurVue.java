package be.autoservplus.legal.service.dto;

import java.time.LocalDate;

/**
 * Version d'un document actuellement en vigueur, telle qu'affichee en tête de la page
 * publique : le lecteur doit pouvoir dire QUEL texte il est en train de lire, sans quoi
 * la mention de version sur sa preuve d'acceptation ne lui apprend rien.
 *
 * @param dateEffet jour d'entrée en vigueur au garage, et non dans le fuseau du serveur
 */
public record VersionEnVigueurVue(String version, LocalDate dateEffet) {
}
