package be.autoservplus.intervention.service;

import be.autoservplus.support.RelevesDeTest;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.communication.service.DetailsInterventionTerminee;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.domain.StatutIntervention;
import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.PosteAtelierRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Contrat transactionnel de la notification de clôture (F17) contre un vrai
 * PostgreSQL : le courriel part APRÈS le commit de {@code terminer}, jamais dans
 * une transaction rollbackee.
 *
 * <p>Volontairement <b>sans</b> {@code @Transactional} de classe, contrairement aux
 * autres IT : envelopper les tests dans une transaction rollbackee empêcherait tout
 * commit, et le listener {@code AFTER_COMMIT} ne se déclencherait jamais. Le contrat
 * testé est précisément le commit. Conséquence : les données insérées restent en base
 * du conteneur (jetable, un par classe), d'où les fixtures à suffixe unique.</p>
 */
@SpringBootTest
@WithMockUser(username = "admin@garage.be", roles = "ADMINISTRATEUR")
@DisplayName("Notification de cloture d'intervention (integration)")
class NotificationInterventionIT extends SocleIntegration {

    /** Numéros de RDV et créneaux uniques : sans rollback, chaque test laisse ses données. */
    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);

    @Autowired private InterventionService service;
    @Autowired private InterventionRepository interventions;
    @Autowired private GenerateurNumeroIntervention numeros;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private PrestationRepository prestations;
    @Autowired private PosteAtelierRepository postes;
    @Autowired private RdvRepository rdvs;
    @Autowired private TransactionTemplate transactions;

    @MockitoBean private ServiceCourriel courriel;

    @BeforeEach
    void setUp() {
        // Fixtures partagées, créées au premier test puis reutilisées : sans rollback,
        // une recreation violerait les contraintes d'unicité (email, plaque).
        transactions.executeWithoutResult(statut -> {
            Utilisateur marie = utilisateurs.findByEmail("marie@exemple.be")
                    .orElseGet(() -> utilisateurs.save(MembresDeTest.membre(
                            "marie@exemple.be", "$2a$12$h", "Dupont", "Marie")));
            // Un autre test du même contexte a pu créer ce compte sans adresse : la clôture
            // émet une facture, qui porte l'adresse du client.
            marie.setRue(MembresDeTest.RUE);
            marie.setCodePostal(MembresDeTest.CODE_POSTAL);
            marie.setLocalite(MembresDeTest.LOCALITE);
            if (vehicules.findAll().stream().noneMatch(v -> "1-ABC-123".equals(v.getPlaque()))) {
                vehicules.save(new Vehicule(marie, "1-ABC-123", "VW", "Golf", Motorisation.DIESEL));
            }
        });
    }

    /**
     * Un RDV sur un créneau unique (contrainte d'exclusion) et son intervention
     * EN_COURS. La fixture est construite DANS une transaction : le constructeur de
     * {@code Rdv} vérifie RM-06 via {@code vehicule.appartientA(membre)}, et le membre
     * d'un véhicule recharge est un proxy lazy, hors session, il ne s'initialise pas.
     * La transaction est committée avant le test : c'est le commit de {@code terminer},
     * pas celui-ci, que le test observe.
     */
    private UUID interventionEnCours() {
        UUID ref = transactions.execute(statut -> {
            int n = COMPTEUR.getAndIncrement();
            Utilisateur marie = utilisateurs.findByEmail("marie@exemple.be").orElseThrow();
            Vehicule golf = vehicules.findAll().stream()
                    .filter(v -> "1-ABC-123".equals(v.getPlaque()))
                    .findFirst().orElseThrow();
            // Catalogue et postes seedés par V16/V17 : on réutilise plutôt que dupliquer.
            Prestation prestation = prestations.findByActifTrueOrderByLibelleAsc().get(0);
            PosteAtelier poste = postes.findAll().get(0);
            Rdv rdv = rdvs.saveAndFlush(new Rdv("RDV-IT-NOTIF-%04d".formatted(n), marie, golf, poste,
                    Instant.parse("2026-12-01T06:00:00Z").plus(Duration.ofHours(n)),
                    Duration.ofMinutes(30), List.of(prestation), null));
            return interventions.saveAndFlush(new Intervention(numeros.prochain(), rdv)).getReference();
        });
        service.demarrer(ref, false);
        return ref;
    }

    @Test
    @DisplayName("apres commit de terminer, le courriel part avec les donnees du membre")
    void courrielApresCommit() {
        UUID ref = interventionEnCours();

        service.terminer(ref, RelevesDeTest.complet());

        // Le listener AFTER_COMMIT s'exécute de manière synchrone au commit : la
        // vérification peut suivre immédiatement l'appel.
        ArgumentCaptor<DetailsInterventionTerminee> captor =
                ArgumentCaptor.forClass(DetailsInterventionTerminee.class);
        verify(courriel).envoyerInterventionTerminee(captor.capture());
        DetailsInterventionTerminee details = captor.getValue();
        assertThat(details.adresseEmail()).isEqualTo("marie@exemple.be");
        assertThat(details.prenom()).isEqualTo("Marie");
        assertThat(details.libelleVehicule()).isEqualTo("VW Golf");
        assertThat(details.immatriculation()).isEqualTo("1-ABC-123");
        // Le document de fin de travaux est joint : un PDF, au nom du dossier.
        assertThat(details.documentFinDeTravaux().typeMime()).isEqualTo("application/pdf");
        assertThat(details.documentFinDeTravaux().nomFichier()).endsWith(".pdf");
        assertThat(new String(details.documentFinDeTravaux().contenu(), 0, 4,
                StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        assertThat(details.cheminSuivi()).isEqualTo("/mes-interventions/" + ref);
        assertThat(interventions.findByReference(ref).orElseThrow().getStatut())
                .isEqualTo(StatutIntervention.TERMINEE);
    }

    @Test
    @DisplayName("transaction rollbackee : aucun courriel, l'evenement meurt avec la transaction")
    void rollbackSansCourriel() {
        UUID ref = interventionEnCours();

        transactions.executeWithoutResult(statut -> {
            service.terminer(ref, RelevesDeTest.complet());
            statut.setRollbackOnly();
        });

        verify(courriel, never()).envoyerInterventionTerminee(any());
        assertThat(interventions.findByReference(ref).orElseThrow().getStatut())
                .as("Le rollback doit avoir efface la transition elle-meme")
                .isEqualTo(StatutIntervention.EN_COURS);
    }

    @Test
    @DisplayName("courriel de clôture qui ne se rédige pas : la clôture validée ne retombe pas en erreur")
    void echecCourrielSansEffetSurLaCloture() {
        UUID ref = interventionEnCours();
        doThrow(new RuntimeException("SMTP indisponible"))
                .when(courriel).envoyerInterventionTerminee(any());

        assertThatCode(() -> service.terminer(ref, RelevesDeTest.complet())).doesNotThrowAnyException();

        assertThat(interventions.findByReference(ref).orElseThrow().getStatut())
                .isEqualTo(StatutIntervention.TERMINEE);
    }
}
