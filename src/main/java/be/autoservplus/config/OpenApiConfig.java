package be.autoservplus.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Documentation de l'API (BL-8) : le contrat OpenAPI 3.1 à {@code /api/v1/openapi.json} et
 * Swagger UI à {@code /api/v1/docs}, les adresses qu'annoncent le cahier des charges et la
 * documentation de l'API.
 *
 * <p><b>Le contrat ne décrit que {@code /api/v1/**}</b> ({@code springdoc.paths-to-match}).
 * Sans cette borne, springdoc inventorierait aussi le webhook de paiement, qui n'est pas
 * une API publique mais un point d'entrée de serveur à serveur : le publier dans une
 * documentation ouverte reviendrait à en signaler l'existence à qui n'a pas à la
 * connaître. Un seul contrat, sans groupe : l'adresse annoncée le sert directement.</p>
 *
 * <p><b>Publique sous tous les profils.</b> Elle ne dit rien que les réponses de l'API ne
 * disent déjà, et un intégrateur doit pouvoir la lire avant d'avoir une clé.</p>
 */
@Configuration
public class OpenApiConfig {

    /** Nom du schéma de sécurité, repris par les opérations d'écriture. */
    public static final String CLEF_API = "clefApi";

    @Bean
    public OpenAPI apiPublique(IdentiteGarage garage,
                               @Value("${autoservplus.url-publique}") String urlPublique) {
        return new OpenAPI()
                .info(new Info()
                        .title("API AutoServ+")
                        .version("v1")
                        .description("""
                                Offre commerciale du garage. La lecture est publique, sans \
                                authentification. L'écriture des produits demande une clé d'API, \
                                créée par le garage dans son back-office. Aucune donnée personnelle \
                                de membre, aucune commande et aucun rendez-vous n'y sont accessibles.""")
                        .contact(new Contact()
                                .name(garage.raisonSociale())
                                .email(garage.courriel()))
                        .license(new License().name("Usage soumis aux conditions du garage")))
                // L'adresse publique de l'instance, lue dans sa configuration : le bouton
                // « Try it out » vise le garage qui sert cette page, pas un domaine écrit ici.
                .servers(List.of(new Server().url(urlPublique)))
                // Le bouton « Authorize » de Swagger UI demande la clé et la joint aux écritures
                // dans l'en-tête Authorization. Elle reste dans la mémoire de la page.
                .components(new Components().addSecuritySchemes(CLEF_API, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .description("Clé d'API du garage, de la forme asp_ suivie de 43 caractères.")));
    }
}
