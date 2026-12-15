package be.autoservplus.retractation.service;

import java.util.UUID;

/**
 * Un membre vient de déposer une demande de rétractation (F30).
 *
 * <p>Ne transporte que la référence, comme {@link DecisionRetractationEvent} : l'écouteur
 * d'après validation relit la demande dans sa propre transaction, et ne prévient le garage
 * que d'une demande réellement enregistrée.</p>
 */
public record RetractationDemandeeEvent(UUID referenceDemande) {
}
