package be.autoservplus.reservation.service;

import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.AbonnementAgenda;
import be.autoservplus.reservation.repository.AbonnementAgendaRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("AbonnementAgendaService")
class AbonnementAgendaServiceTest {

    private static final Instant MAINTENANT = Instant.parse("2026-11-26T22:30:00Z");
    /** Le 26 à 22:30 UTC est déjà le 27 à Bruxelles : le jour noté est celui du garage. */
    private static final LocalDate JOUR_AU_GARAGE = LocalDate.of(2026, 11, 27);

    private final AbonnementAgendaRepository abonnements = mock(AbonnementAgendaRepository.class);
    private final UtilisateurRepository utilisateurs = mock(UtilisateurRepository.class);
    private final RdvRepository rdvs = mock(RdvRepository.class);
    private final RedactionAgenda redaction = mock(RedactionAgenda.class);
    private final FuseauGarage fuseau = mock(FuseauGarage.class);

    private AbonnementAgendaService service;
    private Utilisateur marie;

    @BeforeEach
    void setUp() {
        service = new AbonnementAgendaService(abonnements, utilisateurs, rdvs, redaction, fuseau,
                Clock.fixed(MAINTENANT, ZoneOffset.UTC), "https://garage.test/");
        marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        marie.setStatut(StatutUtilisateur.ACTIF);
        ReflectionTestUtils.setField(marie, "id", 7L);
        when(utilisateurs.findByEmail("marie@exemple.be")).thenReturn(Optional.of(marie));
        when(abonnements.save(any())).thenAnswer(appel -> appel.getArgument(0));
        when(fuseau.jour(MAINTENANT)).thenReturn(JOUR_AU_GARAGE);
    }

    @Nested
    @DisplayName("Création")
    class Creation {

        @Test
        @DisplayName("rend l'adresse sur l'URL publique, garde l'empreinte du jeton et jamais le jeton")
        void adresseEtEmpreinte() {
            when(abonnements.actifDuMembre(7L)).thenReturn(Optional.empty());

            String adresse = service.creer("marie@exemple.be");

            assertThat(adresse).matches("https://garage\\.test/agenda/[A-Za-z0-9_-]{43}\\.ics");
            String jeton = adresse.substring("https://garage.test/agenda/".length(), adresse.length() - 4);
            ArgumentCaptor<AbonnementAgenda> cree = ArgumentCaptor.forClass(AbonnementAgenda.class);
            verify(abonnements).save(cree.capture());
            assertThat(cree.getValue().getEmpreinteJeton())
                    .isEqualTo(AbonnementAgendaService.empreinte(jeton))
                    .matches("[0-9a-f]{64}")
                    .doesNotContain(jeton);
        }

        @Test
        @DisplayName("deux créations donnent deux jetons différents")
        void jetonsDistincts() {
            when(abonnements.actifDuMembre(7L)).thenReturn(Optional.empty());

            assertThat(service.creer("marie@exemple.be")).isNotEqualTo(service.creer("marie@exemple.be"));
        }

        @Test
        @DisplayName("révoque et écrit l'abonnement actif avant d'insérer le nouveau")
        void regeneration() {
            AbonnementAgenda ancien = new AbonnementAgenda(marie, "a".repeat(64));
            when(abonnements.actifDuMembre(7L)).thenReturn(Optional.of(ancien));

            service.creer("marie@exemple.be");

            assertThat(ancien.estActif()).isFalse();
            assertThat(ancien.getRevoqueLe()).isEqualTo(MAINTENANT);
            var ordre = inOrder(abonnements);
            ordre.verify(abonnements).saveAndFlush(ancien);
            ordre.verify(abonnements).save(any(AbonnementAgenda.class));
        }
    }

    @Nested
    @DisplayName("Révocation")
    class Revocation {

        @Test
        @DisplayName("révoque l'abonnement actif")
        void actif() {
            AbonnementAgenda abonnement = new AbonnementAgenda(marie, "a".repeat(64));
            when(abonnements.actifDuMembre(7L)).thenReturn(Optional.of(abonnement));

            assertThat(service.revoquer("marie@exemple.be")).isTrue();
            assertThat(abonnement.estActif()).isFalse();
        }

        @Test
        @DisplayName("sans abonnement actif, rien ne change")
        void sansAbonnement() {
            when(abonnements.actifDuMembre(7L)).thenReturn(Optional.empty());

            assertThat(service.revoquer("marie@exemple.be")).isFalse();
        }

        @Test
        @DisplayName("une seconde révocation garde la première date")
        void premiereDateGardee() {
            AbonnementAgenda abonnement = new AbonnementAgenda(marie, "a".repeat(64));
            abonnement.revoquer(MAINTENANT);
            abonnement.revoquer(MAINTENANT.plusSeconds(60));

            assertThat(abonnement.getRevoqueLe()).isEqualTo(MAINTENANT);
        }
    }

    @Nested
    @DisplayName("Lecture par un calendrier")
    class Lecture {

        private static final String JETON = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde";

        @Test
        @DisplayName("rédige les rendez-vous des 30 derniers jours et plus, dans la langue du profil, et note le jour")
        void calendrier() {
            AbonnementAgenda abonnement = new AbonnementAgenda(marie, AbonnementAgendaService.empreinte(JETON));
            ReflectionTestUtils.setField(abonnement, "id", 3L);
            marie.setLangue(Langue.nl);
            when(abonnements.actifParEmpreinte(AbonnementAgendaService.empreinte(JETON)))
                    .thenReturn(Optional.of(abonnement));
            when(rdvs.duMembreDepuis(7L, MAINTENANT.minus(AbonnementAgendaService.RETROSPECTIVE)))
                    .thenReturn(List.of());
            when(redaction.pourLAbonnement(List.of(), Locale.forLanguageTag("nl"))).thenReturn("BEGIN:VCALENDAR");

            assertThat(service.calendrier(JETON)).isEqualTo("BEGIN:VCALENDAR");
            verify(abonnements).noterAcces(3L, JOUR_AU_GARAGE);
        }

        @Test
        @DisplayName("un jeton mal formé répond introuvable sans requête")
        void malForme() {
            for (String jeton : new String[]{null, "", "court", JETON + "x", JETON.replace('A', '/')}) {
                assertThatThrownBy(() -> service.calendrier(jeton)).isInstanceOf(RessourceIntrouvableException.class);
            }
            verify(abonnements, never()).actifParEmpreinte(anyString());
        }

        @Test
        @DisplayName("un jeton inconnu ou révoqué répond introuvable, sans le jeton dans le message")
        void inconnu() {
            when(abonnements.actifParEmpreinte(anyString())).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.calendrier(JETON))
                    .isInstanceOf(RessourceIntrouvableException.class)
                    .message().doesNotContain(JETON);
        }

        @Test
        @DisplayName("un compte suspendu ne publie plus rien")
        void compteSuspendu() {
            marie.setStatut(StatutUtilisateur.SUSPENDU);
            when(abonnements.actifParEmpreinte(anyString()))
                    .thenReturn(Optional.of(new AbonnementAgenda(marie, AbonnementAgendaService.empreinte(JETON))));

            assertThatThrownBy(() -> service.calendrier(JETON)).isInstanceOf(RessourceIntrouvableException.class);
            verify(rdvs, never()).duMembreDepuis(any(), any());
        }
    }
}
