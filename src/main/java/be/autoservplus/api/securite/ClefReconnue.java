package be.autoservplus.api.securite;

import be.autoservplus.api.domain.PorteeClefApi;

import java.util.Set;
import java.util.UUID;

/**
 * Ce que la chaîne de l'API retient d'une clé acceptée : de quoi l'identifier dans les
 * traces, décider de ses portées et compter son quota. Ni la clé ni son empreinte.
 */
public record ClefReconnue(UUID reference, String prefixe, Set<PorteeClefApi> portees, int quotaMinute) {

    public ClefReconnue {
        portees = Set.copyOf(portees);
    }
}
