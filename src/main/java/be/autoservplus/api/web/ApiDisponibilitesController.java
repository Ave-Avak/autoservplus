package be.autoservplus.api.web;

import be.autoservplus.api.web.dto.GaragePublic;
import be.autoservplus.api.web.dto.Lien;
import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.reservation.service.DisponibilitesPubliquesService;
import be.autoservplus.reservation.service.dto.DisponibilitesPubliques;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Créneaux libres des 30 prochains jours, lisibles par une machine (F43).
 *
 * <p>Réponse en JSON-LD, vocabulaire schema.org : une {@code ItemList} de {@code Schedule},
 * un par heure de départ, avec début, fin, durée et fuseau du garage. Ses liens HAL
 * ({@code _links}) sont ceux du reste de l'API, et un lecteur JSON-LD ignore ce terme
 * qu'aucun contexte ne définit.</p>
 *
 * <p>Rendue en {@code application/ld+json} par défaut, en {@code application/json} pour un
 * client qui le préfère, d'où {@code Vary: Accept}. {@code Cache-Control: public, max-age=60}
 * et un {@code ETag} calculé sur le type et le corps : un client qui revient avec
 * {@code If-None-Match} reçoit un 304 sans corps tant que rien n'a changé. Le calcul
 * lui-même est gardé une minute par le service.</p>
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Disponibilités", description = "Créneaux libres de l'atelier, en lecture seule et sans authentification.")
public class ApiDisponibilitesController {

    static final String JSON_LD = "application/ld+json";

    private static final MediaType TYPE_JSON_LD = MediaType.parseMediaType(JSON_LD);

    /**
     * Au-delà, 400. La route est anonyme : chaque référence distincte coûte une lecture du
     * catalogue, et chaque somme de durées est une nouvelle clé de la mémoire d'une minute,
     * donc un nouveau calcul des 30 journées. Sans borne, une seule adresse longue
     * multiplierait la charge, et des combinaisons variées videraient la mémoire de son effet.
     * Dix prestations dépassent ce qu'un rendez-vous réel réunit.
     */
    static final int PRESTATIONS_MAX = 10;
    private static final String SCHEMA = "https://schema.org";

    private final DisponibilitesPubliquesService disponibilites;
    private final IdentiteGarage identite;
    private final ObjectMapper json;
    private final String base;

    public ApiDisponibilitesController(DisponibilitesPubliquesService disponibilites, IdentiteGarage identite,
                                       ObjectMapper json, @Value("${autoservplus.url-publique}") String urlPublique) {
        this.disponibilites = disponibilites;
        this.identite = identite;
        this.json = json;
        this.base = urlPublique.endsWith("/") ? urlPublique.substring(0, urlPublique.length() - 1) : urlPublique;
    }

