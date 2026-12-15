package be.autoservplus.rgpd.service;

import be.autoservplus.avis.repository.AvisRepository;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.devis.repository.DevisRepository;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.service.RevocationSessions;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import be.autoservplus.rgpd.repository.BlocagesSuppressionRepository;
import be.autoservplus.rgpd.repository.DonneesDuMembreSuppressionRepository;
import be.autoservplus.identite.repository.CodeSecoursRepository;
import be.autoservplus.reservation.repository.AbonnementAgendaRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.identite.service.HistoriqueModificationsCompte;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.rgpd.repository.EchangesSuppressionRepository;
import be.autoservplus.rgpd.repository.TracesAuditRepository;
import be.autoservplus.rgpd.repository.VehiculeAnonymisationRepository;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.repository.CommandeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Suppression de compte (F23) : les deux gardes, la capture de l'adresse avant
 * écrasement, et le traitement du parc. La chaîne réelle contre une vraie base est
 * couverte par {@code SuppressionCompteIT}.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SuppressionCompteService")
class SuppressionCompteServiceTest {

    private static final Instant MAINTENANT = Instant.parse("2026-08-23T10:00:00Z");
    private static final String MOT_DE_PASSE = "MonMotDePasse2026!";

    @Mock private UtilisateurRepository utilisateurs;
    @Mock private VehiculeAnonymisationRepository vehicules;
    @Mock private AvisRepository avis;
    @Mock private DevisRepository devis;
    @Mock private EchangesSuppressionRepository echanges;
    @Mock private TracesAuditRepository tracesAudit;
    @Mock private CodeSecoursRepository codesSecours;
    @Mock private AbonnementAgendaRepository abonnementsAgenda;
    @Mock private HistoriqueModificationsCompte historiqueCompte;
    @Mock private ApplicationEventPublisher evenements;
    @Mock private CommandeRepository commandes;
    @Mock private RevocationSessions revocation;
    @Mock private BlocagesSuppressionRepository blocages;
    @Mock private DonneesDuMembreSuppressionRepository donnees;
    @Mock private RdvRepository rendezVous;

    /** Encodeur réel : la re-authentification doit être exercée, pas simulée. */
    private final PasswordEncoder encodeur = new BCryptPasswordEncoder(4);

    private SuppressionCompteService service;
    private Utilisateur marie;

    @BeforeEach
    void setUp() {
        service = new SuppressionCompteService(utilisateurs, vehicules, avis, devis, echanges, tracesAudit,
                codesSecours, abonnementsAgenda, historiqueCompte, encodeur, evenements, Clock.fixed(MAINTENANT, ZoneId.of("Europe/Brussels")), commandes,
                revocation, blocages, donnees, rendezVous);
        marie = new Utilisateur("marie@exemple.be", encodeur.encode(MOT_DE_PASSE),
                "Dupont", "Marie", TypeUtilisateur.MEMBRE);
    }

    private void compteExiste() {
        when(utilisateurs.findByEmail("marie@exemple.be"))
                .thenReturn(Optional.of(marie));
    }

    private void parcVide() {
        when(vehicules.tousLesVehicules(marie.getId())).thenReturn(List.of());
        when(utilisateurs.saveAndFlush(marie)).thenReturn(marie);
        when(tracesAudit.anonymiser(anyString(), anyString())).thenReturn(7);
    }

    private Vehicule vehicule(String plaque) {
        return new Vehicule(marie, plaque, "VW", "Golf", Motorisation.DIESEL);
    }

    @Nested
    @DisplayName("gardes")
    class Gardes {

