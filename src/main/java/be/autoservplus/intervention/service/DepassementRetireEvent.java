package be.autoservplus.intervention.service;

import java.util.UUID;

/**
 * Le garage a retiré les travaux ajoutés qui attendaient l'accord du client (RM-15) : le
 * dossier reprend, et le client apprend que sa réponse n'est plus demandée.
 */
public record DepassementRetireEvent(UUID referenceIntervention) {
}
