package be.autoservplus.common.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Identifiants qui ne se coupent pas à la ligne")
class IdentifiantsInsecablesTest {

    private final IdentifiantsInsecables identifiants = new IdentifiantsInsecables();

    @Test
    @DisplayName("numéros de commande, de dossier et de rendez-vous, plaque : chacun dans un élément insécable")
    void numerosEtPlaques() {
        assertThat(identifiants.html("Choisir mon rendez-vous pour la commande CMD-2026-0001"))
                .isEqualTo("Choisir mon rendez-vous pour la commande <span class=\"identifiant\">CMD-2026-0001</span>");
        assertThat(identifiants.html("Rendez-vous pour Peugeot 208 (1-NAV-003)"))
                .isEqualTo("Rendez-vous pour Peugeot 208 (<span class=\"identifiant\">1-NAV-003</span>)");
        assertThat(identifiants.html("Intervention INT-2026-0005")).contains("<span class=\"identifiant\">INT-2026-0005</span>");
    }

    @Test
    @DisplayName("mots composés, mots en majuscules sans chiffre : laissés tels quels")
    void pasUnIdentifiant() {
        assertThat(identifiants.html("Rendez-vous RDV et Saint-Gilles")).isEqualTo("Rendez-vous RDV et Saint-Gilles");
    }

    @Test
    @DisplayName("le texte est échappé avant : une valeur saisie ne pose aucune balise")
    void echappe() {
        assertThat(identifiants.html("Golf <script>alert(1)</script> (1-ABC-123) & co"))
                .isEqualTo("Golf &lt;script&gt;alert(1)&lt;/script&gt; (<span class=\"identifiant\">1-ABC-123</span>) &amp; co");
        assertThat(identifiants.html(null)).isEmpty();
    }
}