        @Test
        @DisplayName("mot de passe incorrect : rien n'est ecrit")
        void motDePasseIncorrect() {
            compteExiste();

            assertThatThrownBy(() -> service.supprimer(
                    "marie@exemple.be", "mauvais", "SUPPRIMER"))
                    .isInstanceOf(ReauthentificationEchoueeException.class);

            assertThat(marie.estAnonymise()).isFalse();
            assertThat(marie.getEmail()).isEqualTo("marie@exemple.be");
            verify(vehicules, never()).tousLesVehicules(any());
            verify(devis, never()).supprimerDuMembre(any());
            verify(echanges, never()).supprimerLesFils(any());
            verify(echanges, never()).supprimerLesNotifications(any());
            verify(abonnementsAgenda, never()).supprimerDuMembre(any());
            verify(tracesAudit, never()).anonymiser(anyString(), anyString());
            verify(evenements, never()).publishEvent(any(CompteSupprimeEvent.class));
            verify(revocation, never()).revoquer(any());
        }

        @Test
        @DisplayName("prestation payée ni exécutée ni remboursée : refus motivé, rien n'est écrit")
        void prestationPayeeNonExecutee() {
            compteExiste();
            Mockito.when(commandes.avecPrestationPayeeNonExecutee(any()))
                    .thenReturn(List.of(Mockito.mock(Commande.class)));

            assertThatThrownBy(() -> service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER"))
                    .isInstanceOf(PrestationPayeeNonExecuteeException.class);

            assertThat(marie.estAnonymise()).isFalse();
            verify(devis, never()).supprimerDuMembre(any());
        }

        @Test
        @DisplayName("dossier d'atelier ouvert : refus temporaire, rien n'est écrit")
        void dossierOuvert() {
            compteExiste();
            Mockito.when(blocages.dossiersOuverts(any()))
                    .thenReturn(List.of(Mockito.mock(BlocagesSuppressionRepository.ObjetBloquant.class)));

            assertThatThrownBy(() -> service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER"))
                    .isInstanceOf(DossierOuvertException.class);

            assertThat(marie.estAnonymise()).isFalse();
            verify(revocation, never()).revoquer(any());
        }

        @Test
        @DisplayName("rétractation non traitée : refus temporaire, rien n'est écrit")
        void retractationEnAttente() {
            compteExiste();
            Mockito.when(blocages.retractationsEnAttente(any()))
                    .thenReturn(List.of(Mockito.mock(BlocagesSuppressionRepository.ObjetBloquant.class)));

            assertThatThrownBy(() -> service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER"))
                    .isInstanceOf(RetractationEnAttenteException.class);

            assertThat(marie.estAnonymise()).isFalse();
            verify(devis, never()).supprimerDuMembre(any());
        }

        @Test
        @DisplayName("commande qui attend son paiement : refus temporaire, rien n'est écrit")
        void commandeAPayer() {
            compteExiste();
            Mockito.when(blocages.commandesAPayer(any()))
                    .thenReturn(List.of(Mockito.mock(BlocagesSuppressionRepository.ObjetBloquant.class)));

            assertThatThrownBy(() -> service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER"))
                    .isInstanceOf(CommandeAPayerException.class);

            assertThat(marie.estAnonymise()).isFalse();
            verify(devis, never()).supprimerDuMembre(any());
        }

        @Test
        @DisplayName("mot de passe absent : refus propre, pas d'exception technique")
        void motDePasseAbsent() {
            compteExiste();

            // BCrypt n'accepte pas le null : il est écarté avant l'appel à l'encodeur.
            assertThatThrownBy(() -> service.supprimer("marie@exemple.be", null, "SUPPRIMER"))
                    .isInstanceOf(ReauthentificationEchoueeException.class);
            assertThatThrownBy(() -> service.supprimer("marie@exemple.be", "", "SUPPRIMER"))
                    .isInstanceOf(ReauthentificationEchoueeException.class);
        }

        @Test
        @DisplayName("confirmation absente ou mal recopiee : rien n'est ecrit")
        void confirmationInvalide() {
            compteExiste();

            for (String saisie : new String[]{null, "", "   ", "SUPPRIME", "SUPPRIMER!", "EFFACER"}) {
                assertThatThrownBy(() -> service.supprimer(
                        "marie@exemple.be", MOT_DE_PASSE, saisie))
                        .isInstanceOf(ConfirmationSuppressionInvalideException.class);
            }
            assertThat(marie.estAnonymise()).isFalse();
            verify(evenements, never()).publishEvent(any(CompteSupprimeEvent.class));
        }

        @Test
        @DisplayName("les espaces autour du mot et la casse sont tolérés")
        void confirmationNettoyee() {
            compteExiste();
            parcVide();

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "  Supprimer  ");

            assertThat(marie.estAnonymise()).isTrue();
        }

        @ParameterizedTest(name = "{0} : {1}")
        @CsvSource({"fr, SUPPRIMER", "nl, VERWIJDEREN", "en, DELETE"})
        @DisplayName("un mot par langue de l'écran, accepté en minuscules")
        void motDeChaqueLangue(String langue, String mot) {
            assertThat(SuppressionCompteService.motDeConfirmation(Locale.of(langue))).isEqualTo(mot);
            compteExiste();
            parcVide();

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, mot.toLowerCase(Locale.ROOT));

            assertThat(marie.estAnonymise()).isTrue();
        }

        @Test
        @DisplayName("langue sans mot propre : repli sur le français")
        void repliSurLeFrancais() {
            assertThat(SuppressionCompteService.motDeConfirmation(Locale.GERMAN)).isEqualTo("SUPPRIMER");
        }

        @Test
        @DisplayName("une adresse inconnue remonte comme introuvable")
        void compteInconnu() {
            when(utilisateurs.findByEmail("fantome@exemple.be"))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.supprimer(
                    "fantome@exemple.be", MOT_DE_PASSE, "SUPPRIMER"))
                    .isInstanceOf(RessourceIntrouvableException.class);
        }
    }

