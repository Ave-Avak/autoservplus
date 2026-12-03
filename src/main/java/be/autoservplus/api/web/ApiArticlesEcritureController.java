package be.autoservplus.api.web;

import be.autoservplus.api.securite.ClefReconnue;
import be.autoservplus.api.service.EcritureArticlesService;
import be.autoservplus.api.service.RefusEcritureException;
import be.autoservplus.api.service.dto.ArticleEcrit;
import be.autoservplus.api.web.dto.ArticleEcriture;
import be.autoservplus.api.web.dto.ArticlePublic;
import be.autoservplus.catalogue.service.DoublonCatalogueException;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.config.OpenApiConfig;
import be.autoservplus.i18n.LanguesSupportees;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Écriture des produits du catalogue par l'API, réservée à une clé d'API : la chaîne de
 * {@code /api/**} exige la portée d'écriture pour POST et PUT, celle de suppression pour
 * DELETE, et le service les redemande.
 *
 * <p>Statuts : 201 avec {@code Location} à la création, 200 au remplacement, 204 au
 * retrait. 400 pour une requête mal formée ou un champ hors bornes, 404 pour une
 * référence inconnue, 409 pour une référence de fabricant déjà prise, 422 pour une
 * requête bien formée que le catalogue refuse. Les erreurs sont en
 * {@code application/problem+json} (RFC 9457), avec la liste des champs fautifs pour un
 * 400.</p>
 *
 * <p>Les gestionnaires d'erreurs sont ici et non dans le gestionnaire global : celui-ci
 * renvoie vers {@code /error}, qui sert une page au navigateur. Un logiciel attend un
 * corps qu'il sait lire, au même format pour tous les refus de l'écriture.</p>
 */
@RestController
@RequestMapping("/api/v1/articles")
@Tag(name = "Écriture du catalogue",
        description = "Création, remplacement et retrait des produits, avec une clé d'API.")
@SecurityRequirement(name = OpenApiConfig.CLEF_API)
@ApiResponse(responseCode = "401", description = "Clé d'API absente, inconnue, révoquée ou expirée")
@ApiResponse(responseCode = "403", description = "La clé ne porte pas l'autorisation de cette opération")
@ApiResponse(responseCode = "429", description = "Quota de la clé atteint, délai dans Retry-After")
public class ApiArticlesEcritureController {

    static final String CLE_IDEMPOTENCE = "Idempotency-Key";

    private final EcritureArticlesService ecriture;
    private final ApiPubliqueController lecture;

    public ApiArticlesEcritureController(EcritureArticlesService ecriture, ApiPubliqueController lecture) {
        this.ecriture = ecriture;
        this.lecture = lecture;
    }

    @Operation(summary = "Crée un produit",
            description = "Le produit est en vente dès sa création. Avec l'en-tête Idempotency-Key, "
                    + "un renvoi de la même requête rend le produit déjà créé au lieu d'en créer un second.")
    @ApiResponse(responseCode = "201", description = "Produit créé, son adresse dans Location")
    @ApiResponse(responseCode = "400", description = "Requête mal formée ou champ hors bornes")
    @ApiResponse(responseCode = "409", description = "Référence du fabricant déjà enregistrée")
    @ApiResponse(responseCode = "422", description = "Refus du catalogue, ou clé d'idempotence déjà "
            + "utilisée pour une autre requête")
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = {ApiPubliqueController.HAL_JSON, MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<ArticlePublic> creer(
            @Valid @RequestBody ArticleEcriture demande,
            @Parameter(description = "UUID tiré par l'appelant, propre à cette création")
            @RequestHeader(value = CLE_IDEMPOTENCE, required = false) String cleIdempotence,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
            @AuthenticationPrincipal ClefReconnue clef) {

        Locale langue = LanguesSupportees.negociee(acceptLanguage);
        ArticleEcrit ecrit = ecriture.creer(demande, cleLue(cleIdempotence), clef.reference(), langue);
        ArticlePublic article = lecture.article(ecrit.article());
        return ResponseEntity.created(URI.create(article.liens().get("self").href()))
                .header(HttpHeaders.CONTENT_LANGUAGE, langue.getLanguage())
                .body(article);
    }

    @Operation(summary = "Remplace un produit",
            description = "Tout ce qui s'écrit du produit est remplacé. La référence du fabricant "
                    + "ne change pas : elle doit être celle du produit.")
    @ApiResponse(responseCode = "200", description = "Le produit après remplacement")
    @ApiResponse(responseCode = "400", description = "Requête mal formée ou champ hors bornes")
    @ApiResponse(responseCode = "404", description = "Référence inconnue ou produit retiré")
    @ApiResponse(responseCode = "422", description = "Refus du catalogue")
    @PutMapping(value = "/{reference}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = {ApiPubliqueController.HAL_JSON, MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<ArticlePublic> remplacer(
            @PathVariable UUID reference,
            @Valid @RequestBody ArticleEcriture demande,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {

        Locale langue = LanguesSupportees.negociee(acceptLanguage);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_LANGUAGE, langue.getLanguage())
                .body(lecture.article(ecriture.remplacer(reference, demande, langue)));
    }

    @Operation(summary = "Retire un produit de la vente",
            description = "Le produit n'est plus servi par l'API ni affiché sur le site. Il n'est pas "
                    + "supprimé : les commandes passées le gardent, le garage peut le remettre en vente.")
    @ApiResponse(responseCode = "204", description = "Produit retiré, ou déjà retiré")
    @ApiResponse(responseCode = "404", description = "Référence inconnue")
    @DeleteMapping("/{reference}")
    public ResponseEntity<Void> retirer(@PathVariable UUID reference) {
        ecriture.retirer(reference);
        return ResponseEntity.noContent().build();
    }

    private static UUID cleLue(String cleIdempotence) {
        if (cleIdempotence == null) {
            return null;
        }
        try {
            return UUID.fromString(cleIdempotence.strip());
        } catch (IllegalArgumentException e) {
            throw new CleIdempotenceMalFormee();
        }
    }

    /** L'en-tête Idempotency-Key n'est pas un UUID. */
    private static final class CleIdempotenceMalFormee extends RuntimeException {
    }

    // --- refus -------------------------------------------------------------------------

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> champsRefuses(MethodArgumentNotValidException e) {
        ProblemDetail probleme = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Un ou plusieurs champs sont absents ou hors bornes.");
        List<Map<String, String>> erreurs = e.getBindingResult().getFieldErrors().stream()
                .map(erreur -> Map.of("champ", erreur.getField(),
                        "message", String.valueOf(erreur.getDefaultMessage())))
                .toList();
        probleme.setProperty("erreurs", erreurs);
        return refus(probleme);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> corpsIllisible() {
        return refus(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Le corps de la requête n'est pas un JSON lisible, ou un champ n'a pas le type attendu."));
    }

    @ExceptionHandler(CleIdempotenceMalFormee.class)
    ResponseEntity<ProblemDetail> cleIdempotenceMalFormee() {
        return refus(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "L'en-tête Idempotency-Key doit être un UUID."));
    }

    @ExceptionHandler(RessourceIntrouvableException.class)
    ResponseEntity<ProblemDetail> introuvable() {
        return refus(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                "Aucun produit en vente ne porte cette référence."));
    }

    @ExceptionHandler(DoublonCatalogueException.class)
    ResponseEntity<ProblemDetail> doublon(DoublonCatalogueException e) {
        return refus(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage()));
    }

    /** Refus métier : la requête est comprise, le catalogue ne l'accepte pas. */
    @ExceptionHandler({RefusEcritureException.class, RegleMetierException.class})
    ResponseEntity<ProblemDetail> refusMetier(RuntimeException e) {
        return refus(ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage()));
    }

    private static ResponseEntity<ProblemDetail> refus(ProblemDetail probleme) {
        return ResponseEntity.status(probleme.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(probleme);
    }
}
