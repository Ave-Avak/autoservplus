package be.autoservplus.vente.service;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.MotifAnnulationCommande;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.Panier;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PaiementService")
class PaiementServiceTest {

    private static final String EMAIL = "marie@exemple.be";
    private static final Instant MAINTENANT = Instant.parse("2026-09-14T09:00:00Z");

    @Mock private PaiementRepository paiements;
    @Mock private CommandeRepository commandes;
    @Mock private PieceRepository pieces;
    @Mock private PrestatairePaiement prestataire;
    @Mock private ApplicationEventPublisher evenements;

    private PaiementService service;

    private Utilisateur marie;
    private Piece plaquettes;
    private Piece ampoule;
    private Commande commande;
    private Panier panier;

    @BeforeEach
    void setUp() {
        service = new PaiementService(paiements, commandes, pieces, prestataire, evenements,
                TransactionOperations.withoutTransaction(),
                () -> Optional.of("systeme"),
                Clock.fixed(MAINTENANT, ZoneId.of("Europe/Brussels")),
                // Barre finale volontaire : elle verifie que le service la retire au
                // lieu de produire une URL a double séparateur.
                "https://garage.example/");

        marie = new Utilisateur(EMAIL, "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        Categorie freinage = new Categorie("FRE", "Freinage", TypeCategorie.PIECE);
        plaquettes = new Piece(freinage, "FRE-001", "Plaquettes avant", new BigDecimal("19.99"));
        plaquettes.setQuantiteStock(10);
        ReflectionTestUtils.setField(plaquettes, "id", 1L);
        ampoule = new Piece(freinage, "ECL-001", "Ampoule H7", new BigDecimal("10.01"));
        ampoule.setTauxTva(new BigDecimal("6.00"));
        ampoule.setQuantiteStock(5);
        ReflectionTestUtils.setField(ampoule, "id", 2L);

        // Commande issue du panier RM-30 du module : 2 plaquettes + 3 ampoules, 80,21 TVAC.
        panier = new Panier(marie);
        panier.ajouterPiece(plaquettes, 2);
        panier.ajouterPiece(ampoule, 3);
        commande = new Commande("CMD-2026-0001", marie,
                new BigDecimal("70.01"), new BigDecimal("10.20"), new BigDecimal("80.21"),
                MAINTENANT);
        ReflectionTestUtils.setField(commande, "id", 10L);
        commande.reprendreLignes(panier.getLignes());
    }

    /** Paiement initie et connu du repository sous sa référence prestataire. */
    private Paiement paiementInitie() {
        Paiement paiement = new Paiement(commande, commande.getMontantTvac(), MAINTENANT);
        paiement.enregistrerReferencePrestataire("tr_fictif_0001");
        // Seule une notification vérifie l'existence avant de relire : la reprise d'une
        // tentative verrouille le paiement directement.
        lenient().when(paiements.existsByReferenceMollie("tr_fictif_0001")).thenReturn(true);
        when(paiements.verrouillerParReferenceMollie("tr_fictif_0001")).thenReturn(Optional.of(paiement));
        return paiement;
    }

    private void statutAuthentique(StatutPaiement statut) {
        when(prestataire.lireEtat("tr_fictif_0001")).thenReturn(EtatPaiement.de(statut));
    }

    private void etatAuthentique(StatutPaiement statut, String methode) {
        when(prestataire.lireEtat("tr_fictif_0001"))
                .thenReturn(new EtatPaiement(statut, methode));
    }

    /**
     * Stubs du chemin « confirme » : verrou commande, lignes triées, décompte. La doublure
     * de {@code retirerAuPlus} fait ce que fait la base : plancher à zéro, stock d'avant
     * rendu. Le stock se lit donc sur les pièces de test.
     */
    private void cheminConfirmation() {
        when(commandes.verrouillerParId(10L)).thenReturn(Optional.of(commande));
        when(commandes.lignesDe(commande)).thenReturn(panier.getLignes());
        when(pieces.retirerAuPlus(anyLong(), anyInt(), eq("systeme"))).thenAnswer(appel -> {
            Piece piece = appel.<Long>getArgument(0) == 1L ? plaquettes : ampoule;
            int avant = piece.getQuantiteStock();
            int servi = Math.min(avant, appel.<Integer>getArgument(1));
            if (servi > 0) {
                piece.retirerDuStock(servi);
            }
            return avant;
        });
        when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));
        when(commandes.saveAndFlush(any(Commande.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Nested
    @DisplayName("initiation")
    class Initiation {

        @Test
        @DisplayName("commande EN_ATTENTE_PAIEMENT : Paiement INITIE, reference stockee, URL rendue")
        void initiationNominale() {
            commandeAPayer();
            when(prestataire.creerPaiement(any(DemandePaiement.class)))
                    .thenReturn(new PaiementCree("tr_fictif_0001", "/paiement-fictif/tr_fictif_0001"));
            when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart).isEqualTo(DepartPaiement.vers("/paiement-fictif/tr_fictif_0001"));
            // La commande est verrouillée avant la création, comme par le webhook.
            verify(commandes).verrouillerParId(10L);
            ArgumentCaptor<Paiement> captor = ArgumentCaptor.forClass(Paiement.class);
            verify(paiements).saveAndFlush(captor.capture());
            Paiement paiement = captor.getValue();
            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.INITIE);
            assertThat(paiement.getReferenceMollie()).isEqualTo("tr_fictif_0001");
            // La page de la création est gardée : c'est elle qui reprend une tentative que
            // le prestataire laisse ouverte sans plus en rendre l'adresse.
            assertThat(paiement.getUrlPaiement()).isEqualTo("/paiement-fictif/tr_fictif_0001");
            assertThat(paiement.getMontant()).isEqualByComparingTo("80.21");
            assertThat(paiement.getDateInitiation()).isEqualTo(MAINTENANT);

            // La clé d'idempotence du paiement accompagne bien la demande au prestataire.
            ArgumentCaptor<DemandePaiement> demande = ArgumentCaptor.forClass(DemandePaiement.class);
            verify(prestataire).creerPaiement(demande.capture());
            assertThat(demande.getValue().cleIdempotence()).isEqualTo(paiement.getCleIdempotence());

            // Les deux adresses remises au prestataire sont ABSOLUES et dérivées de
            // l'URL publique : le prestataire renvoie un navigateur depuis l'extérieur,
            // et notifie un serveur sans session : ni l'un ni l'autre ne saurait quoi
            // faire d'un chemin relatif. La barre finale de la configuration est retirée.
            assertThat(demande.getValue().urlRetour())
                    .isEqualTo("https://garage.example/commande/"
                            + commande.getReference() + "/retour");
            assertThat(demande.getValue().urlNotification())
                    .isEqualTo("https://garage.example/webhooks/paiement");
        }

        @Test
        @DisplayName("commande deja payee ou annulee : initiation refusee")
        void initiationRefuseeHorsAttente() {
            commande.confirmerPaiement(MAINTENANT);
            when(commandes.findByReference(commande.getReference()))
                    .thenReturn(Optional.of(commande));

            assertThatThrownBy(() -> service.initierPaiement(commande.getReference(), EMAIL))
                    .isInstanceOf(PaiementImpossibleException.class);
            verifyNoInteractions(prestataire);
        }

        @Test
        @DisplayName("commande d'autrui : 404, le prestataire n'est jamais appele")
        void initiationOwnership() {
            when(commandes.findByReference(commande.getReference()))
                    .thenReturn(Optional.of(commande));

            assertThatThrownBy(() -> service.initierPaiement(commande.getReference(), "intrus@exemple.be"))
                    .isInstanceOf(RessourceIntrouvableException.class);
            verifyNoInteractions(prestataire);
        }
    }

    /** Commande du membre, en attente de paiement, sans tentative tant qu'aucune n'est ajoutée. */
    private void commandeAPayer(Paiement... ouvertes) {
        when(commandes.findByReference(commande.getReference())).thenReturn(Optional.of(commande));
        when(commandes.verrouillerParId(10L)).thenReturn(Optional.of(commande));
        when(paiements.findByCommandeAndStatutIn(eq(commande), any()))
                .thenAnswer(inv -> Arrays.stream(ouvertes)
                        .filter(p -> p.getStatut() == StatutPaiement.INITIE
                                || p.getStatut() == StatutPaiement.EN_COURS)
                        .toList());
    }

    @Nested
    @DisplayName("reprise : la tentative ouverte est relue avant toute creation")
    class Reprise {

        @Test
        @DisplayName("tentative encore ouverte : le membre retrouve sa page, rien n'est cree")
        void tentativeOuverte() {
            Paiement ouverte = paiementInitie();
            commandeAPayer(ouverte);
            when(prestataire.lireEtat("tr_fictif_0001")).thenReturn(new EtatPaiement(
                    StatutPaiement.INITIE, null, "https://pay.example/tr_fictif_0001"));

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart).isEqualTo(DepartPaiement.vers("https://pay.example/tr_fictif_0001"));
            verify(prestataire, never()).creerPaiement(any());
        }

        @Test
        @DisplayName("tentative en cours chez le prestataire : refus, aucune seconde tentative")
        void tentativeEnCours() {
            Paiement ouverte = paiementInitie();
            commandeAPayer(ouverte);
            when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));
            statutAuthentique(StatutPaiement.EN_COURS);

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart.issue()).isEqualTo(DepartPaiement.Issue.EN_COURS);
            assertThat(ouverte.getStatut()).isEqualTo(StatutPaiement.EN_COURS);
            verify(prestataire, never()).creerPaiement(any());
        }

        @Test
        @DisplayName("tentative echouee chez le prestataire : close, puis une nouvelle est creee")
        void tentativeEchouee() {
            Paiement ouverte = paiementInitie();
            commandeAPayer(ouverte);
            when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));
            statutAuthentique(StatutPaiement.ECHOUE);
            when(prestataire.creerPaiement(any(DemandePaiement.class)))
                    .thenReturn(new PaiementCree("tr_fictif_0002", "/paiement-fictif/tr_fictif_0002"));

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(ouverte.getStatut()).isEqualTo(StatutPaiement.ECHOUE);
            assertThat(depart).isEqualTo(DepartPaiement.vers("/paiement-fictif/tr_fictif_0002"));
        }

        @Test
        @DisplayName("tentative deja payee : la relecture confirme la commande, aucune tentative")
        void tentativeDejaPayee() {
            Paiement ouverte = paiementInitie();
            commandeAPayer(ouverte);
            cheminConfirmation();
            statutAuthentique(StatutPaiement.REUSSI);

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart.issue()).isEqualTo(DepartPaiement.Issue.DEJA_PAYEE);
            assertThat(commande.getStatut()).isEqualTo(StatutCommande.PAYEE);
            // Facture et courriel partent par l'événement, une seule fois.
            verify(evenements).publishEvent(new CommandePayeeEvent(commande.getReference()));
            verify(prestataire, never()).creerPaiement(any());
        }

        @Test
        @DisplayName("essai manqué chez le prestataire, tentative restée ouverte sans page rendue : "
                + "le membre retrouve la page gardée à la création")
        void tentativeOuverteReprisePageGardee() {
            Paiement ouverte = paiementInitie();
            ouverte.garderPageDePaiement("https://pay.example/select-method/0001");
            commandeAPayer(ouverte);
            // Ce que le prestataire rend après un essai de carte refusé : ouvert, moyen
            // connu, plus de page, non annulable, expiration inchangée.
            when(prestataire.lireEtat("tr_fictif_0001")).thenReturn(new EtatPaiement(
                    StatutPaiement.INITIE, "creditcard", null, false, MAINTENANT.plusSeconds(600)));

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart).isEqualTo(DepartPaiement.vers("https://pay.example/select-method/0001"));
            assertThat(ouverte.getStatut()).isEqualTo(StatutPaiement.INITIE);
            verify(prestataire, never()).creerPaiement(any());
            verify(prestataire, never()).annuler(any());
        }

        @Test
        @DisplayName("la page rendue par la relecture passe avant la page gardée")
        void pageRendueAvantPageGardee() {
            Paiement ouverte = paiementInitie();
            ouverte.garderPageDePaiement("https://pay.example/select-method/0001");
            commandeAPayer(ouverte);
            when(prestataire.lireEtat("tr_fictif_0001")).thenReturn(new EtatPaiement(
                    StatutPaiement.INITIE, null, "https://pay.example/tr_fictif_0001"));

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart).isEqualTo(DepartPaiement.vers("https://pay.example/tr_fictif_0001"));
        }

        @Test
        @DisplayName("tentative ouverte sans aucune page, fermée avant l'échéance : refus avec l'heure, "
                + "aucune seconde tentative")
        void tentativeOuverteSansPageAvantEcheance() {
            Paiement ouverte = paiementInitie();
            commandeAPayer(ouverte);
            Instant expiration = MAINTENANT.plusSeconds(15 * 60);
            when(prestataire.lireEtat("tr_fictif_0001")).thenReturn(new EtatPaiement(
                    StatutPaiement.INITIE, "creditcard", null, false, expiration));

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart).isEqualTo(DepartPaiement.tentativeOuverte(expiration, true));
            verify(prestataire, never()).creerPaiement(any());
        }

        @Test
        @DisplayName("tentative ouverte sans aucune page, fermée après l'échéance RM-21 : la commande "
                + "sera annulée avant, le refus le dit")
        void tentativeOuverteSansPageApresEcheance() {
            Paiement ouverte = paiementInitie();
            commandeAPayer(ouverte);
            // Commande passée à MAINTENANT, échéance trente minutes plus tard.
            Instant expiration = MAINTENANT.plus(ExpirationCommandesJob.DELAI_PAIEMENT).plusSeconds(60);
            when(prestataire.lireEtat("tr_fictif_0001")).thenReturn(new EtatPaiement(
                    StatutPaiement.INITIE, "bancontact", null, false, expiration));

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart).isEqualTo(DepartPaiement.tentativeOuverte(expiration, false));
            verify(prestataire, never()).creerPaiement(any());
        }

        @Test
        @DisplayName("tentative ouverte sans aucune page ni expiration annoncée : refus sans heure")
        void tentativeOuverteSansPageNiExpiration() {
            Paiement ouverte = paiementInitie();
            commandeAPayer(ouverte);
            statutAuthentique(StatutPaiement.INITIE);

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart).isEqualTo(DepartPaiement.tentativeOuverte(null, false));
            verify(prestataire, never()).creerPaiement(any());
        }

        @Test
        @DisplayName("tentative ouverte apparue entre la relecture et le verrou : aucune seconde")
        void tentativeConcurrente() {
            Paiement concurrente = new Paiement(commande, commande.getMontantTvac(), MAINTENANT);
            when(commandes.findByReference(commande.getReference())).thenReturn(Optional.of(commande));
            when(commandes.verrouillerParId(10L)).thenReturn(Optional.of(commande));
            // Aucune tentative a la première lecture, une sous le verrou.
            when(paiements.findByCommandeAndStatutIn(eq(commande), any()))
                    .thenReturn(List.of())
                    .thenReturn(List.of(concurrente));

            DepartPaiement depart = service.initierPaiement(commande.getReference(), EMAIL);

            assertThat(depart.issue()).isEqualTo(DepartPaiement.Issue.TENTATIVE_CONCURRENTE);
            verifyNoInteractions(prestataire);
        }
    }

    @Nested
    @DisplayName("webhook : statut relu, jamais le payload")
    class Webhook {

        @Test
        @DisplayName("le moyen rapporte par le prestataire est enregistre sur le paiement")
        void moyenDePaiementEnregistre() {
            // Le CdC P384 demande le mode de paiement au détail d'une commande. Le
            // prestataire ne le connaît qu'une fois le client passe par sa page : il
            // arrive donc a la relecture, pas a la création.
            Paiement paiement = paiementInitie();
            etatAuthentique(StatutPaiement.REUSSI, "bancontact");
            cheminConfirmation();

            service.traiterNotification("tr_fictif_0001");

            assertThat(paiement.getMethode()).isEqualTo("bancontact");
        }

        @Test
        @DisplayName("le moyen deja enregistre n est jamais reecrit par un rejeu")
        void moyenJamaisReecrit() {
            // La relecture est rejouée à chaque notification et à chaque retour du
            // membre. Un prestataire qui cesserait de rapporter le moyen effacerait
            // sinon une donnée que la facture émise a peut-être déjà opposée.
            Paiement paiement = paiementInitie();
            etatAuthentique(StatutPaiement.REUSSI, "bancontact");
            cheminConfirmation();
            service.traiterNotification("tr_fictif_0001");

            etatAuthentique(StatutPaiement.REUSSI, null);
            service.traiterNotification("tr_fictif_0001");
            assertThat(paiement.getMethode()).isEqualTo("bancontact");

            etatAuthentique(StatutPaiement.REUSSI, "carte");
            service.traiterNotification("tr_fictif_0001");
            assertThat(paiement.getMethode()).isEqualTo("bancontact");
        }

        @Test
        @DisplayName("un prestataire qui ne rapporte aucun moyen laisse le champ vide")
        void aucunMoyenRapporte() {
            // Le bouchon est dans ce cas : l'écran dit « moyen non communique » plutôt
            // que d'inventer un moyen que personne n'a employé.
            Paiement paiement = paiementInitie();
            statutAuthentique(StatutPaiement.REUSSI);
            cheminConfirmation();

            service.traiterNotification("tr_fictif_0001");

            assertThat(paiement.getMethode()).isNull();
        }

        @Test
        @DisplayName("paye : commande PAYEE, stock decremente, evenement publie une fois")
        void webhookPaye() {
            Paiement paiement = paiementInitie();
            statutAuthentique(StatutPaiement.REUSSI);
            cheminConfirmation();

            service.traiterNotification("tr_fictif_0001");

            assertThat(commande.getStatut()).isEqualTo(StatutCommande.PAYEE);
            assertThat(commande.getDatePaiement()).isEqualTo(MAINTENANT);
            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REUSSI);
            assertThat(plaquettes.getQuantiteStock()).isEqualTo(8);  // 10 - 2
            assertThat(ampoule.getQuantiteStock()).isEqualTo(2);     // 5 - 3
            assertThat(commande.isRuptureAHonorer()).isFalse();
            verify(evenements).publishEvent(new CommandePayeeEvent(commande.getReference()));
        }

        @Test
        @DisplayName("double webhook paye : aucun double decrement, aucun double evenement")
        void doubleWebhookPaye() {
            Paiement paiement = paiementInitie();
            statutAuthentique(StatutPaiement.REUSSI);
            cheminConfirmation();

            service.traiterNotification("tr_fictif_0001");
            service.traiterNotification("tr_fictif_0001");

            assertThat(plaquettes.getQuantiteStock())
                    .as("Le second webhook retombe sur une commande PAYEE : idempotent")
                    .isEqualTo(8);
            assertThat(ampoule.getQuantiteStock()).isEqualTo(2);
            verify(evenements, times(1)).publishEvent(any(CommandePayeeEvent.class));
            verify(commandes, times(1)).lignesDe(commande);
        }

        @Test
        @DisplayName("echoue : paiement ECHOUE, la commande reste EN_ATTENTE_PAIEMENT (re-essai possible)")
        void webhookEchoue() {
            Paiement paiement = paiementInitie();
            statutAuthentique(StatutPaiement.ECHOUE);
            when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));

            service.traiterNotification("tr_fictif_0001");

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.ECHOUE);
            assertThat(paiement.getDateFinalisation()).isEqualTo(MAINTENANT);
            assertThat(commande.getStatut()).isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
            assertThat(plaquettes.getQuantiteStock()).isEqualTo(10);
            verifyNoInteractions(evenements);
        }

        /**
         * Regle (a) : la dernière ampoule est partie entre la conversion et le
         * paiement. La commande passe QUAND MEME PAYEE (on n'annule pas un
         * encaissement), le stock plancher a 0, le drapeau leve l'alerte.
         */
        @Test
        @DisplayName("rupture au paiement : PAYEE quand meme, stock plancher a 0, alerte levee")
        void ruptureAuPaiement() {
            ampoule.setQuantiteStock(1); // 3 demandées
            paiementInitie();
            statutAuthentique(StatutPaiement.REUSSI);
            cheminConfirmation();

            service.traiterNotification("tr_fictif_0001");

            assertThat(commande.getStatut()).isEqualTo(StatutCommande.PAYEE);
            assertThat(commande.isRuptureAHonorer()).isTrue();
            assertThat(ampoule.getQuantiteStock())
                    .as("Plancher a 0, jamais negatif (le CHECK en base le redouble)")
                    .isZero();
            assertThat(plaquettes.getQuantiteStock())
                    .as("La ligne en stock est servie normalement")
                    .isEqualTo(8);
            verify(evenements).publishEvent(any(CommandePayeeEvent.class));
        }

        @Test
        @DisplayName("paye sur une commande ANNULEE (course perdue) : elle ne ressuscite pas")
        void payeSurCommandeAnnulee() {
            commande.annuler(MotifAnnulationCommande.TIMEOUT_PAIEMENT, MAINTENANT);
            Paiement paiement = paiementInitie();
            statutAuthentique(StatutPaiement.REUSSI);
            when(commandes.verrouillerParId(10L)).thenReturn(Optional.of(commande));
            when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));

            service.traiterNotification("tr_fictif_0001");

            assertThat(commande.getStatut())
                    .as("Une ANNULEE ne devient jamais PAYEE")
                    .isEqualTo(StatutCommande.ANNULEE);
            assertThat(paiement.getStatut())
                    .as("L'encaissement est enregistré, à rembourser depuis le back-office")
                    .isEqualTo(StatutPaiement.REUSSI);
            assertThat(paiement.estARembourser()).isTrue();
            assertThat(paiement.getRecuApresAnnulationLe()).isEqualTo(MAINTENANT);
            assertThat(plaquettes.getQuantiteStock()).isEqualTo(10);
            verify(evenements).publishEvent(new PaiementApresAnnulationEvent(
                    paiement.getReference(), commande.getReference()));
            verify(evenements, Mockito.never()).publishEvent(any(CommandePayeeEvent.class));
        }

        @Test
        @DisplayName("payé sur une commande ANNULEE dont la tentative était close : enregistré quand même")
        void payeSurTentativeClose() {
            commande.annuler(MotifAnnulationCommande.TIMEOUT_PAIEMENT, MAINTENANT);
            Paiement paiement = paiementInitie();
            // Expirée de notre côté par l'ancien job, sans lecture chez le prestataire.
            paiement.expirer(MAINTENANT);
            statutAuthentique(StatutPaiement.REUSSI);
            when(commandes.verrouillerParId(10L)).thenReturn(Optional.of(commande));
            when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));

            IssueRelecture issue = service.traiterNotification("tr_fictif_0001");

            assertThat(issue.effet()).isEqualTo(IssueRelecture.Effet.ENCAISSE_APRES_ANNULATION);
            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REUSSI);
            assertThat(paiement.estARembourser()).isTrue();
        }

        @Test
        @DisplayName("notification rejouée d'un paiement reçu après annulation : un seul signalement")
        void payeSurCommandeAnnuleeRejoue() {
            commande.annuler(MotifAnnulationCommande.TIMEOUT_PAIEMENT, MAINTENANT);
            paiementInitie();
            statutAuthentique(StatutPaiement.REUSSI);
            when(commandes.verrouillerParId(10L)).thenReturn(Optional.of(commande));
            when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));

            service.traiterNotification("tr_fictif_0001");
            IssueRelecture rejeu = service.traiterNotification("tr_fictif_0001");

            assertThat(rejeu.effet()).isEqualTo(IssueRelecture.Effet.DEJA_TRAITE);
            verify(evenements, Mockito.times(1))
                    .publishEvent(any(PaiementApresAnnulationEvent.class));
        }

        @Test
        @DisplayName("en cours : le paiement suit, rien d'autre ne bouge")
        void webhookEnCours() {
            Paiement paiement = paiementInitie();
            statutAuthentique(StatutPaiement.EN_COURS);
            when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));

            service.traiterNotification("tr_fictif_0001");

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.EN_COURS);
            assertThat(commande.getStatut()).isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
            verifyNoInteractions(evenements);
        }

        @Test
        @DisplayName("reference inconnue : 404, le prestataire n'est meme pas consulte")
        void referenceInconnue() {
            when(paiements.existsByReferenceMollie("tr_forge")).thenReturn(false);

            assertThatThrownBy(() -> service.traiterNotification("tr_forge"))
                    .isInstanceOf(RessourceIntrouvableException.class);
            verify(prestataire, never()).lireEtat(any());
        }
    }

    @Nested
    @DisplayName("remboursement relu à la notification du paiement (V1003)")
    class RemboursementRelu {

        /** Paiement encaissé puis remboursé par le prestataire, la commande remboursée. */
        private Paiement paiementRembourse() {
            Paiement paiement = paiementInitie();
            paiement.confirmer(MAINTENANT);
            paiement.rembourser("re_fictif_0001");
            commande.confirmerPaiement(MAINTENANT);
            commande.rembourser(MAINTENANT);
            when(paiements.aUnRemboursementChezLePrestataire("tr_fictif_0001")).thenReturn(true);
            lenient().when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));
            // Un paiement remboursé reste « paid » chez Mollie.
            statutAuthentique(StatutPaiement.REUSSI);
            return paiement;
        }

        @Test
        @DisplayName("remboursement échoué : REMBOURSEMENT_ECHOUE, un événement, et la commande n'est pas reconfirmée")
        void echec() {
            Paiement paiement = paiementRembourse();
            when(prestataire.lireRemboursements("tr_fictif_0001")).thenReturn(List.of(
                    new EtatRemboursement("re_fictif_0001", EtatRemboursement.Statut.ECHOUE)));

            IssueRelecture issue = service.traiterNotification("tr_fictif_0001");

            assertThat(issue.effet()).isEqualTo(IssueRelecture.Effet.REMBOURSEMENT_NON_ABOUTI);
            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSEMENT_ECHOUE);
            assertThat(paiement.getEchecRemboursementLe()).isEqualTo(MAINTENANT);
            verify(evenements).publishEvent(new RemboursementNonAboutiEvent(paiement.getReference()));
            verify(commandes, never()).verrouillerParId(any());
        }

        @Test
        @DisplayName("remboursement annulé depuis le tableau de bord du prestataire : non abouti de même")
        void annuleChezLePrestataire() {
            Paiement paiement = paiementRembourse();
            when(prestataire.lireRemboursements("tr_fictif_0001")).thenReturn(List.of(
                    new EtatRemboursement("re_fictif_0001", EtatRemboursement.Statut.ANNULE)));

            service.traiterNotification("tr_fictif_0001");

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSEMENT_ECHOUE);
        }

        @Test
        @DisplayName("remboursement en cours ou effectué : rien ne change, et la notification ne lève plus rien")
        void effectue() {
            Paiement paiement = paiementRembourse();
            when(prestataire.lireRemboursements("tr_fictif_0001")).thenReturn(List.of(
                    new EtatRemboursement("re_fictif_0001", EtatRemboursement.Statut.EFFECTUE)));

            IssueRelecture issue = service.traiterNotification("tr_fictif_0001");

            assertThat(issue.effet()).isEqualTo(IssueRelecture.Effet.DEJA_TRAITE);
            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSE);
            verifyNoInteractions(evenements);
        }

        @Test
        @DisplayName("un autre remboursement que celui du paiement ne compte pas")
        void autreRemboursement() {
            Paiement paiement = paiementRembourse();
            when(prestataire.lireRemboursements("tr_fictif_0001")).thenReturn(List.of(
                    new EtatRemboursement("re_autre", EtatRemboursement.Statut.ECHOUE)));

            service.traiterNotification("tr_fictif_0001");

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSE);
        }

        @Test
        @DisplayName("l'échec rejoué : constaté une fois, un seul événement")
        void echecRejoue() {
            Paiement paiement = paiementRembourse();
            when(prestataire.lireRemboursements("tr_fictif_0001")).thenReturn(List.of(
                    new EtatRemboursement("re_fictif_0001", EtatRemboursement.Statut.ECHOUE)));

            service.traiterNotification("tr_fictif_0001");
            IssueRelecture rejeu = service.traiterNotification("tr_fictif_0001");

            assertThat(rejeu.effet()).isEqualTo(IssueRelecture.Effet.DEJA_TRAITE);
            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSEMENT_ECHOUE);
            verify(evenements, times(1)).publishEvent(any(RemboursementNonAboutiEvent.class));
        }

        @Test
        @DisplayName("un paiement jamais remboursé ne fait pas relire ses remboursements")
        void sansRemboursement() {
            paiementInitie();
            statutAuthentique(StatutPaiement.EN_COURS);
            lenient().when(paiements.saveAndFlush(any(Paiement.class))).thenAnswer(inv -> inv.getArgument(0));

            service.traiterNotification("tr_fictif_0001");

            verify(prestataire, never()).lireRemboursements(any());
        }
    }
}
