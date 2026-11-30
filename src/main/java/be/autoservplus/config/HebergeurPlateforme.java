package be.autoservplus.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Hébergeur de la plateforme, nommé par les mentions légales.
 *
 * <p>Il dépend du déploiement, que l'exploitant de la plateforme choisit, et non du garage :
 * la valeur vit sous {@code autoservplus.plateforme}, hors de {@code autoservplus.garage.*},
 * pour qu'un garage ne puisse pas publier un hébergeur qui n'est pas le sien. Elle n'était
 * pas configurable du tout tant qu'un seul hébergeur était prévu, et la démonstration en
 * ligne sur Railway affichait alors un hébergeur faux.</p>
 *
 * @param nom     dénomination de la société qui héberge
 * @param adresse adresse postale sur une ligne, pays compris
 * @param site    adresse du site de l'hébergeur
 */
@ConfigurationProperties(prefix = "autoservplus.plateforme.hebergeur")
public record HebergeurPlateforme(String nom, String adresse, String site) {

    /**
     * Refuse le démarrage d'une production sans hébergeur nommé : la page des mentions
     * légales le publierait vide.
     *
     * @throws IllegalStateException avec la liste des variables à renseigner
     */
    public void verifierPourProduction() {
        List<String> manquantes = new ArrayList<>();
        if (vide(nom)) {
            manquantes.add("HEBERGEUR_NOM");
        }
        if (vide(adresse)) {
            manquantes.add("HEBERGEUR_ADRESSE");
        }
        if (vide(site)) {
            manquantes.add("HEBERGEUR_SITE");
        }
        if (!manquantes.isEmpty()) {
            throw new IllegalStateException("Hébergeur de la plateforme non renseigné, démarrage interrompu. "
                    + "Variables à renseigner : " + String.join(", ", manquantes));
        }
    }

    private static boolean vide(String valeur) {
        return valeur == null || valeur.isBlank();
    }
}
