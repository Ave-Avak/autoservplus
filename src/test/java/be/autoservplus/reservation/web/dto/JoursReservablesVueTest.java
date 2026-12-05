package be.autoservplus.reservation.web.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Jours réservables présentés au client (K14)")
class JoursReservablesVueTest {

    private static final LocalDate JEUDI = LocalDate.of(2026, 12, 10);
    private static final LocalDate VENDREDI = LocalDate.of(2026, 12, 11);
    private static final LocalDate LUNDI_SUIVANT = LocalDate.of(2026, 12, 14);

    @Test
    @DisplayName("groupés par semaine du lundi, le premier annoncé comme la prochaine disponibilité")
    void groupesParSemaine() {
        JoursReservablesVue vue = JoursReservablesVue.de(List.of(JEUDI, VENDREDI, LUNDI_SUIVANT), null, Locale.FRENCH);

        assertThat(vue.semaines()).extracting(JoursReservablesVue.Semaine::lundi)
                .containsExactly(LocalDate.of(2026, 12, 7), LUNDI_SUIVANT);
        assertThat(vue.semaines().get(0).jours()).extracting(JoursReservablesVue.Jour::valeur)
                .containsExactly("2026-12-10", "2026-12-11");
        assertThat(vue.semaines().get(0).jours().get(0).libelle()).isEqualTo("jeu. 10 déc.");
        assertThat(vue.semaines().stream().flatMap(s -> s.jours().stream()).filter(JoursReservablesVue.Jour::premier))
                .extracting(JoursReservablesVue.Jour::valeur).containsExactly("2026-12-10");
    }

    @Test
    @DisplayName("le jour souhaité reste coché s'il est réservable, sinon le premier l'est")
    void jourCoche() {
        assertThat(JoursReservablesVue.de(List.of(JEUDI, VENDREDI), VENDREDI, Locale.FRENCH).jourChoisi())
                .isEqualTo(VENDREDI);
        assertThat(JoursReservablesVue.de(List.of(JEUDI, VENDREDI), LUNDI_SUIVANT, Locale.FRENCH).jourChoisi())
                .isEqualTo(JEUDI);
    }

    @Test
    @DisplayName("trois semaines d'emblée, les suivantes repliées, ouvertes si le jour coché y est")
    void semainesRepliees() {
        List<LocalDate> jours = IntStream.range(0, 5)
                .mapToObj(i -> JEUDI.plusWeeks(i)).toList();

        JoursReservablesVue vue = JoursReservablesVue.de(jours, null, Locale.FRENCH);
        assertThat(vue.premieres()).hasSize(3);
        assertThat(vue.suivantes()).hasSize(2);
        assertThat(vue.choisiDansLesSuivantes()).isFalse();
        assertThat(JoursReservablesVue.de(jours, JEUDI.plusWeeks(4), Locale.FRENCH).choisiDansLesSuivantes()).isTrue();
    }

    @Test
    @DisplayName("sans jour réservable, rien n'est coché et la liste le dit")
    void aucunJour() {
        JoursReservablesVue vue = JoursReservablesVue.de(List.of(), JEUDI, Locale.FRENCH);

        assertThat(vue.aucun()).isTrue();
        assertThat(vue.jourChoisi()).isNull();
    }
}
