package be.autoservplus.notification.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Types de notification")
class TypeNotificationTest {

    /**
     * La colonne {@code notification.type} fait 40 caractères (V7). Un nom plus long fait
     * échouer le dépôt de la notification, et le listener avale l'échec après l'avoir
     * journalisé : la notification manque sans que rien ne casse.
     */
    @Test
    @DisplayName("chaque nom tient dans la colonne notification.type")
    void nomsDansLaColonne() {
        assertThat(Arrays.stream(TypeNotification.values()).map(Enum::name))
                .allSatisfy(nom -> assertThat(nom.length()).as(nom).isLessThanOrEqualTo(40));
    }
}
