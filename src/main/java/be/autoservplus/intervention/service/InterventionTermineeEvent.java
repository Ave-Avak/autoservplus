package be.autoservplus.intervention.service;

import java.util.UUID;

/**
 * Événement applicatif publie au passage d'une intervention a TERMINEE (F17).
 *
 * <p>Ne transporte que la référence, jamais l'entité : le listener s'exécute après
 * commit, hors de la session Hibernate d'origine, et une entité embarquée y lèverait
 * {@code LazyInitializationException} à la première relation touchée. Le listener
 * recharge ce dont il a besoin dans sa propre transaction.</p>
 */
public record InterventionTermineeEvent(UUID referenceIntervention) {
}