    @Nested
    @DisplayName("anonymisation")
    class Anonymisation {

        @Test
        @DisplayName("l'adresse est capturee AVANT l'ecrasement et voyage dans l'evenement")
        void adresseCapturee() {
            compteExiste();
            parcVide();

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER");

            ArgumentCaptor<CompteSupprimeEvent> capture =
                    ArgumentCaptor.forClass(CompteSupprimeEvent.class);
            verify(evenements).publishEvent(capture.capture());
            CompteSupprimeEvent evenement = capture.getValue();
            // Recharger après coup ne donnerait que le jeton non routable : sans
            // capture, le courriel de confirmation n'aurait plus de destinataire.
            assertThat(evenement.adresseEmail()).isEqualTo("marie@exemple.be");
            assertThat(evenement.prenom()).isEqualTo("Marie");
            assertThat(evenement.reference()).isEqualTo(marie.getReference());
            assertThat(marie.getEmail()).isNotEqualTo("marie@exemple.be");
        }

        @Test
        @DisplayName("le jeton de substitution est non routable et le hachage reste un vrai BCrypt")
        void jetonEtHachage() {
            compteExiste();
            parcVide();

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER");

            // TLD réservé par la RFC 2606 : aucun envoi accidentel ne partira.
            assertThat(marie.getEmail()).endsWith("@supprime.invalid");
            // Format BCrypt conservé : l'ancien mot de passe ne connecte plus, et la
            // vérification refuse proprement au lieu de lever sur un format invalide.
            assertThat(marie.getMotDePasseHache()).hasSize(60).startsWith("$2");
            assertThat(encodeur.matches(MOT_DE_PASSE, marie.getMotDePasseHache())).isFalse();
        }

        @Test
        @DisplayName("le balayage des traces d'audit porte l'ancienne adresse et le jeton")
        void balayageDesTraces() {
            compteExiste();
            parcVide();

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER");

            verify(tracesAudit).anonymiser("marie@exemple.be", marie.getEmail());
            // Le compte est écrit avant le balayage : sinon l'audit JPA reposerait
            // updated_by = adresse du membre après le passage du balayage.
            verify(utilisateurs).saveAndFlush(marie);
        }

        @Test
        @DisplayName("les sessions du membre tombent avec son compte, cherchées par l'adresse d'avant l'anonymisation")
        void sessionsRevoquees() {
            compteExiste();
            parcVide();

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER");

            verify(revocation).revoquer("marie@exemple.be");
        }

