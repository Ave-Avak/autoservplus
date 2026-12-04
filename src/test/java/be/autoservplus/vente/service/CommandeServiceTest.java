package be.autoservplus.vente.service;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.support.GaragesDeTest;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Vehicule;
import org.springframework.test.util.ReflectionTestUtils;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.identite.domain.Consentement;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.service.VersionsDocumentsService;
import be.autoservplus.identite.domain.TypeDocumentConsentement;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.ConsentementRepository;
import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.support.FuseauxDeTest;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.Panier;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.VehiculeDesigne;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import be.autoservplus.vente.repository.PanierRepository;
import be.autoservplus.vente.web.dto.ConfirmationCommandeVue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("CommandeService")
class CommandeServiceTest {

    private static final String EMAIL = "marie@exemple.be";
    private static final String IP = "203.0.113.7";
    private static final Instant MAINTENANT = Instant.parse("2026-09-14T09:00:00Z");

    /** Identifiant amorce par V33 : celui-la meme que portait la constante supprimee. */
    private static final String VERSION_CGV = "CGV-2026-01";
    private static final String VERSION_VI53 = "VI53-2026-01";

    @Mock private CommandeRepository commandes;
    @Mock private PaiementRepository paiements;
    @Mock private PanierRepository paniers;
    @Mock private ConsentementRepository consentements;
    @Mock private GenerateurNumeroCommande numeros;
    @Mock private VersionsDocumentsService versionsDocuments;
    @Mock private be.autoservplus.reservation.repository.VehiculeRepository vehicules;
    @Mock private FenetreExecution fenetres;

    private CommandeService service;

    private Utilisateur marie;
    private Piece plaquettes;
    private Piece ampoule;

    @BeforeEach
    void setUp() {
        service = new CommandeService(commandes, paiements, paniers, consentements, numeros,
                versionsDocuments, GaragesDeTest.bruxellois(), Clock.fixed(MAINTENANT, ZoneId.of("Europe/Brussels")),
                FuseauxDeTest.bruxelles(), vehicules, fenetres);

        marie = MembresDeTest.membre(EMAIL, "$2a$12$h", "Dupont", "Marie");
        Categorie freinage = new Categorie("FRE", "Freinage", TypeCategorie.PIECE);
        plaquettes = new Piece(freinage, "FRE-001", "Plaquettes avant", new BigDecimal("19.99"));
        plaquettes.setQuantiteStock(10); // taux par defaut : 21.00
        ampoule = new Piece(freinage, "ECL-001", "Ampoule H7", new BigDecimal("10.01"));
        ampoule.setTauxTva(new BigDecimal("6.00"));
        ampoule.setQuantiteStock(5);
    }

