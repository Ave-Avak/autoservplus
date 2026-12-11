package be.autoservplus.intervention.service;

import be.autoservplus.support.RelevesDeTest;
import be.autoservplus.intervention.repository.LigneInterventionRepository;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.catalogue.domain.ChoixPiecesRefuseException;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.facturation.domain.Avoir;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.service.AvoirService;
import be.autoservplus.facturation.service.EncaissementService;
import be.autoservplus.facturation.service.FactureService;
import be.autoservplus.support.FuseauxDeTest;
import be.autoservplus.support.GaragesDeTest;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.common.exception.ConflitConcurrenceException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.communication.service.DetailsDepassementCourriel;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.service.AuteurCourant;
import be.autoservplus.intervention.domain.HistoriqueStatutIntervention;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.domain.LigneIntervention;
import be.autoservplus.intervention.domain.StatutIntervention;
import be.autoservplus.intervention.service.dto.ClotureIntervention;
import be.autoservplus.intervention.repository.HistoriqueStatutInterventionRepository;
import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.intervention.repository.ReleveAnterieur;
import be.autoservplus.intervention.web.dto.InterventionVueMembre;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.ParametreAtelier;
import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.repository.CommandeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.AuditorAware;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("InterventionService")
class InterventionServiceTest {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");
    private static final Instant MAINTENANT = Instant.parse("2026-09-14T09:00:00Z");

    @Mock private InterventionRepository interventions;
    @Mock private LigneInterventionRepository lignes;
    @Mock private HistoriqueStatutInterventionRepository historiques;
    @Mock private PrestationRepository prestations;
    @Mock private PieceRepository pieces;
    @Mock private FactureService factures;
    @Mock private AvoirService avoirs;
    @Mock private EncaissementService encaissements;
    @Mock private CommandeRepository commandes;
    @Mock private VehiculeRepository vehicules;
    @Mock private ParametreAtelierRepository parametres;
    @Mock private AuteurCourant auteurCourant;
    @Mock private AuditorAware<String> auditeur;
    @Mock private GenerateurNumeroIntervention numeros;
    @Mock private ServiceCourriel courriel;
    @Mock private ApplicationEventPublisher evenements;
    @Mock private JournalPiecesIncluses journalPiecesIncluses;

    private Clock horloge;
    private InterventionService service;

    private Utilisateur marie;
    private Vehicule golf;
    private PosteAtelier pont;
    private Prestation vidange;
    private Rdv rdv;

    @BeforeEach
    void setUp() {
        horloge = Clock.fixed(MAINTENANT, BRUXELLES);
        // La ligne nouvelle est enregistrée telle quelle, comme le fait persist.
        Mockito.lenient().when(lignes.save(any())).thenAnswer(appel -> appel.getArgument(0));
        // La clôture lit par le verrou du dépôt : il rend ce que la lecture préparée par le test
        // rend, comme le dépôt réel rend la même ligne, verrouillée. Lenient parce que la plupart
        // des cas ne clôturent pas.
        Mockito.lenient().when(interventions.verrouiller(any()))
                .thenAnswer(appel -> interventions.findByReference(appel.getArgument(0)));
        service = new InterventionService(interventions, lignes, historiques, prestations, pieces, factures, avoirs, encaissements,
                commandes, vehicules, parametres,
                auteurCourant, journalPiecesIncluses, auditeur, numeros, courriel, evenements,
                GaragesDeTest.bruxellois(), new ExecutionPendantRetractation(FuseauxDeTest.bruxelles(), horloge), horloge);

        marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        // Adresse complète : la clôture émet une facture, qui porte l'adresse du client (Q-H-23).
        marie.setRue("Rue de la Loi");
        marie.setCodePostal("1000");
        marie.setLocalite("Bruxelles");
        golf = new Vehicule(marie, "1-ABC-123", "VW", "Golf", Motorisation.DIESEL);
        pont = new PosteAtelier("Pont 1");
        Categorie entretien = new Categorie("ENT", "Entretien", TypeCategorie.SERVICE);
        vidange = new Prestation(entretien, "VID", "Vidange", new BigDecimal("49.00"), 30);
        rdv = new Rdv("RDV-2026-0001", marie, golf, pont, MAINTENANT,
                Duration.ofMinutes(30), List.of(vidange), null);
    }