    @Operation(summary = "Créneaux libres des 30 prochains jours",
            description = "Heures de départ réservables par un membre, selon les règles du "
                    + "formulaire de rendez-vous (délai minimal, horizon, jours fériés). Sans "
                    + "prestation, des créneaux de la durée du pas de l'atelier. Aucun poste "
                    + "n'est exposé.")
    @ApiResponse(responseCode = "200", description = "Liste de Schedule schema.org",
            content = {@Content(mediaType = JSON_LD), @Content(mediaType = MediaType.APPLICATION_JSON_VALUE)},
            headers = @Header(name = HttpHeaders.VARY,
                    description = "Accept : JSON-LD par défaut, JSON sur demande.", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "304", description = "Inchangé depuis l'ETag envoyé dans If-None-Match")
    @ApiResponse(responseCode = "400", description = "Référence mal formée, ou plus de "
            + PRESTATIONS_MAX + " prestations")
    @ApiResponse(responseCode = "404", description = "Prestation inconnue, retirée ou facturée à l'heure")
    @GetMapping(value = "/disponibilites", produces = {JSON_LD, MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<byte[]> disponibilites(
            @Parameter(description = "Référence d'une prestation à réserver, répétable : les durées "
                    + "s'additionnent. Au plus " + PRESTATIONS_MAX + " références, 400 au-delà.")
            @RequestParam(name = "prestation", required = false) List<UUID> prestations,
            @Parameter(hidden = true) @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept) {

        List<UUID> references = prestations == null ? List.of() : prestations;
        // Compté après conversion : « a,b,c » dans un seul paramètre donne aussi trois références.
        if (references.size() > PRESTATIONS_MAX) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        DisponibilitesPubliques resultat = disponibilites.prochainsJours(references);
        byte[] corps = serialiser(document(resultat));
        MediaType type = typeDemande(accept);
        // HttpEntityMethodProcessor compare cet ETag à If-None-Match et répond 304 de
        // lui-même sur une requête GET.
        return ResponseEntity.ok()
                .contentType(new MediaType(type, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.maxAge(Duration.ofSeconds(60)).cachePublic())
                .varyBy(HttpHeaders.ACCEPT)
                .eTag(empreinte(type, corps))
                .body(corps);
    }

    private Map<String, Object> document(DisponibilitesPubliques resultat) {
        DateTimeFormatter iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
        String duree = resultat.duree().toString();
        String fuseau = resultat.zone().getId();
        List<Map<String, Object>> elements = resultat.creneaux().stream().map(creneau -> {
            Map<String, Object> horaire = new LinkedHashMap<>();
            horaire.put("@type", "Schedule");
            horaire.put("startDate", creneau.debut().atZone(resultat.zone()).format(iso));
            horaire.put("endDate", creneau.fin().atZone(resultat.zone()).format(iso));
            horaire.put("duration", duree);
            horaire.put("scheduleTimezone", fuseau);
            return horaire;
        }).toList();

        Map<String, Object> document = new LinkedHashMap<>();
        document.put("@context", SCHEMA);
        document.put("@type", "ItemList");
        document.put("_links", liens());
        document.put("startDate", resultat.premierJour().toString());
        document.put("endDate", resultat.dernierJour().toString());
        document.put("numberOfItems", elements.size());
        document.put("itemListElement", elements);
        return document;
    }

    private Map<String, Lien> liens() {
        UriComponents courante = ServletUriComponentsBuilder.fromCurrentRequest().build();
        Map<String, Lien> liens = new LinkedHashMap<>();
        liens.put("self", Lien.versApi(UriComponentsBuilder.fromUriString(base)
                .path(courante.getPath()).query(courante.getQuery()).build().toUriString()));
        liens.put("garage", Lien.versApi(base + "/api/v1/garages/" + GaragePublic.identifiantDe(identite)));
        liens.put("prestations", Lien.versApi(base + "/api/v1/prestations"));
        liens.put("reservation", Lien.versPage(base + "/mes-rendez-vous/nouveau"));
        return liens;
    }

    private byte[] serialiser(Map<String, Object> document) {
        try {
            return json.writeValueAsBytes(document);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Disponibilités non sérialisables", e);
        }
    }

    /**
     * Type rendu : JSON-LD, sauf si le client accorde à JSON une qualité plus haute. La
     * qualité d'un type est celle de la plage la plus précise qui le couvre (RFC 9110,
     * §12.5.1) : {@code application/json} seul donne du JSON, {@code *}{@code /*} ou aucun
     * en-tête du JSON-LD. Le corps est le même, seul l'en-tête {@code Content-Type} change.
     */
    static MediaType typeDemande(String accept) {
        if (accept == null || accept.isBlank()) {
            return TYPE_JSON_LD;
        }
        List<MediaType> demandes = MediaType.parseMediaTypes(accept);
        return qualite(demandes, MediaType.APPLICATION_JSON) > qualite(demandes, TYPE_JSON_LD)
                ? MediaType.APPLICATION_JSON
                : TYPE_JSON_LD;
    }

    private static double qualite(List<MediaType> demandes, MediaType type) {
        MediaType retenue = null;
        for (MediaType demande : demandes) {
            if (demande.includes(type) && (retenue == null || precision(demande) > precision(retenue))) {
                retenue = demande;
            }
        }
        return retenue == null ? 0 : retenue.getQualityValue();
    }

    /**
     * Précision d'une plage, sans la qualité. {@code MediaType.isMoreSpecific} compare la
     * qualité d'abord : une plage {@code *}{@code /*} l'emporterait alors sur un
     * {@code application/ld+json;q=0} qui refuse expressément JSON-LD.
     */
    private static int precision(MediaType plage) {
        if (plage.isWildcardType()) {
            return 0;
        }
        if (plage.isWildcardSubtype()) {
            return plage.getSubtypeSuffix() == null ? 1 : 2;
        }
        return 3;
    }

    /**
     * ETag fort : l'empreinte SHA-256 du type et du corps. Deux types pour un même corps
     * sont deux représentations, chacune avec son ETag (RFC 9110, §8.8.3).
     */
    private static String empreinte(MediaType type, byte[] corps) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(type.toString().getBytes(StandardCharsets.US_ASCII));
            sha.update((byte) 0);
            return "\"" + HexFormat.of().formatHex(sha.digest(corps)) + "\"";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 absent de la JVM", e);
        }
    }
}