    /** Panier de marie : 3 ampoules a 6 % et 2 plaquettes a 21 % (cas RM-30 du module). */
    private Panier panierRempli() {
        Panier panier = new Panier(marie);
        panier.ajouterPiece(ampoule, 3);
        panier.ajouterPiece(plaquettes, 2);
        when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.of(panier));
        return panier;
    }

    private void conversionPossible() {
        when(numeros.prochain()).thenReturn("CMD-2026-0001");
        // L'identifiant est celui que la base attribuerait : la preuve s'y rattache.
        when(commandes.saveAndFlush(any(Commande.class))).thenAnswer(inv -> {
            Commande enregistree = inv.getArgument(0);
            org.springframework.test.util.ReflectionTestUtils.setField(enregistree, "id", 42L);
            return enregistree;
        });
        // Depuis F24 la version figee sur la preuve est resolue en base et non lue sur une
        // constante. lenient : les paniers de pieces ne posent pas la question VI.53, donc
        // la seconde resolution n est pas toujours atteinte.
        lenient().when(versionsDocuments.versionCourante(TypeDocumentVersionne.CGV))
                .thenReturn(VERSION_CGV);
        lenient().when(versionsDocuments.versionCourante(TypeDocumentVersionne.RENONCIATION_RETRACTATION))
                .thenReturn(VERSION_VI53);
    }

    @Nested
    @DisplayName("conversion nominale (F14)")
    class ConversionNominale {

        /**
         * Montants verifies a la main (cas a taux mixtes du module vente) :
         * ampoules 30,03 HTVA / 1,80 TVA / 31,83 TVAC. Plaquettes 39,98 / 8,40 /
         * 48,38. Totaux 70,01 / 10,20 / 80,21. HTVA + TVA = TVAC par construction.
         */
        @Test
        @DisplayName("cree la commande EN_ATTENTE_PAIEMENT aux montants figes, taux mixtes 6 % et 21 %")
        void creeLaCommandeAuxMontantsFiges() {
            panierRempli();
            conversionPossible();

            ConfirmationCommandeVue vue = service.passerCommande(EMAIL, true, false, IP);

            assertThat(vue.numero()).isEqualTo("CMD-2026-0001");
            assertThat(vue.totalTvac()).isEqualTo(FormatageRdv.euros(new BigDecimal("80.21")));

            ArgumentCaptor<Commande> captor = ArgumentCaptor.forClass(Commande.class);
            verify(commandes).saveAndFlush(captor.capture());
            Commande commande = captor.getValue();
            assertThat(commande.getStatut()).isEqualTo(StatutCommande.EN_ATTENTE_PAIEMENT);
            assertThat(commande.getMembre()).isSameAs(marie);
            assertThat(commande.getMontantHtva()).isEqualByComparingTo("70.01");
            assertThat(commande.getMontantTva()).isEqualByComparingTo("10.20");
            assertThat(commande.getMontantTvac()).isEqualByComparingTo("80.21");
            assertThat(commande.getDateCommande()).isEqualTo(MAINTENANT);
        }

        @Test
        @DisplayName("prestation : la plaque et le châssis du véhicule désigné sont figés sur la ligne (V89_1)")
        void vehiculeFigeSurLaLigne() {
            Vehicule golf = new Vehicule(marie, "1-ABC-123", "Volkswagen", "Golf", Motorisation.DIESEL);
            ReflectionTestUtils.setField(golf, "id", 7L);
            golf.setNumeroChassis("WVWZZZ1KZAW000001");
            Panier panier = new Panier(marie);
            LignePanier ligne = panier.ajouterService(new Prestation(
                    new Categorie("ENT", "Entretien", TypeCategorie.SERVICE), "ENT-001", "Vidange",
                    new BigDecimal("80.00"), 60), 1, null, golf);
            when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.of(panier));
            when(vehicules.findByMembre(EMAIL)).thenReturn(List.of(golf));
            FenetreExecution.Fenetre fenetre = new FenetreExecution.Fenetre(
                    java.time.LocalDate.of(2026, 9, 15), java.time.LocalDate.of(2026, 10, 14));
            when(fenetres.siConclueAujourdhui(true)).thenReturn(fenetre);
            when(fenetres.creneauExiste(fenetre, 60)).thenReturn(true);
            conversionPossible();

            service.passerCommande(EMAIL, true, true, IP);

            // Le véhicule change après la commande : la ligne garde ce qu'elle a désigné.
            golf.setNumeroChassis(null);
            assertThat(ligne.getVehiculeFige())
                    .contains(new VehiculeDesigne("1-ABC-123", "WVWZZZ1KZAW000001"));
        }

        @Test
        @DisplayName("les lignes sont DEPLACEES vers la commande, le panier les perd")
        void lignesReaffectees() {
            Panier panier = panierRempli();
            conversionPossible();

            service.passerCommande(EMAIL, true, false, IP);

            assertThat(panier.getLignes())
                    .as("Memes lignes, nouveau rattachement : pas de recopie")
                    .hasSize(2)
                    .allSatisfy(l -> {
                        assertThat(l.getCommande()).isNotNull();
                        assertThat(l.getPanier())
                                .as("panier_id relache : au rechargement, le panier est vide")
                                .isNull();
                    });
        }

        @Test
        @DisplayName("les montants viennent des valeurs figees du panier, pas du catalogue courant")
        void montantsFigesPasLeCatalogue() {
            panierRempli();
            conversionPossible();
            // Le garage change les prix APRES l ajout au panier, AVANT la conversion.
            plaquettes.modifierPrix(new BigDecimal("999.99"));
            ampoule.modifierPrix(new BigDecimal("999.99"));

            service.passerCommande(EMAIL, true, false, IP);

            ArgumentCaptor<Commande> captor = ArgumentCaptor.forClass(Commande.class);
            verify(commandes).saveAndFlush(captor.capture());
            assertThat(captor.getValue().getMontantTvac()).isEqualByComparingTo("80.21");
        }

        @Test
        @DisplayName("une preuve d'acceptation CGV est ecrite : type, version, IP, horloge injectee")
        void preuveCgvEcrite() {
            panierRempli();
            conversionPossible();

            service.passerCommande(EMAIL, true, false, IP);

            ArgumentCaptor<Consentement> captor = ArgumentCaptor.forClass(Consentement.class);
            verify(consentements).save(captor.capture());
            Consentement preuve = captor.getValue();
            assertThat(preuve.getUtilisateur()).isSameAs(marie);
            assertThat(preuve.getTypeDocument()).isEqualTo(TypeDocumentConsentement.CGV);
            assertThat(preuve.getVersionAcceptee()).isEqualTo(VERSION_CGV);
            assertThat(preuve.isAccorde()).isTrue();
            assertThat(preuve.getAdresseIp()).isEqualTo(IP);
            assertThat(preuve.getDateConsentement()).isEqualTo(MAINTENANT);
            // La preuve désigne la commande pour laquelle elle est donnée (V52).
            assertThat(preuve.getCommandeId()).isEqualTo(42L);
        }
    }

    @Nested
    @DisplayName("refus de conversion")
    class Refus {

        @Test
        @DisplayName("CGV non acceptees : rien n'est lu ni ecrit, pas meme le panier")
        void cgvNonAcceptees() {
            assertThatThrownBy(() -> service.passerCommande(EMAIL, false, false, IP))
                    .isInstanceOf(CgvNonAccepteesException.class);

            verifyNoInteractions(paniers, commandes, consentements, numeros);
        }

        @Test
        @DisplayName("panier jamais cree : refus « panier vide »")
        void panierInexistant() {
            when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.passerCommande(EMAIL, true, false, IP))
                    .isInstanceOf(PanierVideException.class);

            verifyNoInteractions(commandes, consentements);
        }

        @Test
        @DisplayName("panier vide : refus, aucune commande")
        void panierVide() {
            when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.of(new Panier(marie)));

            assertThatThrownBy(() -> service.passerCommande(EMAIL, true, false, IP))
                    .isInstanceOf(PanierVideException.class);

            verifyNoInteractions(commandes, consentements);
        }

        private Vehicule golf() {
            Vehicule golf = new Vehicule(marie, "1-ABC-123", "Volkswagen", "Golf", Motorisation.DIESEL);
            ReflectionTestUtils.setField(golf, "id", 7L);
            return golf;
        }

        private Prestation vidange() {
            return new Prestation(new Categorie("ENT", "Entretien", TypeCategorie.SERVICE), "ENT-001",
                    "Vidange", new BigDecimal("80.00"), 60);
        }

        @Test
        @DisplayName("prestation sans véhicule du parc : refus, aucune commande (V84)")
        void prestationSansVehicule() {
            Panier panier = new Panier(marie);
            panier.ajouterService(vidange(), 1, null, null);
            when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.of(panier));
            when(vehicules.findByMembre(EMAIL)).thenReturn(List.of(golf()));

            assertThatThrownBy(() -> service.passerCommande(EMAIL, true, true, IP))
                    .isInstanceOf(VehiculeAChoisirException.class);
            verifyNoInteractions(commandes, consentements);
        }

        @Test
        @DisplayName("aucun créneau assez long dans la fenêtre : refus, aucune commande ni preuve (Q-v11-20)")
        void aucunCreneauDansLaFenetre() {
            Vehicule golf = golf();
            Panier panier = new Panier(marie);
            panier.ajouterService(vidange(), 1, null, golf);
            when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.of(panier));
            when(vehicules.findByMembre(EMAIL)).thenReturn(List.of(golf));
            FenetreExecution.Fenetre fenetre = new FenetreExecution.Fenetre(
                    java.time.LocalDate.of(2026, 9, 15), java.time.LocalDate.of(2026, 10, 14));
            when(fenetres.siConclueAujourdhui(true)).thenReturn(fenetre);
            when(fenetres.creneauExiste(fenetre, 60)).thenReturn(false);

            assertThatThrownBy(() -> service.passerCommande(EMAIL, true, true, IP))
                    .isInstanceOf(AucunCreneauDansLaFenetreException.class)
                    .satisfies(e -> assertThat(((AucunCreneauDansLaFenetreException) e).getVehicule())
                            .isEqualTo("Volkswagen Golf (1-ABC-123)"));
            verifyNoInteractions(commandes, consentements);
        }

        /**
         * La premiere ligne (ampoules) est en stock, la seconde (plaquettes) ne
         * l est plus : le refus doit etre TOTAL, pas de commande, pas de preuve,
         * stock intact, et AUCUNE ligne reaffectee, pas meme celle qui passait.
         */
        @Test
        @DisplayName("stock insuffisant sur une ligne : refus total, rien n'est modifie (atomicite)")
        void stockInsuffisantRefusTotal() {
            Panier panier = panierRempli();
            plaquettes.setQuantiteStock(1); // 2 demandees au panier

            assertThatThrownBy(() -> service.passerCommande(EMAIL, true, false, IP))
                    .isInstanceOf(StockInsuffisantException.class)
                    .satisfies(e -> {
                        StockInsuffisantException stock = (StockInsuffisantException) e;
                        assertThat(stock.getLibelle()).isEqualTo("Plaquettes avant");
                        assertThat(stock.getQuantiteDisponible()).isEqualTo(1);
                    });

            verify(commandes, never()).saveAndFlush(any());
            verify(consentements, never()).save(any());
            assertThat(plaquettes.getQuantiteStock())
                    .as("Le stock n est jamais touche a la conversion (decrement au paiement)")
                    .isEqualTo(1);
            assertThat(panier.getLignes()).allSatisfy((LignePanier l) -> {
                assertThat(l.getPanier()).isNotNull();
                assertThat(l.getCommande()).isNull();
            });
        }

        @Test
        @DisplayName("piece devenue inactive : refus (contrainte F13), aucune ecriture")
        void pieceInactive() {
            panierRempli();
            ampoule.desactiver();

            assertThatThrownBy(() -> service.passerCommande(EMAIL, true, false, IP))
                    .isInstanceOf(PieceInactiveException.class)
                    .satisfies(e -> assertThat(((PieceInactiveException) e).getLibelle())
                            .isEqualTo("Ampoule H7"));

            verify(commandes, never()).saveAndFlush(any());
            verify(consentements, never()).save(any());
        }
    }

    @Nested
    @DisplayName("confirmation")
    class Confirmation {

        @Test
        @DisplayName("le proprietaire lit sa confirmation : numero et total TVAC")
        void confirmationProprietaire() {
            Commande commande = new Commande("CMD-2026-0001", marie,
                    new BigDecimal("70.01"), new BigDecimal("10.20"), new BigDecimal("80.21"),
                    MAINTENANT);
            when(commandes.findByReference(commande.getReference()))
                    .thenReturn(Optional.of(commande));

            ConfirmationCommandeVue vue = service.confirmation(commande.getReference(), EMAIL);

            assertThat(vue.numero()).isEqualTo("CMD-2026-0001");
            assertThat(vue.totalTvac()).isEqualTo(FormatageRdv.euros(new BigDecimal("80.21")));
        }

        @Test
        @DisplayName("commande d'autrui : 404, l'existence n'est pas confirmee")
        void ownership() {
            Commande commande = new Commande("CMD-2026-0001", marie,
                    new BigDecimal("70.01"), new BigDecimal("10.20"), new BigDecimal("80.21"),
                    MAINTENANT);
            when(commandes.findByReference(commande.getReference()))
                    .thenReturn(Optional.of(commande));

            assertThatThrownBy(() -> service.confirmation(commande.getReference(), "intrus@exemple.be"))
                    .isInstanceOf(RessourceIntrouvableException.class);
        }
    }
}
