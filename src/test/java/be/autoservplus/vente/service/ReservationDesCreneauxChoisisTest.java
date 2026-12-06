package be.autoservplus.vente.service;

import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.notification.domain.CibleNotification;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.notification.service.NotificationService;
import be.autoservplus.reservation.service.CreneauIndisponibleException;
import be.autoservplus.vente.service.RendezVousCommandeService.CreneauxAReserver;
import be.autoservplus.vente.service.RendezVousCommandeService.VehiculeChoisissable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Créneau choisi perdu au paiement : la notification ne propose la rétractation que si la
 * commande peut encore être rétractée en entier, rien n'en étant entamé.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ReservationDesCreneauxChoisis, créneau perdu")
class ReservationDesCreneauxChoisisTest {

    private static final UUID COMMANDE = UUID.randomUUID();
    private static final UUID GOLF = UUID.randomUUID();

    @Mock private RendezVousCommandeService rendezVous;
    @Mock private NotificationService notifications;
    @Mock private PlatformTransactionManager transactions;

    private ReservationDesCreneauxChoisis reservation;
    private Utilisateur marie;

    @BeforeEach
    void setUp() {
        marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        reservation = new ReservationDesCreneauxChoisis(rendezVous, notifications, transactions);
        when(rendezVous.creneauxAReserver(COMMANDE)).thenReturn(Optional.of(new CreneauxAReserver(
                marie, "CMD-2026-0012", List.of(new VehiculeChoisissable(GOLF, "Golf 1-ABC-123")))));
        when(rendezVous.reserverLeCreneauChoisi(COMMANDE, GOLF)).thenThrow(new CreneauIndisponibleException(
                CreneauIndisponibleException.PRIS, "pris"));
    }

    @Test
    @DisplayName("rien d'entamé : la notification dit les deux choix, avec le dernier jour de la rétractation")
    void avecRetractation() {
        when(rendezVous.retractationPossibleJusquAu(COMMANDE)).thenReturn(Optional.of(LocalDate.of(2026, 12, 20)));

        reservation.surCommandePayee(new CommandePayeeEvent(COMMANDE));

        verify(notifications).deposer(marie, TypeNotification.CRENEAU_PRIS_AVEC_RETRACTATION,
                CibleNotification.commande(COMMANDE), "CMD-2026-0012", "Golf 1-ABC-123", "2026-12-20");
    }

    @Test
    @DisplayName("commande entamée ou hors délai : la notification propose seulement une autre date et mène à la commande")
    void sansRetractation() {
        when(rendezVous.retractationPossibleJusquAu(COMMANDE)).thenReturn(Optional.empty());

        reservation.surCommandePayee(new CommandePayeeEvent(COMMANDE));

        verify(notifications).deposer(marie, TypeNotification.CRENEAU_CHOISI_PRIS,
                CibleNotification.commande(COMMANDE), "CMD-2026-0012", "Golf 1-ABC-123");
        verify(rendezVous).rendreLaRetenue(any(), any());
    }
}
