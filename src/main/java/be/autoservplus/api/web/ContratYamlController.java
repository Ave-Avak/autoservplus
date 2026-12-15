package be.autoservplus.api.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * Le contrat de l'API en YAML, à l'adresse que la documentation de l'API annonce :
 * {@code /api/v1/openapi.yaml}.
 *
 * <p>springdoc sert de lui-même la forme YAML, mais à l'adresse du JSON suivie de
 * {@code .yaml}, soit {@code /api/v1/openapi.json.yaml}. Cette adresse-là reste fermée :
 * la chaîne de l'API n'ouvre que les routes qu'elle énumère. Le contrat rendu ici est le
 * même, produit par le même composant, pour ne pas en tenir deux.</p>
 */
@RestController
@Hidden
public class ContratYamlController {

    static final String ADRESSE = "/api/v1/openapi.yaml";

    private final OpenApiWebMvcResource contrat;

    public ContratYamlController(OpenApiWebMvcResource contrat) {
        this.contrat = contrat;
    }

    @GetMapping(value = ADRESSE, produces = "application/yaml")
    public byte[] yaml(HttpServletRequest requete, Locale langue) throws JsonProcessingException {
        return contrat.openapiYaml(requete, ADRESSE, langue);
    }
}
