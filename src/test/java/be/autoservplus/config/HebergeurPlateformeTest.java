package be.autoservplus.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("HebergeurPlateforme : contrôle sous prod")
class HebergeurPlateformeTest {

    @Test
    @DisplayName("hébergeur complet : démarrage accepté")
    void complet() {
        assertThatCode(() -> new HebergeurPlateforme("Railway Corporation",
                "548 Market St PMB 68956, San Francisco, CA 94104, États-Unis", "https://railway.com", true)
                .verifierPourProduction()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("champ vide ou absent : démarrage refusé, toutes les variables manquantes nommées")
    void incomplet() {
        assertThatThrownBy(() -> new HebergeurPlateforme(" ", null, "https://railway.com", false).verifierPourProduction())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HEBERGEUR_NOM")
                .hasMessageContaining("HEBERGEUR_ADRESSE")
                .hasMessageNotContaining("HEBERGEUR_SITE");
    }
}
