package be.autoservplus.common.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Levée lorsqu'une ressource demandée n'existe pas ou a été supprimée logiquement.
 *
 * <p>Marquée {@code @ResponseStatus(NOT_FOUND)} : les endpoints qui ne la catchent
 * pas retournent naturellement un 404 plutôt qu'un 500. Les contrôleurs qui
 * veulent une redirection avec flash message peuvent continuer à la catcher
 * explicitement.</p>
 */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class RessourceIntrouvableException extends RuntimeException {

    public RessourceIntrouvableException(String typeRessource, Object identifiant) {
        super("%s introuvable : %s".formatted(typeRessource, identifiant));
    }
}