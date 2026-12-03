package be.autoservplus.vente.web;

import be.autoservplus.vente.service.PrestataireIndisponibleException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.io.IOException;

/**
 * Filet pour la panne du prestataire de paiement qu'aucun contrôleur n'a attrapée : 503 et
 * une ligne au journal, à la place de la page 500 d'une erreur imprévue.
 *
 * <p>Un écran qui sait où ramener l'utilisateur garde son {@code catch} et son message : ce
 * filet ne sert qu'à celui qui l'oublierait. Le webhook y passe exprès. Son correspondant est
 * une machine, qui rejoue toute notification restée sans 200 : le 503 lui fait le même effet
 * que le 500 et dit la cause au lieu de la confondre avec un défaut du site.</p>
 *
 * <p>Dans le module de la vente, pas dans {@code GestionnaireErreursGlobal} : le paquet commun
 * ne dépend d'aucun module métier, et l'exception appartient à la vente. Le rendu est le
 * même, {@code sendError} puis {@code /error}, où {@code PagesErreurResolver} traduit la page.
 * Aucun message n'est passé à la réponse : celui de l'exception peut porter des éléments du
 * prestataire et ne va qu'au journal.</p>
 */
@ControllerAdvice
public class PannePrestataireAdvice {

    private static final Logger JOURNAL = LoggerFactory.getLogger(PannePrestataireAdvice.class);

    @ExceptionHandler(PrestataireIndisponibleException.class)
    public void prestataireIndisponible(PrestataireIndisponibleException e, HttpServletRequest requete,
                                        HttpServletResponse reponse) throws IOException {
        JOURNAL.warn("Prestataire de paiement injoignable sur {} : {}", requete.getRequestURI(), e.getMessage());
        reponse.sendError(HttpStatus.SERVICE_UNAVAILABLE.value());
    }
}
