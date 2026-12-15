package be.autoservplus.api.web.dto;

import be.autoservplus.catalogue.service.dto.ArticleVue;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Une prestation telle que l'API publique l'expose.
 *
 * <p><b>DTO propre à l'API, et non réutilisation d'{@code ArticleVue}.</b> Cette
 * dernière sert les gabarits Thymeleaf : ses champs peuvent changer au gré d'un
 * écran, ce qui casserait silencieusement le contrat d'une API publique que des tiers
 * consomment. La duplication est ici le prix de la stabilité.</p>
 *
 * <p>Aucune donnée de gestion : ni stock, ni marge, ni seuil d'alerte. Seul ce qu'un
 * visiteur voit déjà sur la fiche publique est repris.</p>
 *
 * @param unite {@code FORFAIT} ou {@code HEURE} (V72) : le prix d'une prestation à l'heure est
 *              un taux horaire, et sa durée vaut une heure
 * @param prixPoseSeuleHtva prix quand le client apporte ses pièces (V76), {@code null} quand
 *                          le garage ne propose pas ce choix
 * @param liens liens HAL de la prestation (F41) : elle-même, sa collection, le garage, sa
 *              fiche sur le site et la prise de rendez-vous
 */
public record PrestationPublique(
        UUID reference,
        String code,
        String libelle,
        String description,
        String categorie,
        BigDecimal prixHtva,
        BigDecimal prixTvac,
        Integer dureeMinutes,
        String unite,
        BigDecimal prixPoseSeuleHtva,
        BigDecimal prixPoseSeuleTvac,
        @JsonProperty("_links") Map<String, Lien> liens) {

    public static PrestationPublique de(ArticleVue vue, Map<String, Lien> liens) {
        return new PrestationPublique(vue.reference(), vue.code(), vue.libelle(),
                vue.description(), vue.categorie(), Montants.deuxDecimales(vue.prixHtva()),
                Montants.deuxDecimales(vue.prixTvac()), vue.dureeMinutes(), vue.unite(),
                Montants.deuxDecimales(vue.prixPoseSeuleHtva()), Montants.deuxDecimales(vue.prixPoseSeuleTvac()),
                liens);
    }
}
