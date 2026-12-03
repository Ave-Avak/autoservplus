package be.autoservplus.api.securite;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Refus de la chaîne de {@code /api/**}, écrits directement dans la réponse.
 *
 * <p>Pas de {@code sendError} : il renverrait la requête vers {@code /error}, hors de
 * {@code /api/**}, donc par la chaîne du site et ses sessions. Le corps est en
 * {@code application/problem+json} (RFC 9457), comme les refus de l'écriture : un logiciel
 * lit le même format quel que soit l'étage qui refuse. Le motif suit la RFC 6750 et voyage
 * dans {@code WWW-Authenticate}.</p>
 *
 * <p>Les corps sont des constantes : rien de la requête n'y entre, donc rien n'est à
 * échapper.</p>
 */
public final class ReponsesApi {

    private ReponsesApi() {
    }

    /** 401. Sans motif quand aucune clé n'a été présentée (RFC 6750, section 3). */
    public static void nonAuthentifie(HttpServletResponse reponse, String motif) throws IOException {
        reponse.setHeader(HttpHeaders.WWW_AUTHENTICATE,
                motif == null ? "Bearer" : "Bearer error=\"" + motif + "\"");
        ecrire(reponse, HttpStatus.UNAUTHORIZED, motif == null
                ? "Cette adresse demande une clé d'API, dans l'en-tête Authorization: Bearer."
                : "La clé d'API présentée est inconnue, révoquée ou expirée.");
    }

    /** 400 : la clé arrive ailleurs que dans l'en-tête Authorization. */
    public static void transportRefuse(HttpServletResponse reponse) throws IOException {
        reponse.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_request\"");
        ecrire(reponse, HttpStatus.BAD_REQUEST,
                "La clé d'API se présente dans l'en-tête Authorization, jamais dans l'adresse ni dans le corps.");
    }

    /** 403 : clé valide, portée insuffisante ou route fermée. */
    public static void horsPortee(HttpServletResponse reponse) throws IOException {
        reponse.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\"");
        ecrire(reponse, HttpStatus.FORBIDDEN, "La clé d'API ne porte pas l'autorisation que demande cette requête.");
    }

    /** 429 et {@code Retry-After}, comme les autres plafonds. */
    public static void tropDeRequetes(HttpServletResponse reponse, long secondes) throws IOException {
        reponse.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(secondes));
        ecrire(reponse, HttpStatus.TOO_MANY_REQUESTS,
                "Trop de requêtes. Nouvel essai possible après le délai de l'en-tête Retry-After.");
    }

    private static void ecrire(HttpServletResponse reponse, HttpStatus statut, String detail) throws IOException {
        reponse.setStatus(statut.value());
        reponse.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        reponse.setCharacterEncoding(StandardCharsets.UTF_8.name());
        reponse.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + statut.getReasonPhrase()
                + "\",\"status\":" + statut.value() + ",\"detail\":\"" + detail + "\"}");
    }
}
