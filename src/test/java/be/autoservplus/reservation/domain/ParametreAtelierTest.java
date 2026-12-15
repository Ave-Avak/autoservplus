package be.autoservplus.reservation.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("ParametreAtelier")
class ParametreAtelierTest {

    private ParametreAtelier parametres() {
        return new ParametreAtelier();
    }

    @Test
    @DisplayName("porte les valeurs par defaut de la migration")
    void valeursParDefaut() {
        ParametreAtelier p = parametres();
        assertThat(p.zone()).isEqualTo(ZoneId.of("Europe/Brussels"));
        assertThat(p.pas()).isEqualTo(Duration.ofMinutes(30));
        assertThat(p.tampon()).isEqualTo(Duration.ofMinutes(10));
        assertThat(p.delaiMinimal()).isEqualTo(Duration.ofHours(24));
        assertThat(p.horizon()).isEqualTo(Duration.ofDays(60));
        assertThat(p.delaiAnnulation()).isEqualTo(Duration.ofHours(24));
        assertThat(p.isConfirmationAutomatique()).isTrue();
        assertThat(p.getMaxRdvEnAttenteParMembre()).isEqualTo((short) 3);
        assertThat(p.delaiReponse()).isEqualTo(Duration.ofHours(24));
        assertThat(p.delaiRappel()).isEqualTo(Duration.ofHours(24));
        assertThat(p.rappelActif()).isTrue();
    }

    @Test
    @DisplayName("délai de réponse de 2 à 168 heures, délai de rappel de 0 à 168, 0 désactivant le rappel")
    void delaisDeReponseEtDeRappel() {
        ParametreAtelier p = parametres();
        p.modifierDelaiReponse(2);
        p.modifierRappel(0);
        assertThat(p.delaiReponse()).isEqualTo(Duration.ofHours(2));
        assertThat(p.rappelActif()).isFalse();

        assertThatThrownBy(() -> p.modifierDelaiReponse(1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> p.modifierDelaiReponse(169)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> p.modifierRappel(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> p.modifierRappel(169)).isInstanceOf(IllegalArgumentException.class);
        assertThat(p.delaiReponse()).isEqualTo(Duration.ofHours(2));
    }

    @Test
    @DisplayName("accepte une modification dans les bornes")
    void modificationValide() {
        ParametreAtelier p = parametres();
        p.modifier("Europe/Paris", 15, 0, 2, 90, 48, true, 5);

        assertThat(p.pas()).isEqualTo(Duration.ofMinutes(15));
        assertThat(p.tampon()).isZero();
        assertThat(p.delaiMinimal()).isEqualTo(Duration.ofHours(2));
        assertThat(p.horizon()).isEqualTo(Duration.ofDays(90));
        assertThat(p.delaiAnnulation()).isEqualTo(Duration.ofHours(48));
        assertThat(p.isConfirmationAutomatique()).isTrue();
        assertThat(p.getMaxRdvEnAttenteParMembre()).isEqualTo((short) 5);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 10, 20, 90})
    @DisplayName("refuse un pas hors de la liste admise")
    void refuseUnPasInvalide(int pas) {
        assertThatThrownBy(() -> parametres().modifier("Europe/Brussels", pas, 10, 24, 60, 24, false, 3))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("refuse un fuseau inconnu")
    void refuseUnFuseauInconnu() {
        assertThatThrownBy(() -> parametres().modifier("Mars/Olympus", 30, 10, 24, 60, 24, false, 3))
                .isInstanceOf(DateTimeException.class);
    }

    @Test
    @DisplayName("refuse les valeurs hors bornes")
    void refuseHorsBornes() {
        assertThatThrownBy(() -> parametres().modifier("Europe/Brussels", 30, 121, 24, 60, 24, false, 3))
                .hasMessageContaining("tampon");
        assertThatThrownBy(() -> parametres().modifier("Europe/Brussels", 30, 10, 169, 60, 24, false, 3))
                .hasMessageContaining("delai minimal");
        assertThatThrownBy(() -> parametres().modifier("Europe/Brussels", 30, 10, 24, 0, 24, false, 3))
                .hasMessageContaining("horizon");
        assertThatThrownBy(() -> parametres().modifier("Europe/Brussels", 30, 10, 24, 60, 169, false, 3))
                .hasMessageContaining("annulation");
        assertThatThrownBy(() -> parametres().modifier("Europe/Brussels", 30, 10, 24, 60, 24, false, 0))
                .hasMessageContaining("en attente");
    }

    @Test
    @DisplayName("une modification refusee ne change rien")
    void modificationAtomique() {
        ParametreAtelier p = parametres();
        assertThatThrownBy(() -> p.modifier("Europe/Paris", 15, 10, 24, 60, 24, false, 0))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(p.zone()).isEqualTo(ZoneId.of("Europe/Brussels"));
        assertThat(p.pas()).isEqualTo(Duration.ofMinutes(30));
        assertThat(p.isConfirmationAutomatique()).isTrue();
    }

    @Test
    @DisplayName("réglages de l'écran : valeurs dans les bornes appliquées ensemble, une valeur hors bornes ne change rien")
    void modifierReservation() {
        ParametreAtelier p = parametres();
        p.modifierReservation(false, 48, 12, 6, 0);

        assertThat(p.isConfirmationAutomatique()).isFalse();
        assertThat(p.delaiReponse()).isEqualTo(Duration.ofHours(48));
        assertThat(p.delaiMinimal()).isEqualTo(Duration.ofHours(12));
        assertThat(p.delaiAnnulation()).isEqualTo(Duration.ofHours(6));
        assertThat(p.rappelActif()).isFalse();

        assertThatThrownBy(() -> p.modifierReservation(true, 1, 24, 24, 24)).hasMessageContaining("réponse");
        assertThatThrownBy(() -> p.modifierReservation(true, 24, 169, 24, 24)).hasMessageContaining("minimal");
        assertThatThrownBy(() -> p.modifierReservation(true, 24, 24, -1, 24)).hasMessageContaining("annulation");
        assertThatThrownBy(() -> p.modifierReservation(true, 24, 24, 24, 169)).hasMessageContaining("rappel");
        assertThat(p.isConfirmationAutomatique()).isFalse();
        assertThat(p.delaiReponse()).isEqualTo(Duration.ofHours(48));
    }

    @Test
    @DisplayName("délai d'engagement : de quinze jours à l'horizon de réservation")
    void delaiEngagement() {
        ParametreAtelier p = new ParametreAtelier();
        assertThat(p.getDelaiEngagementJours()).isEqualTo((short) 30);

        p.modifierDelaiEngagement(15);
        assertThat(p.getDelaiEngagementJours()).isEqualTo((short) 15);

        assertThatThrownBy(() -> p.modifierDelaiEngagement(14)).hasMessageContaining("engagement");
        assertThatThrownBy(() -> p.modifierDelaiEngagement(p.getHorizonJours() + 1))
                .hasMessageContaining("engagement");
        assertThat(p.getDelaiEngagementJours()).isEqualTo((short) 15);
    }
}
