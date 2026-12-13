package be.autoservplus.vente.service;

import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.reservation.service.RetenueCreneauService;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.repository.CommandeRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Créneaux à réserver au paiement d'une commande")
class RendezVousCommandeServiceTest {

    private static final Instant MAINTENANT = Instant.parse("2026-12-13T10:00:00Z");

    @Mock private CommandeRepository commandes;
    @Mock private VehiculeRepository vehicules;
    @Mock private RdvService rdvs;
    @Mock private RdvRepository rendezVous;
    @Mock private FuseauGarage fuseau;
    @Mock private MessageSource messages;
    @Mock private ApplicationEventPublisher evenements;
    @Mock private FenetreExecution fenetres;
    @Mock private RetenueCreneauService retenues;

    /**
     * Une commande de pièces seules n'a aucune prestation à planifier : le paiement ne doit rien
     * réserver, sans erreur. La lecture passait par la garde des pages « À planifier », qui
     * refuse une commande sans prestation, et ReservationDesCreneauxChoisis journalisait ce
     * refus en ERROR à chaque paiement de pièces.
     */
    @Test
    @DisplayName("commande de pièces seules payée : rien à réserver, sans refus")
    void piecesSeules() {
        Utilisateur marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        Commande commande = new Commande("CMD-2026-0042", marie, new BigDecimal("39.98"),
                new BigDecimal("8.40"), new BigDecimal("48.38"), MAINTENANT);
        commande.confirmerPaiement(MAINTENANT.plus(Duration.ofMinutes(5)));
        assertThat(commande.getStatut()).isEqualTo(StatutCommande.PAYEE);
        UUID reference = UUID.randomUUID();
        when(commandes.findByReference(reference)).thenReturn(Optional.of(commande));
        when(commandes.lignesAPlanifier(any())).thenReturn(List.of());
        when(vehicules.findByMembre("marie@exemple.be")).thenReturn(List.of());

        RendezVousCommandeService service = new RendezVousCommandeService(commandes, vehicules, rdvs, rendezVous,
                fuseau, messages, evenements, fenetres, retenues, Clock.fixed(MAINTENANT, ZoneOffset.UTC));

        assertThat(service.creneauxAReserver(reference)).isEmpty();
    }
}