        @Test
        @DisplayName("rendez-vous à venir annulé, garage seul averti, panier vidé et IP sans commande effacée")
        void rendezVousPanierEtConsentements() {
            compteExiste();
            parcVide();
            Rdv rdv = mock(Rdv.class);
            UUID reference = UUID.randomUUID();
            when(rdv.getReference()).thenReturn(reference);
            when(rendezVous.aVenirDuMembre(any(), any())).thenReturn(List.of(rdv));

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER");

            verify(rdv).annulerALaSuppressionDuCompte(MAINTENANT);
            verify(evenements).publishEvent(new RdvStatutModifieEvent(reference,
                    RdvStatutModifieEvent.Origine.SUPPRESSION_DU_COMPTE, null));
            verify(donnees).viderLePanier(any());
            verify(donnees).effacerAdressesIpHorsCommande(any());
            verify(donnees).effacerCommentairesDesRendezVous(any());
        }

        @Test
        @DisplayName("devis, fils, notifications et abonnements à l'agenda du membre supprimés avant l'anonymisation du compte")
        void devisSupprimes() {
            compteExiste();
            parcVide();

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER");

            InOrder ordre = inOrder(devis, echanges, abonnementsAgenda, utilisateurs);
            ordre.verify(devis).supprimerDuMembre(marie.getId());
            ordre.verify(echanges).supprimerLesFils(marie.getId());
            ordre.verify(echanges).supprimerLesNotifications(marie.getId());
            ordre.verify(abonnementsAgenda).supprimerDuMembre(marie.getId());
            ordre.verify(utilisateurs).saveAndFlush(marie);
        }
    }

    @Nested
    @DisplayName("parc de vehicules")
    class Parc {

        @Test
        @DisplayName("un vehicule sans historique est supprime physiquement")
        void vehiculeSansHistorique() {
            compteExiste();
            Vehicule golf = vehicule("1-ABC-123");
            when(vehicules.tousLesVehicules(marie.getId())).thenReturn(List.of(golf));
            when(vehicules.nombreReferencesHistoriques(golf.getId())).thenReturn(0L);
            when(utilisateurs.saveAndFlush(marie)).thenReturn(marie);
            when(tracesAudit.anonymiser(anyString(), anyString())).thenReturn(3);

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER");

            verify(vehicules).supprimerPhysiquement(golf.getId());
            verify(vehicules, never()).saveAndFlush(any(Vehicule.class));
        }

        @Test
        @DisplayName("un vehicule reference par un historique est anonymise, pas supprime")
        void vehiculeAvecHistorique() {
            compteExiste();
            Vehicule golf = vehicule("1-ABC-123");
            when(vehicules.tousLesVehicules(marie.getId())).thenReturn(List.of(golf));
            when(vehicules.nombreReferencesHistoriques(golf.getId())).thenReturn(2L);
            lenient().when(vehicules.saveAndFlush(golf)).thenReturn(golf);
            when(utilisateurs.saveAndFlush(marie)).thenReturn(marie);
            when(tracesAudit.anonymiser(anyString(), anyString())).thenReturn(3);

            service.supprimer("marie@exemple.be", MOT_DE_PASSE, "SUPPRIMER");

            // Les FK ON DELETE RESTRICT interdisent la suppression physique : le
            // patron RM-29 anonymise à la place, l'historique reste lisible.
            verify(vehicules, never()).supprimerPhysiquement(any());
            assertThat(golf.getPlaque()).isNotEqualTo("1-ABC-123").startsWith("ANON-");
            assertThat(golf.getNumeroChassis()).isNull();
            assertThat(golf.getKilometrage()).isNull();
            assertThat(golf.isActif()).isFalse();
            // Marque et modèle restent : ils décrivent un objet, pas une personne.
            assertThat(golf.getMarque()).isEqualTo("VW");
        }
    }
}
