package be.autoservplus.reservation.web.dto;

import be.autoservplus.catalogue.service.dto.ArticleVue;
import be.autoservplus.catalogue.service.dto.CategorieVue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Prestations cochées du formulaire de réservation")
class PrestationsChoisiesVueTest {

    private final UUID vidange = UUID.randomUUID();
    private final UUID filtre = UUID.randomUUID();
    private final UUID plaquettes = UUID.randomUUID();

    private Map<CategorieVue, List<ArticleVue>> offre() {
        Map<CategorieVue, List<ArticleVue>> offre = new LinkedHashMap<>();
        offre.put(new CategorieVue("ENTRETIEN", "Entretien courant", null),
                List.of(prestation(filtre, "Filtre à air"), prestation(vidange, "Vidange")));
        offre.put(new CategorieVue("FREINAGE", "Freinage", null), List.of(prestation(plaquettes, "Plaquettes avant")));
        return offre;
    }

    private static ArticleVue prestation(UUID reference, String libelle) {
        return new ArticleVue(reference, "P-" + libelle, libelle, null, "Entretien",
                new BigDecimal("49.00"), new BigDecimal("59.29"), 30, null, true);
    }

    @Test
    @DisplayName("compte les cases cochées par catégorie et les liste dans l'ordre de l'offre")
    void compteEtListe() {
        var choisies = PrestationsChoisiesVue.de(offre(), List.of(plaquettes, vidange, filtre));

        assertThat(choisies.dans("ENTRETIEN")).isEqualTo(2);
        assertThat(choisies.dans("FREINAGE")).isEqualTo(1);
        assertThat(choisies.liste()).extracting(ArticleVue::libelle)
                .containsExactly("Filtre à air", "Vidange", "Plaquettes avant");
    }

    @Test
    @DisplayName("rien de coché, une case vide ou une référence hors de l'offre : zéro partout, sans erreur")
    void rienDeCoche() {
        List<UUID> avecVide = new ArrayList<>(Arrays.asList(null, UUID.randomUUID()));

        for (var cochees : Arrays.asList(null, List.of(), avecVide)) {
            var choisies = PrestationsChoisiesVue.de(offre(), cochees);
            assertThat(choisies.dans("ENTRETIEN")).isZero();
            assertThat(choisies.dans("FREINAGE")).isZero();
            assertThat(choisies.dans("INCONNUE")).isZero();
            assertThat(choisies.liste()).isEmpty();
        }
    }
}
