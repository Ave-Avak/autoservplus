package be.autoservplus.reservation.web.dto;

import be.autoservplus.catalogue.service.dto.ArticleVue;
import be.autoservplus.catalogue.service.dto.CategorieVue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Prestations cochées du formulaire de réservation, comptées par catégorie pour le bouton de
 * chaque section repliable, et listées dans l'ordre de l'offre pour le résumé « Vous avez
 * choisi ». Une section qui contient une case cochée est rendue ouverte : le membre ne perd
 * jamais de vue un choix qu'il a fait, ni celui qui arrive par le lien d'une prestation.
 *
 * @param parCategorie nombre de prestations cochées, par code de catégorie
 */
public record PrestationsChoisiesVue(Map<String, Integer> parCategorie, List<ArticleVue> liste) {

    public static PrestationsChoisiesVue de(Map<CategorieVue, List<ArticleVue>> offre, Collection<?> cochees) {
        // HashSet et non Set.copyOf : une case envoyée vide arrive en null après conversion.
        Set<Object> choisies = cochees == null ? Set.of() : new HashSet<>(cochees);
        Map<String, Integer> parCategorie = new LinkedHashMap<>();
        List<ArticleVue> liste = new ArrayList<>();
        offre.forEach((categorie, articles) -> {
            List<ArticleVue> ici = articles.stream().filter(a -> choisies.contains(a.reference())).toList();
            parCategorie.put(categorie.code(), ici.size());
            liste.addAll(ici);
        });
        return new PrestationsChoisiesVue(Map.copyOf(parCategorie), List.copyOf(liste));
    }

    public int dans(String codeCategorie) {
        return parCategorie.getOrDefault(codeCategorie, 0);
    }
}