    @Test
    @DisplayName("creerDepuisRdv cree une nouvelle intervention quand aucune n'existe")
    void creationNouvelle() {
        when(interventions.findByRdvId(any())).thenReturn(Optional.empty());
        when(numeros.prochain()).thenReturn("INT-2026-0001");
        when(interventions.saveAndFlush(any(Intervention.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Intervention creee = service.creerDepuisRdv(rdv);

        assertThat(creee.getStatut()).isEqualTo(StatutIntervention.PLANIFIEE);
        assertThat(creee.getNumero()).isEqualTo("INT-2026-0001");
        assertThat(creee.getLignes()).hasSize(1);
        verify(interventions).saveAndFlush(any(Intervention.class));
    }

    @Test
    @DisplayName("creerDepuisRdv fige le devis initial en HTVA depuis les lignes du RDV (RM-15)")
    void creationRenseigneLeDevisInitial() {
        when(interventions.findByRdvId(any())).thenReturn(Optional.empty());
        when(numeros.prochain()).thenReturn("INT-2026-0001");
        when(interventions.saveAndFlush(any(Intervention.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Intervention creee = service.creerDepuisRdv(rdv);

        // La vidange vaut 49.00 HTVA. Le devis doit valoir le HT, pas le TVAC (59.29).
        assertThat(creee.getMontantDevisInitialHtva())
                .as("Sans devis fige, RM-15 n'a aucune base de comparaison")
                .isNotNull()
                .isEqualByComparingTo("49.00");
        assertThat(creee.devisReferenceHtva()).isEqualByComparingTo("49.00");
        assertThat(creee.getLignes()).allSatisfy(l -> {
            assertThat(l.isAjouteeEnCours()).isFalse();
            assertThat(l.estFacturable()).isTrue();
        });
    }

    @Test
    @DisplayName("creerDepuisRdv est idempotent : retourne l'existante sans doublon")
    void idempotence() {
        Intervention existante = new Intervention("INT-2026-0001", rdv);
        when(interventions.findByRdvId(any())).thenReturn(Optional.of(existante));

        Intervention resultat = service.creerDepuisRdv(rdv);

        assertThat(resultat).isSameAs(existante);
        verify(interventions, never()).saveAndFlush(any());
        verify(numeros, never()).prochain();
    }

    @Test
    @DisplayName("demarrer passe en EN_COURS et sauvegarde")
    void demarrer() {
        Intervention it = new Intervention("INT-2026-0001", rdv);
        UUID ref = it.getReference();
        when(interventions.findByReference(ref)).thenReturn(Optional.of(it));
        when(interventions.saveAndFlush(it)).thenReturn(it);

        Intervention resultat = service.demarrer(ref, false);

        assertThat(resultat.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
        assertThat(resultat.getDebutReel()).isEqualTo(MAINTENANT);
    }

    @Test
    @DisplayName("reference absente -> RessourceIntrouvableException")
    void referenceAbsente() {
        UUID ref = UUID.randomUUID();
        when(interventions.findByReference(ref)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.demarrer(ref, false))
                .isInstanceOf(RessourceIntrouvableException.class);
    }

    @Test
    @DisplayName("OptimisticLockingFailureException -> ConflitConcurrenceException")
    void traduitConflitConcurrence() {
        Intervention it = new Intervention("INT-2026-0001", rdv);
        UUID ref = it.getReference();
        when(interventions.findByReference(ref)).thenReturn(Optional.of(it));
        doThrow(new OptimisticLockingFailureException("stale"))
                .when(interventions).saveAndFlush(it);

        assertThatThrownBy(() -> service.demarrer(ref, false))
                .isInstanceOf(ConflitConcurrenceException.class)
                .hasMessageContaining("rechargez");
    }

    @Test
    @DisplayName("suspendre : EN_COURS -> SUSPENDUE et sauvegarde")
    void suspendre() {
        Intervention it = new Intervention("INT-2026-0001", rdv);
        it.demarrer(MAINTENANT);
        UUID ref = it.getReference();
        when(interventions.findByReference(ref)).thenReturn(Optional.of(it));
        when(interventions.saveAndFlush(it)).thenReturn(it);

        Intervention resultat = service.suspendre(ref);

        assertThat(resultat.getStatut()).isEqualTo(StatutIntervention.SUSPENDUE);
    }

    @Test
    @DisplayName("annuler : bascule en ANNULEE et sauvegarde")
    void annuler() {
        Intervention it = new Intervention("INT-2026-0001", rdv);
        UUID ref = it.getReference();
        when(interventions.findByReference(ref)).thenReturn(Optional.of(it));
        when(interventions.saveAndFlush(it)).thenReturn(it);

        Intervention resultat = service.annuler(ref);

        assertThat(resultat.getStatut()).isEqualTo(StatutIntervention.ANNULEE);
    }

    @Nested
    @DisplayName("depassement de devis (RM-15)")
    class Depassement {

        private static final ZoneId ZONE = ZoneId.of("Europe/Brussels");

        /** Devis initial : la vidange seule, 49,00 € HTVA. Seuil a 53,90 €. */
        private Intervention interventionEnCours() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            it.demarrer(MAINTENANT);
            when(interventions.findByReference(it.getReference())).thenReturn(Optional.of(it));
            when(interventions.saveAndFlush(it)).thenReturn(it);
            return it;
        }

        private Prestation prestationA(String prixHtva) {
            Categorie c = new Categorie("REP", "Reparation", TypeCategorie.SERVICE);
            Prestation p = new Prestation(c, "REP-1", "Plaquettes", new BigDecimal(prixHtva), 60);
            when(prestations.findByReference(p.getReference())).thenReturn(Optional.of(p));
            return p;
        }

        @Test
        @DisplayName("choix des pièces absent sur un forfait qui propose la pose seule : refus traduit, rien n'est ajouté")
        void choixAbsentRefuse() {
            // Dossier propre, sans écriture préparée : le refus ne doit jamais l'atteindre.
            Intervention it = new Intervention("INT-2026-0001", rdv);
            it.demarrer(MAINTENANT);
            when(interventions.findByReference(it.getReference())).thenReturn(Optional.of(it));
            Prestation vidange = prestationA("89.00");
            vidange.fixerPrix(new BigDecimal("89.00"), new BigDecimal("49.00"));
            int lignesAvant = it.getLignes().size();

            assertThatThrownBy(() -> service.ajouterLigneMainOeuvre(it.getReference(), vidange.getReference(),
                    BigDecimal.ONE, null))
                    .isInstanceOfSatisfying(ChoixPiecesRefuseException.class,
                            refus -> assertThat(refus.getCleMessage()).isEqualTo("choix-pieces.erreur.manquant"));
            assertThat(it.getLignes()).hasSize(lignesAvant);
            verify(interventions, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("choix des pièces donné sur un forfait sans pose seule : ignoré")
        void choixIgnoreSansPoseSeule() {
            Intervention it = interventionEnCours();
            Prestation sansChoix = prestationA("20.00");

            LigneIntervention ligne = service.ajouterLigneMainOeuvre(it.getReference(), sansChoix.getReference(),
                    BigDecimal.ONE, ChoixPieces.APPORTEES_PAR_CLIENT);

            assertThat(ligne.getChoixPieces()).isEmpty();
            assertThat(ligne.getPrixUnitaireHtva()).isEqualByComparingTo("20.00");
        }

        @Test
        @DisplayName("ajout au-dela du seuil : bascule et courriel de demande de validation")
        void notifieLeMembreALaBascule() {
            Intervention it = interventionEnCours();
            Prestation chere = prestationA("89.00");

            service.ajouterLigneMainOeuvre(it.getReference(), chere.getReference(), BigDecimal.valueOf(1));

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE);
            ArgumentCaptor<DetailsDepassementCourriel> details =
                    ArgumentCaptor.forClass(DetailsDepassementCourriel.class);
            verify(courriel).envoyerDemandeValidationDepassement(eq(marie), details.capture());
            assertThat(details.getValue().numeroIntervention()).isEqualTo("INT-2026-0001");
            assertThat(details.getValue().vehicule()).isEqualTo("VW Golf (1-ABC-123)");
            // 49,00 et 89,00 hors TVA à 21 % : 59,29 et 107,69, soit 166,98 à payer.
            assertThat(details.getValue().montantInitial()).startsWith("59,29");
            assertThat(details.getValue().montantInitialHtva()).startsWith("49,00");
            assertThat(details.getValue().montantAPayer()).startsWith("166,98");
            assertThat(details.getValue().montantPropose()).startsWith("138,00");
            assertThat(details.getValue().lignesEnAttente()).singleElement().asString().contains("Plaquettes x1 : 107,69");
            assertThat(details.getValue().cheminValidation())
                    .isEqualTo("/mes-interventions/" + it.getReference() + "/validation");
            // La notification de l'espace membre part de cet événement, après la validation.
            verify(evenements).publishEvent(new DepassementSoumisEvent(it.getReference()));
        }

        @Test
        @DisplayName("intervention née d'une commande : le membre de la commande est prévenu, sans rendez-vous")
        void notifieLeTitulaireDUneCommande() {
            Intervention it = interventionEnCours();
            Utilisateur paul = new Utilisateur("paul@exemple.be", "$2a$12$h", "Martin", "Paul",
                    TypeUtilisateur.MEMBRE);
            ReflectionTestUtils.setField(it, "rdv", null);
            ReflectionTestUtils.setField(it, "commande", new Commande("CMD-2026-0009", paul,
                    new BigDecimal("49.00"), new BigDecimal("10.29"), new BigDecimal("59.29"), MAINTENANT));
            Prestation chere = prestationA("89.00");

            service.ajouterLigneMainOeuvre(it.getReference(), chere.getReference(), BigDecimal.valueOf(1));

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE);
            verify(courriel).envoyerDemandeValidationDepassement(eq(paul), any(DetailsDepassementCourriel.class));
            verify(evenements).publishEvent(new DepassementSoumisEvent(it.getReference()));
        }

        @Test
        @DisplayName("entrée directe au garage : le propriétaire du véhicule est prévenu")
        void notifieLeProprietaireDUneEntreeDirecte() {
            Intervention it = interventionEnCours();
            ReflectionTestUtils.setField(it, "rdv", null);
            Prestation chere = prestationA("89.00");

            service.ajouterLigneMainOeuvre(it.getReference(), chere.getReference(), BigDecimal.valueOf(1));

            verify(courriel).envoyerDemandeValidationDepassement(eq(marie), any(DetailsDepassementCourriel.class));
            verify(evenements).publishEvent(new DepassementSoumisEvent(it.getReference()));
        }

        @Test
        @DisplayName("aucun titulaire : la bascule tient, aucun courriel, aucune exception")
        void sansTitulaire() {
            Intervention it = interventionEnCours();
            ReflectionTestUtils.setField(it, "rdv", null);
            marie.anonymiser("jeton", "$2a$12$inerte", MAINTENANT);
            Prestation chere = prestationA("89.00");

            service.ajouterLigneMainOeuvre(it.getReference(), chere.getReference(), BigDecimal.valueOf(1));

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE);
            assertThat(it.titulaire()).isNull();
            verify(courriel, never()).envoyerDemandeValidationDepassement(any(), any());
        }

        private Piece pieceA(String prixHtva, int stock) {
            Categorie c = new Categorie("FRE", "Freinage", TypeCategorie.PIECE);
            Piece p = new Piece(c, "PL-1", "Plaquettes avant", new BigDecimal(prixHtva));
            p.setQuantiteStock(stock);
            when(pieces.findByReference(p.getReference())).thenReturn(Optional.of(p));
            return p;
        }

        @Test
        @DisplayName("une pièce au-delà du seuil fait basculer et prévient le membre (RM-14, RM-15)")
        void pieceAuDelaDuSeuil() {
            Intervention it = interventionEnCours();
            Piece plaquettes = pieceA("89.00", 4);

            service.ajouterLignePiece(it.getReference(), plaquettes.getReference(), (short) 1);

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE);
            assertThat(it.lignesEnAttente()).singleElement()
                    .satisfies(l -> assertThat(l.getPiece()).isSameAs(plaquettes));
            verify(courriel).envoyerDemandeValidationDepassement(eq(marie), any(DetailsDepassementCourriel.class));
            verify(evenements).publishEvent(new DepassementSoumisEvent(it.getReference()));
        }

        @Test
        @DisplayName("une pièce sans stock est admise, le stock n'est pas touché à l'ajout")
        void pieceSansStockAdmise() {
            Intervention it = interventionEnCours();
            Piece plaquettes = pieceA("2.00", 0);

            service.ajouterLignePiece(it.getReference(), plaquettes.getReference(), (short) 2);

            assertThat(it.getLignes()).hasSize(2);
            assertThat(it.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(plaquettes.getQuantiteStock()).isZero();
        }

        @Test
        @DisplayName("une pièce retirée de la vente est refusée, rien n'est écrit (RM-28)")
        void pieceRetireeRefusee() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            it.demarrer(MAINTENANT);
            when(interventions.findByReference(it.getReference())).thenReturn(Optional.of(it));
            Piece plaquettes = pieceA("2.00", 5);
            plaquettes.desactiver();

            assertThatThrownBy(() -> service.ajouterLignePiece(
                    it.getReference(), plaquettes.getReference(), (short) 1))
                    .isInstanceOf(RessourceIntrouvableException.class);
            assertThat(it.getLignes()).hasSize(1);
            verify(interventions, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("ajout sous le seuil : aucun courriel, le garage n'est pas interrompu")
        void pasDeCourrielSousLeSeuil() {
            Intervention it = interventionEnCours();
            Prestation petite = prestationA("2.00");

            service.ajouterLigneMainOeuvre(it.getReference(), petite.getReference(), BigDecimal.valueOf(1));

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            verify(courriel, never()).envoyerDemandeValidationDepassement(any(), any());
        }

        @Test
        @DisplayName("un courriel de dépassement qui ne se rédige pas n'annule pas la bascule déjà écrite")
        void echecCourrielNAnnulePasLaBascule() {
            Intervention it = interventionEnCours();
            Prestation chere = prestationA("89.00");
            doThrow(new RuntimeException("SMTP indisponible"))
                    .when(courriel).envoyerDemandeValidationDepassement(any(), any());

            service.ajouterLigneMainOeuvre(it.getReference(), chere.getReference(), BigDecimal.valueOf(1));

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE);
        }

        @Test
        @DisplayName("valider : le membre proprietaire fait repartir l'intervention")
        void validerParLeProprietaire() {
            Intervention it = interventionEnCours();
            Prestation chere = prestationA("89.00");
            service.ajouterLigneMainOeuvre(it.getReference(), chere.getReference(), BigDecimal.valueOf(1));

            Intervention resultat = service.validerDepassement(it.getReference(), "marie@exemple.be");

            assertThat(resultat.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(resultat.totalFacturableHtva()).isEqualByComparingTo("138.00");
        }

        @Test
        @DisplayName("refuser : lignes conservees hors total, intervention repartie")
        void refuserParLeProprietaire() {
            Intervention it = interventionEnCours();
            Prestation chere = prestationA("89.00");
            service.ajouterLigneMainOeuvre(it.getReference(), chere.getReference(), BigDecimal.valueOf(1));

            Intervention resultat = service.refuserDepassement(it.getReference(), "marie@exemple.be");

            assertThat(resultat.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(resultat.getLignes()).hasSize(2);
            assertThat(resultat.totalFacturableHtva()).isEqualByComparingTo("49.00");
        }

        @Test
        @DisplayName("ownership : un autre membre recoit 404, pas 403 (l'existence n'est pas confirmee)")
        void ownershipSurLesReponses() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            it.demarrer(MAINTENANT);
            UUID ref = it.getReference();
            doReturn(Optional.of(it)).when(interventions).findByReference(ref);

            assertThatThrownBy(() -> service.validerDepassement(ref, "intrus@exemple.be"))
                    .isInstanceOf(RessourceIntrouvableException.class);
            assertThatThrownBy(() -> service.refuserDepassement(ref, "intrus@exemple.be"))
                    .isInstanceOf(RessourceIntrouvableException.class);
            assertThatThrownBy(() -> service.demandeValidation(ref, "intrus@exemple.be"))
                    .isInstanceOf(RessourceIntrouvableException.class);
        }

        /**
         * RM-14 vu du service : le trou de RM-15 se refermait a la source. Un ajout en
         * PLANIFIEE ne passait par aucun controle de seuil. Il est désormais refuse,
         * donc toute ligne parvenue au dossier a franchi le controle. Rien n'est
         * persiste, et aucun courriel de dépassement ne part.
         */
        @Test
        @DisplayName("ajout en PLANIFIEE : refuse, rien n'est ecrit, aucun courriel (RM-14)")
        void ajoutRefuseAvantDemarrage() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            when(interventions.findByReference(it.getReference())).thenReturn(Optional.of(it));
            Prestation chere = prestationA("500.00");

            assertThatThrownBy(() -> service.ajouterLigneMainOeuvre(
                    it.getReference(), chere.getReference(), BigDecimal.valueOf(1)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("RM-14");

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.PLANIFIEE);
            assertThat(it.getLignes()).hasSize(1);
            verify(interventions, never()).saveAndFlush(any());
            verify(courriel, never()).envoyerDemandeValidationDepassement(any(), any());
        }

        @Test
        @DisplayName("demandeValidation hors attente : 404, on n'affiche pas un ecran de decision vide")
        void demandeValidationHorsAttente() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            UUID ref = it.getReference();
            doReturn(Optional.of(it)).when(interventions).findByReference(ref);

            assertThatThrownBy(() -> service.demandeValidation(ref, "marie@exemple.be"))
                    .isInstanceOf(RessourceIntrouvableException.class);
        }
    }

    @Nested
    @DisplayName("chronologie des statuts (F17)")
    class Chronologie {

        /** Dernière ligne d'historique écrite par le service. */
        private HistoriqueStatutIntervention derniereEntree() {
            ArgumentCaptor<HistoriqueStatutIntervention> captor =
                    ArgumentCaptor.forClass(HistoriqueStatutIntervention.class);
            verify(historiques).save(captor.capture());
            return captor.getValue();
        }

        private Intervention interventionChargee() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());
            doReturn(it).when(interventions).saveAndFlush(it);
            return it;
        }

        @Test
        @DisplayName("creerDepuisRdv ecrit exactement une entree null -> PLANIFIEE")
        void creationHistorisee() {
            when(interventions.findByRdvId(any())).thenReturn(Optional.empty());
            when(numeros.prochain()).thenReturn("INT-2026-0001");
            when(interventions.saveAndFlush(any(Intervention.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            service.creerDepuisRdv(rdv);

            HistoriqueStatutIntervention entree = derniereEntree();
            assertThat(entree.getStatutAvant())
                    .as("La naissance du dossier n a pas d etat anterieur")
                    .isNull();
            assertThat(entree.getStatutApres()).isEqualTo(StatutIntervention.PLANIFIEE);
            assertThat(entree.getHorodatage()).isEqualTo(MAINTENANT);
            assertThat(entree.getAuteur())
                    .as("Sans contexte de securite, la transition est systeme")
                    .isNull();
        }

        @Test
        @DisplayName("creerDepuisRdv idempotent : aucune entree au second appel")
        void idempotenceSansEntree() {
            Intervention existante = new Intervention("INT-2026-0001", rdv);
            when(interventions.findByRdvId(any())).thenReturn(Optional.of(existante));

            service.creerDepuisRdv(rdv);

            verify(historiques, never()).save(any());
        }

        @Test
        @DisplayName("demarrer historise PLANIFIEE -> EN_COURS a l'instant de l'horloge")
        void demarrerHistorise() {
            Intervention it = interventionChargee();

            service.demarrer(it.getReference(), false);

            HistoriqueStatutIntervention entree = derniereEntree();
            assertThat(entree.getStatutAvant()).isEqualTo(StatutIntervention.PLANIFIEE);
            assertThat(entree.getStatutApres()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(entree.getHorodatage()).isEqualTo(MAINTENANT);
        }

        @Test
        @DisplayName("suspendre historise EN_COURS -> SUSPENDUE")
        void suspendreHistorise() {
            Intervention it = interventionChargee();
            it.demarrer(MAINTENANT);

            service.suspendre(it.getReference());

            HistoriqueStatutIntervention entree = derniereEntree();
            assertThat(entree.getStatutAvant()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(entree.getStatutApres()).isEqualTo(StatutIntervention.SUSPENDUE);
        }

        @Test
        @DisplayName("reprendre historise SUSPENDUE -> EN_COURS")
        void reprendreHistorise() {
            Intervention it = interventionChargee();
            it.demarrer(MAINTENANT);
            it.suspendre();

            service.reprendre(it.getReference());

            HistoriqueStatutIntervention entree = derniereEntree();
            assertThat(entree.getStatutAvant()).isEqualTo(StatutIntervention.SUSPENDUE);
            assertThat(entree.getStatutApres()).isEqualTo(StatutIntervention.EN_COURS);
        }

        @Test
        @DisplayName("terminer historise EN_COURS -> TERMINEE")
        void terminerHistorise() {
            Intervention it = interventionChargee();
            it.demarrer(MAINTENANT);

            service.terminer(it.getReference(), RelevesDeTest.complet());

            HistoriqueStatutIntervention entree = derniereEntree();
            assertThat(entree.getStatutAvant()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(entree.getStatutApres()).isEqualTo(StatutIntervention.TERMINEE);
            assertThat(entree.getHorodatage()).isEqualTo(MAINTENANT);
        }

        @Test
        @DisplayName("annuler historise PLANIFIEE -> ANNULEE")
        void annulerHistorise() {
            Intervention it = interventionChargee();

            service.annuler(it.getReference());

            HistoriqueStatutIntervention entree = derniereEntree();
            assertThat(entree.getStatutAvant()).isEqualTo(StatutIntervention.PLANIFIEE);
            assertThat(entree.getStatutApres()).isEqualTo(StatutIntervention.ANNULEE);
        }

        @Test
        @DisplayName("valider/refuser un depassement historise aussi : l'historique n'a pas de trou")
        void reponseMembreHistorisee() {
            Intervention it = interventionChargee();
            it.demarrer(MAINTENANT);
            Categorie c = new Categorie("REP", "Reparation", TypeCategorie.SERVICE);
            Prestation chere = new Prestation(c, "REP-1", "Plaquettes", new BigDecimal("89.00"), 60);
            when(prestations.findByReference(chere.getReference())).thenReturn(Optional.of(chere));

            // L'ajout au-delà du seuil bascule l'entité : première entrée historisee.
            service.ajouterLigneMainOeuvre(it.getReference(), chere.getReference(), BigDecimal.valueOf(1));
            // La réponse du membre fait repartir le travail : seconde entrée.
            service.validerDepassement(it.getReference(), "marie@exemple.be");

            ArgumentCaptor<HistoriqueStatutIntervention> captor =
                    ArgumentCaptor.forClass(HistoriqueStatutIntervention.class);
            verify(historiques, Mockito.times(2)).save(captor.capture());
            assertThat(captor.getAllValues().get(0).getStatutApres())
                    .isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE);
            assertThat(captor.getAllValues().get(1).getStatutAvant())
                    .isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE);
            assertThat(captor.getAllValues().get(1).getStatutApres())
                    .isEqualTo(StatutIntervention.EN_COURS);
        }

        @Test
        @DisplayName("transition illegale : l'exception sort du domaine, aucune entree ecrite")
        void transitionIllegaleSansEntree() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());

            // PLANIFIEE -> TERMINEE est interdit par la machine à états.
            assertThatThrownBy(() -> service.terminer(it.getReference(), RelevesDeTest.complet()))
                    .isInstanceOf(IllegalStateException.class);

            verify(historiques, never()).save(any());
            verify(interventions, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("l'auteur de l'entree vient du resolveur, jamais d'un parametre")
        void auteurResoluDepuisLeContexte() {
            Utilisateur admin = new Utilisateur("admin@garage.be", "$2a$12$h", "Garage", "Paul",
                    TypeUtilisateur.ADMINISTRATEUR);
            // La résolution elle-même (contexte de sécurité, anonyme, compte absent)
            // est prouvée par AuteurCourantTest : ici on verifie le raccordement.
            when(auteurCourant.resoudre()).thenReturn(admin);
            Intervention it = interventionChargee();

            service.demarrer(it.getReference(), false);

            assertThat(derniereEntree().getAuteur()).isSameAs(admin);
        }

        @Test
        @DisplayName("la vue membre projette la chronologie sur les percus : les internes fusionnent (RM-16)")
        void vueMembreProjetteLesPercus() {
            when(parametres.courants()).thenReturn(new ParametreAtelier());
            // Pas de stub saveAndFlush ici : lecture pure, Mockito strict le refuserait.
            Intervention it = new Intervention("INT-2026-0001", rdv);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());
            List<HistoriqueStatutIntervention> journal = List.of(
                    new HistoriqueStatutIntervention(it, null,
                            StatutIntervention.PLANIFIEE, MAINTENANT, null, null),
                    new HistoriqueStatutIntervention(it, StatutIntervention.PLANIFIEE,
                            StatutIntervention.EN_COURS, MAINTENANT.plusSeconds(600), null, null),
                    // Suspension et reprise : percues « En cours » toutes les deux,
                    // elles ne doivent produire aucune entrée supplémentaire.
                    new HistoriqueStatutIntervention(it, StatutIntervention.EN_COURS,
                            StatutIntervention.SUSPENDUE, MAINTENANT.plusSeconds(1200), null, null),
                    new HistoriqueStatutIntervention(it, StatutIntervention.SUSPENDUE,
                            StatutIntervention.EN_COURS, MAINTENANT.plusSeconds(1800), null, null),
                    new HistoriqueStatutIntervention(it, StatutIntervention.EN_COURS,
                            StatutIntervention.TERMINEE, MAINTENANT.plusSeconds(2400), null, null));
            when(historiques.findByInterventionOrderByHorodatageAscIdAsc(it)).thenReturn(journal);

            InterventionVueMembre vue = service.interventionDuMembre(
                    it.getReference(), "marie@exemple.be");

            assertThat(vue.chronologie())
                    .extracting(InterventionVueMembre.EntreeChronologieVue::statutApres)
                    .as("5 transitions techniques, 3 etapes percues, dans l ordre")
                    .containsExactly(StatutIntervention.PLANIFIEE, StatutIntervention.EN_COURS,
                            StatutIntervention.TERMINEE);
            assertThat(vue.chronologie().get(0).horodatage())
                    .as("La date arrive à l'heure de l'atelier, fuseau appliqué")
                    .isEqualTo(LocalDateTime.of(2026, 9, 14, 11, 0));
        }

        @Test
        @DisplayName("chronologie d'autrui : 404, le journal n'est meme pas lu")
        void chronologieOwnership() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());

            assertThatThrownBy(() -> service.interventionDuMembre(
                    it.getReference(), "intrus@exemple.be"))
                    .isInstanceOf(RessourceIntrouvableException.class);

            verify(historiques, never()).findByInterventionOrderByHorodatageAscIdAsc(any());
        }
    }

    @Nested
    @DisplayName("evenement de cloture (F17)")
    class EvenementCloture {

        private Intervention interventionChargee() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());
            doReturn(it).when(interventions).saveAndFlush(it);
            return it;
        }

        @Test
        @DisplayName("terminer publie exactement un InterventionTermineeEvent avec la reference")
        void terminerPublie() {
            Intervention it = interventionChargee();
            it.demarrer(MAINTENANT);

            service.terminer(it.getReference(), RelevesDeTest.complet());

            verify(evenements).publishEvent(new InterventionTermineeEvent(it.getReference()));
            Mockito.verifyNoMoreInteractions(evenements);
        }

        @Test
        @DisplayName("demarrer, suspendre, reprendre et annuler ne publient rien")
        void autresTransitionsSansEvenement() {
            Intervention it = interventionChargee();

            service.demarrer(it.getReference(), false);
            service.suspendre(it.getReference());
            service.reprendre(it.getReference());
            service.annuler(it.getReference());

            Mockito.verifyNoInteractions(evenements);
        }

        @Test
        @DisplayName("terminer refuse par le domaine : aucun evenement ne part")
        void transitionRefuseeSansEvenement() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());

            // PLANIFIEE -> TERMINEE est interdit : l'exception sort avant la publication.
            assertThatThrownBy(() -> service.terminer(it.getReference(), RelevesDeTest.complet()))
                    .isInstanceOf(IllegalStateException.class);

            Mockito.verifyNoInteractions(evenements);
        }
    }

