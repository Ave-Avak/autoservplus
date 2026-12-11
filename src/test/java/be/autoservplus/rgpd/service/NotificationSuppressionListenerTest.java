package be.autoservplus.rgpd.service;

import be.autoservplus.identite.domain.Langue;
import be.autoservplus.communication.service.DetailsSuppressionCompteCourriel;
import be.autoservplus.communication.service.ServiceCourriel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/**
 * Notification de suppression de compte (F23) : elle part a l'adresse <b>capturée</b>,
 * et son échec ne remonte pas.
 */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
@DisplayName("NotificationSuppressionListener")
class NotificationSuppressionListenerTest {

    @Mock private ServiceCourriel courriel;

    private final UUID reference = UUID.randomUUID();

    @Test
    @DisplayName("envoie a l'adresse portee par l'evenement, sans rien recharger")
    void envoiALAdresseCapturee() {
        new NotificationSuppressionListener(courriel).surCompteSupprime(
                new CompteSupprimeEvent("marie@exemple.be", "Marie", reference, Langue.nl));

        ArgumentCaptor<DetailsSuppressionCompteCourriel> capture =
                ArgumentCaptor.forClass(DetailsSuppressionCompteCourriel.class);
        verify(courriel).envoyerConfirmationSuppressionCompte(capture.capture());
        // Recharger le compte ne rendrait que le jeton non routable : l'événement
        // porte l'adresse précisément parce qu'elle n'existe plus en base.
        assertThat(capture.getValue().adresseEmail()).isEqualTo("marie@exemple.be");
        assertThat(capture.getValue().prenom()).isEqualTo("Marie");
        assertThat(capture.getValue().langue()).isEqualTo(Langue.nl);
    }

    @Test
    @DisplayName("une confirmation qui ne part pas ne fait pas échouer la suppression")
    void echecDEnvoiAvale(CapturedOutput journal) {
        doThrow(new IllegalStateException("adresse refusée : marie@exemple.be"))
                .when(courriel).envoyerConfirmationSuppressionCompte(any());

        // AFTER_COMMIT : l'anonymisation est déjà committée, elle ne se rejoue pas.
        // Laisser remonter l'exception ne changerait rien en base et polluerait les
        // journaux d'une erreur qui n'a aucune conséquence pour la personne.
        assertThatCode(() -> new NotificationSuppressionListener(courriel).surCompteSupprime(
                new CompteSupprimeEvent("marie@exemple.be", "Marie", reference, Langue.nl)))
                .doesNotThrowAnyException();

        // Le journal dit où le code a échoué, sans répéter le message de l'exception, qui
        // citait ici l'adresse que la suppression vient d'effacer.
        assertThat(journal.getOut())
                .contains("Confirmation de suppression non envoyée pour le compte " + reference)
                .contains("java.lang.IllegalStateException")
                .contains("NotificationSuppressionListenerTest")
                .doesNotContain("marie@exemple.be");
    }
}
