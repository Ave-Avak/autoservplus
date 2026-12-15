package be.autoservplus.reservation.service.dto;

import java.time.LocalDate;

/**
 * Abonnement actif d'un membre, tel que l'écran le montre. L'adresse n'y figure pas :
 * elle n'est connue qu'à la création (V81).
 *
 * @param creeLe       jour de création, au fuseau du garage.
 * @param dernierAcces dernier jour de lecture par un calendrier, {@code null} si jamais lue.
 */
public record VueAbonnementAgenda(LocalDate creeLe, LocalDate dernierAcces) {
}
