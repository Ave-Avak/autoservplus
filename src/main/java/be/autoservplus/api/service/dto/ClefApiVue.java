package be.autoservplus.api.service.dto;

import be.autoservplus.api.domain.PorteeClefApi;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

/** Une clé telle que le back-office la liste : jamais la clé elle-même, seulement son préfixe. */
public record ClefApiVue(UUID reference, String libelle, String prefixe, Set<PorteeClefApi> portees,
                         LocalDateTime creeeLe, String creeePar, LocalDateTime revoqueeLe,
                         LocalDateTime derniereUtilisation, boolean utilisable) {

    public boolean ecriture() {
        return portees.contains(PorteeClefApi.ECRITURE);
    }

    public boolean suppression() {
        return portees.contains(PorteeClefApi.SUPPRESSION);
    }
}
