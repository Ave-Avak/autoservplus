package be.autoservplus.config;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Contrôle l'hébergeur nommé par les mentions légales au démarrage, sous {@code prod}
 * seulement, comme {@link ControleIdentiteGarage} : sous {@code dev} et {@code demo},
 * l'hébergeur est celui de la démonstration.
 */
@Component
@Profile("prod")
class ControleHebergeurPlateforme {

    ControleHebergeurPlateforme(HebergeurPlateforme hebergeur) {
        hebergeur.verifierPourProduction();
    }
}