    @Test
    @DisplayName("modifierCommentaireAdmin trim et persiste")
    void commentaire() {
        Intervention it = new Intervention("INT-2026-0001", rdv);
        UUID ref = it.getReference();
        doReturn(Optional.of(it)).when(interventions).findByReference(ref);
        doReturn(it).when(interventions).saveAndFlush(it);

        Intervention resultat = service.modifierCommentaireAdmin(ref, "  Piece commandee ");

        assertThat(resultat.getCommentaireAdmin()).isEqualTo("Piece commandee");
    }

    @Nested
    @DisplayName("facture d'atelier à la clôture (A15, RM-17)")
    class FactureALaCloture {

        private Intervention enCours() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            it.demarrer(MAINTENANT);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());
            return it;
        }

        @Test
        @DisplayName("la clôture émet la facture et la confirmation porte son numéro")
        void factureEmise() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            Facture facture = Mockito.mock(Facture.class);
            when(facture.getNumero()).thenReturn("2026-0050");
            when(factures.emettrePourIntervention(it, marie)).thenReturn(Optional.of(facture));

            ClotureIntervention cloture = service.terminer(it.getReference(), RelevesDeTest.complet());

            assertThat(cloture.numeroFacture()).isEqualTo("2026-0050");
            assertThat(cloture.neeDUneCommande()).isFalse();
        }

        private String cleDuRefus(Intervention it, ReleveDeCloture releve) {
            try {
                service.terminer(it.getReference(), releve);
            } catch (ClotureRefuseeException refus) {
                return refus.getCleMessage();
            }
            return null;
        }

        @Test
        @DisplayName("sans kilométrage relevé : clôture refusée, rien d'écrit")
        void sansKilometrage() {
            Intervention it = enCours();

            assertThat(cleDuRefus(it, new ReleveDeCloture(null, RelevesDeTest.CHASSIS)))
                    .isEqualTo("admin.intervention.erreur.kilometrage-manquant");

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            // Le châssis saisi n'est pas enregistré par une clôture refusée.
            assertThat(golf.getNumeroChassis()).isNull();
            verifyNoInteractions(factures);
            verify(interventions, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("châssis ni saisi ni connu du véhicule : clôture refusée")
        void sansChassis() {
            Intervention it = enCours();

            assertThat(cleDuRefus(it, new ReleveDeCloture(RelevesDeTest.KILOMETRAGE, null)))
                    .isEqualTo("admin.intervention.erreur.chassis-manquant");

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(golf.getKilometrage()).isNull();
            verifyNoInteractions(factures);
        }

        @Test
        @DisplayName("châssis déjà connu du véhicule : le garage n'a que le kilométrage à saisir")
        void chassisDejaConnu() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            golf.setNumeroChassis("VF1RFB00X56789012");

            service.terminer(it.getReference(), new ReleveDeCloture(RelevesDeTest.KILOMETRAGE, null));

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.TERMINEE);
            assertThat(golf.getNumeroChassis()).isEqualTo("VF1RFB00X56789012");
        }

        @Test
        @DisplayName("châssis saisi différent de celui du véhicule : la clôture attend la confirmation du garage")
        void chassisDifferentSansConfirmation() {
            Intervention it = enCours();
            golf.setNumeroChassis("SAISIPARLEMEMBRE");

            assertThatThrownBy(() -> service.terminer(it.getReference(), RelevesDeTest.complet()))
                    .isInstanceOfSatisfying(ClotureRefuseeException.class, refus -> {
                        assertThat(refus.getCleMessage()).isEqualTo("admin.intervention.erreur.chassis-different");
                        assertThat(refus.chassisAConfirmer()).isTrue();
                        assertThat(refus.getChassisConnu()).isEqualTo("SAISIPARLEMEMBRE");
                    });
            assertThat(it.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(golf.getNumeroChassis()).isEqualTo("SAISIPARLEMEMBRE");
        }

        @Test
        @DisplayName("le relevé se pose sur le dossier, le châssis confirmé remplace celui du véhicule et l'ancien reste sur le dossier")
        void releveEnregistre() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            golf.setNumeroChassis("SAISIPARLEMEMBRE");

            service.terminer(it.getReference(),
                    new ReleveDeCloture(RelevesDeTest.KILOMETRAGE, RelevesDeTest.CHASSIS, false, true));

            assertThat(it.getKilometrageReleve()).isEqualTo(RelevesDeTest.KILOMETRAGE);
            // Le garage lit le châssis sur le véhicule : sa saisie confirmée remplace celle du
            // membre, gardée sur le dossier (V89_8).
            assertThat(golf.getNumeroChassis()).isEqualTo(RelevesDeTest.CHASSIS);
            assertThat(it.getChassisRemplace()).isEqualTo("SAISIPARLEMEMBRE");
            assertThat(golf.getKilometrage()).isEqualTo(RelevesDeTest.KILOMETRAGE);
        }

        @Test
        @DisplayName("relevé plus bas que le kilométrage connu : gardé sur le dossier, le véhicule ne recule pas")
        void releveSousLeKilometrageConnu() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            golf.mettreAJourKilometrage(200_000);

            service.terminer(it.getReference(), RelevesDeTest.complet());

            assertThat(it.getKilometrageReleve()).isEqualTo(RelevesDeTest.KILOMETRAGE);
            assertThat(golf.getKilometrage()).isEqualTo(200_000);
        }

        private void relevePrecedent(int kilometrage) {
            when(interventions.relevesAnterieurs(any(), any(), any())).thenReturn(List.of(
                    new ReleveAnterieur(kilometrage, Instant.parse("2026-11-12T15:00:00Z"))));
        }

        @Test
        @DisplayName("relevé inférieur au relevé précédent du véhicule : refusé avec ce relevé et sa date")
        void releveInferieurSansConfirmation() {
            Intervention it = enCours();
            relevePrecedent(200_000);
            // La date du relevé précédent se lit dans le fuseau de l'atelier.
            when(parametres.courants()).thenReturn(new ParametreAtelier());

            assertThatThrownBy(() -> service.terminer(it.getReference(), RelevesDeTest.complet()))
                    .isInstanceOfSatisfying(ClotureRefuseeException.class, refus -> {
                        assertThat(refus.getCleMessage()).isEqualTo("admin.intervention.erreur.releve-inferieur");
                        assertThat(refus.attendUneConfirmation()).isTrue();
                        assertThat(refus.getDernierKilometrage()).isEqualTo(200_000);
                        assertThat(refus.getDernierReleveLe()).isEqualTo(LocalDate.of(2026, 11, 12));
                    });

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            assertThat(golf.getNumeroChassis()).isNull();
            verifyNoInteractions(factures);
        }

        @Test
        @DisplayName("relevé inférieur confirmé : clôture acceptée, le dossier garde qui l'a confirmé")
        void releveInferieurConfirme() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            relevePrecedent(200_000);
            Utilisateur admin = new Utilisateur("admin@exemple.be", "$2a$12$h", "Garage", "Admin",
                    TypeUtilisateur.ADMINISTRATEUR);
            when(auteurCourant.resoudre()).thenReturn(admin);

            service.terminer(it.getReference(),
                    new ReleveDeCloture(RelevesDeTest.KILOMETRAGE, RelevesDeTest.CHASSIS, true));

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.TERMINEE);
            assertThat(it.getKilometrageReleve()).isEqualTo(RelevesDeTest.KILOMETRAGE);
            assertThat(it.getReleveInferieurConfirmePar()).isEqualTo("admin@exemple.be");
        }

        @Test
        @DisplayName("relevé égal ou supérieur au précédent : aucune confirmation demandée ni notée")
        void releveQuiAvance() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            relevePrecedent(RelevesDeTest.KILOMETRAGE);

            // Une case cochée sans raison ne laisse aucune trace : rien n'était à confirmer.
            service.terminer(it.getReference(),
                    new ReleveDeCloture(RelevesDeTest.KILOMETRAGE, RelevesDeTest.CHASSIS, true));

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.TERMINEE);
            assertThat(it.getReleveInferieurConfirmePar()).isNull();
        }

        @Test
        @DisplayName("sans titulaire : clôture refusée, rien d'écrit, aucune facture (Q-H-14)")
        void sansTitulaire() {
            Intervention it = enCours();
            ReflectionTestUtils.setField(it, "rdv", null);
            marie.anonymiser("jeton", "$2a$12$inerte", MAINTENANT);

            assertThatThrownBy(() -> service.terminer(it.getReference(), RelevesDeTest.complet()))
                    .isInstanceOf(ClotureRefuseeException.class)
                    .extracting(e -> ((ClotureRefuseeException) e).getCleMessage())
                    .isEqualTo("admin.intervention.erreur.sans-titulaire");
            assertThat(it.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            verifyNoInteractions(factures);
            verify(interventions, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("adresse du client incomplète : clôture refusée, le refus nomme le compte à compléter")
        void sansAdresse() {
            Intervention it = enCours();
            marie.setRue(null);

            assertThatThrownBy(() -> service.terminer(it.getReference(), RelevesDeTest.complet()))
                    .isInstanceOf(ClotureRefuseeException.class)
                    .extracting(e -> ((ClotureRefuseeException) e).getCompteACompleter())
                    .isEqualTo(marie.getReference());
            assertThat(it.getStatut()).isEqualTo(StatutIntervention.EN_COURS);
            verifyNoInteractions(factures);
        }

        @Test
        @DisplayName("annulation de la facture : refusée sans facture, déléguée à la note de crédit sinon")
        void annulationDeLaFacture() {
            Intervention it = enCours();
            when(factures.factureDe(it)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.annulerFactureAtelier(it.getReference(), "Erreur"))
                    .isInstanceOf(RefusTraduit.class)
                    .extracting(e -> ((RefusTraduit) e).getCleMessage())
                    .isEqualTo("admin.intervention.erreur.sans-facture-a-annuler");
            verifyNoInteractions(avoirs);

            Facture facture = Mockito.mock(Facture.class);
            Avoir avoir = Mockito.mock(Avoir.class);
            when(avoir.getNumero()).thenReturn("AV-2026-0003");
            when(factures.factureDe(it)).thenReturn(Optional.of(facture));
            when(avoirs.annulerFactureAtelier(facture, "Erreur")).thenReturn(avoir);

            assertThat(service.annulerFactureAtelier(it.getReference(), "Erreur")).isEqualTo("AV-2026-0003");
        }

        @Test
        @DisplayName("une intervention planifiée est refusée par la machine à états, avant l'adresse")
        void planifieeRefuseeParLaMachine() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());
            marie.setRue(null);

            assertThatThrownBy(() -> service.terminer(it.getReference(), RelevesDeTest.complet()))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    @DisplayName("stock des pièces décompté à la clôture (Q-H-31)")
    class StockALaCloture {

        private Categorie freinage;

        @BeforeEach
        void categorie() {
            freinage = new Categorie("FRE", "Freinage", TypeCategorie.PIECE);
        }

        private Piece piece(long id, String libelle, String prixHtva) {
            Piece p = new Piece(freinage, "P-" + id, libelle, new BigDecimal(prixHtva));
            ReflectionTestUtils.setField(p, "id", id);
            return p;
        }

        /** Devis initial : la vidange seule, 49,00 € HTVA, seuil RM-15 à 53,90 €. */
        private Intervention enCours() {
            Intervention it = new Intervention("INT-2026-0001", rdv);
            it.demarrer(MAINTENANT);
            doReturn(Optional.of(it)).when(interventions).findByReference(it.getReference());
            return it;
        }

        @Test
        @DisplayName("les pièces posées sont décomptées, une ligne refusée par le membre ne l'est pas")
        void decompteDesPiecesPosees() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            Piece filtre = piece(7L, "Filtre", "1.00");
            Piece disques = piece(3L, "Disques", "80.00");
            it.ajouterLignePiece(filtre, (short) 1);
            it.ajouterLignePiece(filtre, (short) 2);
            it.ajouterLignePiece(disques, (short) 1);
            it.refuserDepassement();
            when(pieces.retirerAuPlus(7L, 3, null)).thenReturn(10);

            ClotureIntervention cloture = service.terminer(it.getReference(), RelevesDeTest.complet());

            verify(pieces).retirerAuPlus(7L, 3, null);
            verify(pieces, never()).retirerAuPlus(eq(3L), ArgumentMatchers.anyInt(), any());
            assertThat(cloture.numero()).isEqualTo("INT-2026-0001");
            assertThat(cloture.piecesRameneesAZero()).isEmpty();
        }

        @Test
        @DisplayName("un stock insuffisant ne refuse pas la clôture et nomme la pièce ramenée à zéro")
        void plancherNommeLaPiece() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            it.ajouterLignePiece(piece(7L, "Filtre", "1.00"), (short) 2);
            when(pieces.retirerAuPlus(7L, 2, null)).thenReturn(1);

            ClotureIntervention cloture = service.terminer(it.getReference(), RelevesDeTest.complet());

            assertThat(it.getStatut()).isEqualTo(StatutIntervention.TERMINEE);
            assertThat(cloture.piecesRameneesAZero()).containsExactly("Filtre");
        }

        @Test
        @DisplayName("un stock tout juste suffisant tombe à zéro sans être signalé : le plancher n'a pas joué")
        void stockToutJusteSuffisant() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            it.ajouterLignePiece(piece(7L, "Filtre", "1.00"), (short) 2);
            when(pieces.retirerAuPlus(7L, 2, null)).thenReturn(2);

            assertThat(service.terminer(it.getReference(), RelevesDeTest.complet()).piecesRameneesAZero()).isEmpty();
        }

        @Test
        @DisplayName("une intervention annulée ne décompte rien")
        void annulationSansDecompte() {
            Intervention it = enCours();
            doReturn(it).when(interventions).saveAndFlush(it);
            it.ajouterLignePiece(piece(7L, "Filtre", "1.00"), (short) 2);

            service.annuler(it.getReference());

            verifyNoInteractions(pieces);
        }
    }
}
