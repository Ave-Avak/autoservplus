package be.autoservplus.api.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Un produit du catalogue tel qu'un logiciel l'écrit par l'API : création (POST) et
 * remplacement (PUT).
 *
 * <p>Mêmes bornes que le formulaire du back-office ({@code PieceForm}) : une donnée refusée
 * à l'écran l'est aussi par l'API. Le PUT remplace tout ce qui s'écrit ici, un champ
 * facultatif absent reprend donc sa valeur par défaut. L'état actif ne s'écrit pas : un
 * article créé est en vente, le retirer est un DELETE, le remettre en vente se fait au
 * back-office.</p>
 *
 * @param code          référence du fabricant, unique, fixée à la création
 * @param codeCategorie code d'une catégorie de produits existante
 * @param tauxTva       0, 6, 12 ou 21. Absent : 21
 * @param quantiteStock stock après l'écriture. Il n'est jamais rendu par l'API, qui dit
 *                      seulement si l'article est disponible
 * @param seuilAlerte   stock sous lequel le tableau de bord alerte le gérant. Absent : 0
 */
public record ArticleEcriture(
        @Schema(example = "BOSCH-0986494")
        @NotBlank(message = "{admin.catalogue.validation.reference-fabricant}")
        @Size(max = 60, message = "{admin.catalogue.validation.reference-fabricant}")
        String code,

        @NotBlank(message = "{admin.catalogue.validation.libelle}")
        @Size(max = 150, message = "{admin.catalogue.validation.libelle}")
        String libelle,

        String description,

        @Schema(example = "FREINAGE")
        @NotBlank(message = "{admin.catalogue.validation.categorie}")
        String codeCategorie,

        @Size(max = 80, message = "{admin.catalogue.validation.marque}")
        String marque,

        @NotNull(message = "{admin.catalogue.validation.prix}")
        @DecimalMin(value = "0.00", message = "{admin.catalogue.validation.prix}")
        @Digits(integer = 8, fraction = 2, message = "{admin.catalogue.validation.prix}")
        BigDecimal prixHtva,

        @Schema(allowableValues = {"0", "6", "12", "21"}, defaultValue = "21")
        BigDecimal tauxTva,

        @NotNull(message = "{admin.catalogue.validation.stock}")
        @PositiveOrZero(message = "{admin.catalogue.validation.stock}")
        Integer quantiteStock,

        @PositiveOrZero(message = "{admin.catalogue.validation.stock}")
        Integer seuilAlerte,

        @Valid
        Traduction nl,

        @Valid
        Traduction en) {

    /** Libellé et description dans une autre langue. Absents : le français est rendu. */
    public record Traduction(
            @Size(max = 150, message = "{admin.catalogue.validation.traduction}")
            String libelle,
            String description) {
    }
}
