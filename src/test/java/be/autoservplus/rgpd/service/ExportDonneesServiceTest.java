package be.autoservplus.rgpd.service;

import be.autoservplus.avis.domain.Avis;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.config.HebergeurPlateforme;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.devis.domain.Devis;
import be.autoservplus.identite.domain.Consentement;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.identite.domain.TypeDocumentConsentement;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.EvenementSecuriteCompteRepository;
import be.autoservplus.identite.repository.HistoriqueStatutUtilisateurRepository;
import be.autoservplus.identite.repository.ModificationCompteRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.messagerie.domain.Conversation;
import be.autoservplus.messagerie.domain.RoleExpediteur;
import be.autoservplus.notification.domain.Notification;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.rgpd.repository.AjoutAuPanier;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.rgpd.repository.AvisExportRepository;
import be.autoservplus.rgpd.repository.CommandeExportRepository;
import be.autoservplus.rgpd.repository.ConversationExportRepository;
import be.autoservplus.rgpd.repository.DevisExportRepository;
import be.autoservplus.rgpd.repository.FactureExportRepository;
import be.autoservplus.rgpd.repository.ConsentementExportRepository;
import be.autoservplus.rgpd.repository.InterventionExportRepository;
import be.autoservplus.rgpd.repository.NotificationExportRepository;
import be.autoservplus.rgpd.repository.PanierExportRepository;
import be.autoservplus.rgpd.repository.PhotoExportRepository;
import be.autoservplus.rgpd.repository.RdvExportRepository;
import be.autoservplus.rgpd.repository.AbonnementAgendaExportRepository;
import be.autoservplus.reservation.domain.AbonnementAgenda;
import be.autoservplus.rgpd.repository.VehiculeExportRepository;
import be.autoservplus.rgpd.service.dto.ExportDonnees;
import be.autoservplus.rgpd.service.dto.FichierExport;
import be.autoservplus.stockage.service.StockageMedia;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.Panier;
import be.autoservplus.vente.repository.PanierRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Agrégation de l'export du droit d'accès (F22).
 *
 * <p>Le {@link CatalogueTraitements} n'est pas bouchonné : le rappel légal fait
 * partie de ce que l'export doit contenir, un bouchon rendrait la vérification
 * vide de sens. Le sérialiseur non plus : les assertions d'exclusion (mot de passe,
 * carte bancaire) portent sur le document réellement produit, seul endroit où une
 * fuite serait visible.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ExportDonneesService")
class ExportDonneesServiceTest {

    private static final String EMAIL = "marie@exemple.be";
    private static final String EMPREINTE =
            "$2a$12$abcdefghijklmnopqrstuvOQ0RvNbYQ6cUqf6mE1nGxU8rWJl3Xy";
    private static final Instant MAINTENANT = Instant.parse("2026-08-22T07:30:00Z");
    private static final Instant CREATION_COMPTE = Instant.parse("2026-01-05T10:00:00Z");
    private static final Instant EMISSION_FACTURE = Instant.parse("2026-03-01T09:15:00Z");
    private static final Long ID_MARIE = 1L;
    private static final Long ID_GOLF = 10L;

    @Mock private UtilisateurRepository utilisateurs;
    @Mock private VehiculeExportRepository vehicules;
    @Mock private RdvExportRepository rendezVous;
    @Mock private AbonnementAgendaExportRepository abonnementsAgenda;
    @Mock private InterventionExportRepository interventions;
    @Mock private CommandeExportRepository commandes;
    @Mock private FactureExportRepository factures;
    @Mock private DevisExportRepository devis;
    @Mock private ConversationExportRepository fils;
    @Mock private NotificationExportRepository notificationsExport;
    @Mock private AvisExportRepository avisExport;
    @Mock private ConsentementExportRepository consentements;
    @Mock private PanierRepository paniers;
    @Mock private PanierExportRepository panierExport;
    @Mock private PhotoExportRepository photos;
    @Mock private StockageMedia stockage;
    @Mock private EvenementSecuriteCompteRepository evenementsSecurite;
    @Mock private ModificationCompteRepository modificationsCompte;
    @Mock private HistoriqueStatutUtilisateurRepository statutsCompte;
    @Mock private PasswordEncoder encodeur;

    private ExportDonneesService service;
    private RegistreExportsRecents registre;
    private final SerialiseurExportJson serialiseur = new SerialiseurExportJson();

    private Utilisateur marie;
    private Vehicule golf;
    private Prestation vidange;
    private Piece plaquettes;

    @BeforeEach
    void setUp() {
        ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
        messages.setBasename("i18n/messages");
        messages.setDefaultEncoding("UTF-8");
        messages.setFallbackToSystemLocale(false);

        Clock horloge = Clock.fixed(MAINTENANT, ZoneId.of("Europe/Brussels"));
        registre = new RegistreExportsRecents(horloge);
        service = new ExportDonneesService(utilisateurs, vehicules, rendezVous, abonnementsAgenda, interventions,
                commandes, factures, devis, fils, notificationsExport, avisExport, consentements, paniers, panierExport, photos, stockage, evenementsSecurite,
                modificationsCompte, statutsCompte, new CatalogueTraitements(messages,
                        new HebergeurPlateforme("Railway Corporation", "San Francisco", "https://railway.com", true)), serialiseur, registre, encodeur, horloge);

        marie = new Utilisateur(EMAIL, EMPREINTE, "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        marie.setTelephone("+32470000000");
        marie.setRue("Rue Neuve");
        marie.setNumeroRue("12");
        marie.setCodePostal("1000");
        marie.setLocalite("Bruxelles");
        marie.setLangue(Langue.fr);
        // created_at est posé par l'auditing JPA, et l'identifiant par la base :
        // ni l'un ni l'autre n'existe dans un test unitaire.
        ReflectionTestUtils.setField(marie, "createdAt", CREATION_COMPTE);
        ReflectionTestUtils.setField(marie, "id", ID_MARIE);

        golf = new Vehicule(marie, "1-ABC-123", "VW", "Golf", Motorisation.DIESEL);
        golf.setAnnee((short) 2019);
        golf.mettreAJourKilometrage(120_000);
        golf.setNumeroChassis("WVWZZZ1KZAW000001");
        ReflectionTestUtils.setField(golf, "createdAt", CREATION_COMPTE);
        ReflectionTestUtils.setField(golf, "id", ID_GOLF);

        Categorie entretien = new Categorie("ENT", "Entretien", TypeCategorie.SERVICE);
        vidange = new Prestation(entretien, "VID", "Vidange", new BigDecimal("49.00"), 30);
        Categorie freinage = new Categorie("FRE", "Freinage", TypeCategorie.PIECE);
        plaquettes = new Piece(freinage, "FRE-001", "Plaquettes avant", new BigDecimal("19.99"));
        plaquettes.setQuantiteStock(10);
    }

    /**
     * Facture émise pour la commande, telle que le module facturation la produit.
     * Les montants ne sont pas re-saisis : ils sont recopiés de la commande par la
     * fabrique de l'entité, exactement comme à l'émission réelle.
     */
    private Facture factureDe(Commande commande) {
        commande.confirmerPaiement(EMISSION_FACTURE.minusSeconds(60));
        return Facture.pourCommande("2026-0007", (short) 2026, 7, commande,
                new BigDecimal("21.00"), EMISSION_FACTURE);
    }

    /**
     * Compte trouvé, toutes les sections vides : le socle de la plupart des cas.
     *
     * <p>Bouchons {@code lenient} à dessein : chaque test remplace la ou les
     * sections qui l'intéressent, et un bouchon « vide » ainsi éclipsé ferait
     * échouer le mode strict pour une raison sans rapport avec ce qui est testé.
     */
    private void compteSansDonnees() {
        lenient().when(utilisateurs.findByEmail(EMAIL)).thenReturn(Optional.of(marie));
        lenient().when(vehicules.pourMembre(ID_MARIE)).thenReturn(List.of());
        lenient().when(rendezVous.pourMembre(EMAIL)).thenReturn(List.of());
        lenient().when(abonnementsAgenda.pourMembre(EMAIL)).thenReturn(List.of());
        lenient().when(commandes.pourMembre(EMAIL)).thenReturn(List.of());
        lenient().when(factures.pourMembre(EMAIL)).thenReturn(List.of());
        lenient().when(consentements.pourMembre(EMAIL)).thenReturn(List.of());
        lenient().when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.empty());
    }

    /**
     * Ajoute la Golf au parc du membre. Nécessaire dès qu'un rendez-vous ou une
     * intervention est attendu : la plaque y est rapprochée depuis le parc, et les
     * interventions sont cherchées par identifiant de véhicule.
     */
    private void avecLaGolfAuParc() {
        lenient().when(vehicules.pourMembre(ID_MARIE)).thenReturn(List.of(golf));
    }

    private Rdv rdvDeMarie() {
        return new Rdv("RDV-2026-0001", marie, golf, new PosteAtelier("Pont 1"),
                Instant.parse("2026-06-10T08:00:00Z"), Duration.ofMinutes(30),
                List.of(vidange), "Bruit a l'avant");
    }

    /**
     * Commande de deux plaquettes, née de la conversion d'un panier comme en
     * production (la conversion <b>déplace</b> la ligne, elle ne la recopie pas).
     * L'identifiant est posé à la main : le regroupement des lignes par commande
     * s'appuie dessus, et JPA ne l'attribue pas hors persistance.
     */
    private Commande commandeAvecLignes() {
        Panier panier = new Panier(marie);
        panier.ajouterPiece(plaquettes, 2);
        Commande commande = new Commande("CMD-2026-0001", marie,
                new BigDecimal("39.98"), new BigDecimal("8.40"), new BigDecimal("48.38"),
                Instant.parse("2026-03-01T08:00:00Z"));
        ReflectionTestUtils.setField(commande, "id", 1L);
        commande.reprendreLignes(List.copyOf(panier.getLignes()));
        return commande;
    }

    /** Lignes désormais rattachées à la commande, telles que le repository les rendrait. */
    private List<LignePanier> lignesDe(Commande commande) {
        Panier panier = new Panier(marie);
        panier.ajouterPiece(plaquettes, 2);
        List<LignePanier> lignes = List.copyOf(panier.getLignes());
        commande.reprendreLignes(lignes);
        return lignes;
    }

    private String documentJson(ExportDonnees export) {
        return new String(serialiseur.enJson(export), StandardCharsets.UTF_8);
    }

    @Nested
    @DisplayName("Contenu")
    class Contenu {

        @Test
        @DisplayName("restitue le profil, l'adresse structuree et la date de creation du compte")
        void profil() {
            compteSansDonnees();

            ExportDonnees.ProfilExport profil =
                    service.assembler(EMAIL).donneesPersonnelles().profil();

            assertThat(profil.nom()).isEqualTo("Dupont");
            assertThat(profil.prenom()).isEqualTo("Marie");
            assertThat(profil.email()).isEqualTo(EMAIL);
            assertThat(profil.telephone()).isEqualTo("+32470000000");
            assertThat(profil.adresse().rue()).isEqualTo("Rue Neuve");
            assertThat(profil.adresse().numero()).isEqualTo("12");
            assertThat(profil.adresse().codePostal()).isEqualTo("1000");
            assertThat(profil.adresse().localite()).isEqualTo("Bruxelles");
            assertThat(profil.adresse().pays()).isEqualTo("Belgique");
            assertThat(profil.langue()).isEqualTo("fr");
            assertThat(profil.statutCompte()).isEqualTo("EN_ATTENTE_VALIDATION");
            assertThat(profil.dateCreationCompte()).isEqualTo(CREATION_COMPTE);
        }

        @Test
        @DisplayName("horodate l'export a l'horloge injectee")
        void horodatage() {
            compteSansDonnees();

            assertThat(service.assembler(EMAIL).genereLe()).isEqualTo(MAINTENANT);
        }

        @Test
        @DisplayName("restitue les vehicules avec leurs champs metier")
        void vehicules() {
            compteSansDonnees();
            avecLaGolfAuParc();

            List<ExportDonnees.VehiculeExport> exportes =
                    service.assembler(EMAIL).donneesPersonnelles().vehicules();

            assertThat(exportes).singleElement().satisfies(vehicule -> {
                assertThat(vehicule.plaque()).isEqualTo("1-ABC-123");
                assertThat(vehicule.marque()).isEqualTo("VW");
                assertThat(vehicule.modele()).isEqualTo("Golf");
                assertThat(vehicule.motorisation()).isEqualTo("DIESEL");
                assertThat(vehicule.annee()).isEqualTo((short) 2019);
                assertThat(vehicule.kilometrage()).isEqualTo(120_000);
                assertThat(vehicule.numeroChassis()).isEqualTo("WVWZZZ1KZAW000001");
                assertThat(vehicule.dateAjout()).isEqualTo(CREATION_COMPTE);
                assertThat(vehicule.supprime()).isFalse();
                assertThat(vehicule.dateSuppression()).isNull();
            });
        }

        @Test
        @DisplayName("restitue les rendez-vous avec leurs prestations et leurs montants")
        void rendezVous() {
            compteSansDonnees();
            avecLaGolfAuParc();
            when(rendezVous.pourMembre(EMAIL)).thenReturn(List.of(rdvDeMarie()));

            List<ExportDonnees.RdvExport> exportes =
                    service.assembler(EMAIL).donneesPersonnelles().rendezVous();

            assertThat(exportes).singleElement().satisfies(rdv -> {
                assertThat(rdv.numero()).isEqualTo("RDV-2026-0001");
                assertThat(rdv.statut()).isEqualTo("EN_ATTENTE");
                assertThat(rdv.vehicule()).isEqualTo("1-ABC-123");
                assertThat(rdv.commentaire()).isEqualTo("Bruit a l'avant");
                assertThat(rdv.montantHtva()).isEqualByComparingTo("49.00");
                assertThat(rdv.prestations()).singleElement().satisfies(prestation -> {
                    assertThat(prestation.libelle()).isEqualTo("Vidange");
                    assertThat(prestation.prixUnitaireHtva()).isEqualByComparingTo("49.00");
                });
            });
        }

        @Test
        @DisplayName("restitue les abonnements à l'agenda, révoqués compris, sans empreinte du jeton")
        void abonnementsAgenda() {
            compteSansDonnees();
            AbonnementAgenda revoque = new AbonnementAgenda(marie, "a".repeat(64));
            ReflectionTestUtils.setField(revoque, "createdAt", Instant.parse("2026-09-01T08:00:00Z"));
            revoque.revoquer(Instant.parse("2026-10-01T08:00:00Z"));
            AbonnementAgenda actif = new AbonnementAgenda(marie, "b".repeat(64));
            ReflectionTestUtils.setField(actif, "createdAt", Instant.parse("2026-10-01T08:00:00Z"));
            ReflectionTestUtils.setField(actif, "dernierAccesLe", LocalDate.of(2026, 11, 29));
            when(abonnementsAgenda.pourMembre(EMAIL)).thenReturn(List.of(revoque, actif));

            assertThat(service.assembler(EMAIL).donneesPersonnelles().abonnementsAgenda()).containsExactly(
                    new ExportDonnees.AbonnementAgendaExport(Instant.parse("2026-09-01T08:00:00Z"),
                            Instant.parse("2026-10-01T08:00:00Z"), null, false),
                    new ExportDonnees.AbonnementAgendaExport(Instant.parse("2026-10-01T08:00:00Z"),
                            null, LocalDate.of(2026, 11, 29), true));
            // Le record n'a aucune composante pour l'empreinte : rien à masquer après coup.
            assertThat(ExportDonnees.AbonnementAgendaExport.class.getRecordComponents())
                    .extracting(RecordComponent::getName)
                    .containsExactly("creeLe", "revoqueLe", "dernierAccesLe", "actif");
        }

        @Test
        @DisplayName("une demande expirée sort avec son statut, sans date d'annulation")
        void rendezVousExpire() {
            compteSansDonnees();
            avecLaGolfAuParc();
            Rdv expire = rdvDeMarie();
            Instant echeance = Instant.parse("2026-06-09T10:00:00Z");
            expire.fixerEcheanceReponse(echeance);
            expire.expirer(echeance);
            when(rendezVous.pourMembre(EMAIL)).thenReturn(List.of(expire));

            assertThat(service.assembler(EMAIL).donneesPersonnelles().rendezVous())
                    .singleElement().satisfies(rdv -> {
                        assertThat(rdv.statut()).isEqualTo("EXPIRE");
                        assertThat(rdv.dateAnnulation()).isNull();
                    });
        }

        @Test
        @DisplayName("restitue les commandes avec leurs lignes et le detail HTVA / TVA / TVAC")
        void commandes() {
            compteSansDonnees();
            Commande commande = commandeAvecLignes();
            when(commandes.pourMembre(EMAIL)).thenReturn(List.of(commande));
            when(commandes.lignesDe(List.of(commande))).thenReturn(lignesDe(commande));

            List<ExportDonnees.CommandeExport> exportees =
                    service.assembler(EMAIL).donneesPersonnelles().commandes();

            assertThat(exportees).singleElement().satisfies(cmd -> {
                assertThat(cmd.numero()).isEqualTo("CMD-2026-0001");
                assertThat(cmd.statut()).isEqualTo("EN_ATTENTE_PAIEMENT");
                assertThat(cmd.montantHtva()).isEqualByComparingTo("39.98");
                assertThat(cmd.montantTva()).isEqualByComparingTo("8.40");
                assertThat(cmd.montantTvac()).isEqualByComparingTo("48.38");
                assertThat(cmd.lignes()).singleElement().satisfies(ligne -> {
                    assertThat(ligne.libelle()).isEqualTo("Plaquettes avant");
                    assertThat(ligne.quantite()).isEqualTo((short) 2);
                    // La ligne porte son prix unitaire taxe comprise et son total : la base
                    // et la TVA n'existent que sur la commande, par taux.
                    assertThat(ligne.prixUnitaireHtva()).isEqualByComparingTo("19.99");
                    assertThat(ligne.prixUnitaireTvac()).isEqualByComparingTo("24.19");
                    assertThat(ligne.totalTvac()).isEqualByComparingTo("48.38");
                });
            });
        }

        @Test
        @DisplayName("n'interroge pas les lignes quand le membre n'a aucune commande")
        void aucuneCommande() {
            compteSansDonnees();

            assertThat(service.assembler(EMAIL).donneesPersonnelles().commandes()).isEmpty();
            verify(commandes, never()).lignesDe(any());
        }

        @Test
        @DisplayName("restitue les vraies factures, avec leur numero legal et leurs montants figes")
        void factures() {
            compteSansDonnees();
            when(factures.pourMembre(EMAIL)).thenReturn(List.of(factureDe(commandeAvecLignes())));

            List<ExportDonnees.FactureExport> exportees =
                    service.assembler(EMAIL).donneesPersonnelles().factures();

            assertThat(exportees).singleElement().satisfies(facture -> {
                // Le numéro légal, d'une suite continue par exercice : pas le
                // numéro de commande, pas un identifiant technique.
                assertThat(facture.numero()).isEqualTo("2026-0007");
                assertThat(facture.dateEmission()).isEqualTo(EMISSION_FACTURE);
                assertThat(facture.montantHtva()).isEqualByComparingTo("39.98");
                assertThat(facture.montantTva()).isEqualByComparingTo("8.40");
                assertThat(facture.montantTvac()).isEqualByComparingTo("48.38");
                // Rattachement à la section commandes du même fichier.
                assertThat(facture.numeroCommande()).isEqualTo("CMD-2026-0001");
                // Aucun PDF encore fabriqué : il l'est à la première demande.
                assertThat(facture.pdfArchive()).isFalse();
            });
        }

        @Test
        @DisplayName("signale qu'un PDF est conserve une fois la facture archivee")
        void facturePdfArchive() {
            compteSansDonnees();
            Facture facture = factureDe(commandeAvecLignes());
            facture.archiverPdf("2026/2026-0007.pdf");
            when(factures.pourMembre(EMAIL)).thenReturn(List.of(facture));

            assertThat(service.assembler(EMAIL).donneesPersonnelles().factures())
                    .singleElement()
                    .extracting(ExportDonnees.FactureExport::pdfArchive).isEqualTo(true);
        }

        @Test
        @DisplayName("le binaire du PDF ne figure jamais dans l'export")
        void aucunBinaireDePdf() {
            compteSansDonnees();
            Facture facture = factureDe(commandeAvecLignes());
            facture.archiverPdf("2026/2026-0007.pdf");
            when(factures.pourMembre(EMAIL)).thenReturn(List.of(facture));

            // L'export est un document de données : il dit qu'un PDF est conservé,
            // il ne le transporte pas, ni le fichier, ni son emplacement sur le
            // serveur, qui ne décrit pas la personne.
            ExportDonnees.FactureExport exportee =
                    service.assembler(EMAIL).donneesPersonnelles().factures().get(0);
            assertThat(exportee.toString()).doesNotContain("2026/2026-0007.pdf");
        }

        @Test
        @DisplayName("un membre sans facture obtient une section vide, pas d'invention")
        void aucuneFacture() {
            compteSansDonnees();

            assertThat(service.assembler(EMAIL).donneesPersonnelles().factures()).isEmpty();
        }

        @Test
        @DisplayName("restitue chaque fil et ses messages, avec la date de lecture, les notifications et les avis")
        void echangesAvecLeGarage() {
            compteSansDonnees();
            Instant envoi = Instant.parse("2026-11-20T09:00:00Z");
            Utilisateur garage = new Utilisateur("garage@exemple.be", EMPREINTE, "Garage", "Atelier",
                    TypeUtilisateur.ADMINISTRATEUR);
            Conversation fil = new Conversation("FIL-2026-0007", marie, null, "Ma vidange");
            fil.ajouter(marie, RoleExpediteur.MEMBRE, "Quand puis-je venir ?", envoi);
            fil.ajouter(garage, RoleExpediteur.ADMINISTRATEUR, "Mardi à 9 h.", envoi.plusSeconds(3600));
            fil.marquerLuPar(RoleExpediteur.MEMBRE, envoi.plusSeconds(7200));
            when(fils.pourMembre(EMAIL)).thenReturn(List.of(fil));
            when(notificationsExport.pourMembre(EMAIL)).thenReturn(List.of(new Notification(marie,
                    TypeNotification.MESSAGE_RECU, "Nouveau message", "Ma vidange", envoi)));
            Avis avis = mock(Avis.class);
            when(avis.getNote()).thenReturn((short) 4);
            when(avis.getCommentaire()).thenReturn("Travail soigné.");
            when(avis.isPublie()).thenReturn(true);
            when(avisExport.pourMembre(EMAIL)).thenReturn(List.of(avis));

            ExportDonnees.DonneesPersonnelles donnees = service.assembler(EMAIL).donneesPersonnelles();

            ExportDonnees.FilExport exporte = donnees.messagerie().getFirst();
            assertThat(exporte.numero()).isEqualTo("FIL-2026-0007");
            assertThat(exporte.sujet()).isEqualTo("Ma vidange");
            assertThat(exporte.messages()).extracting(ExportDonnees.MessageExport::expediteur)
                    .containsExactly("MEMBRE", "ADMINISTRATEUR");
            assertThat(exporte.messages().get(1).luLe()).isEqualTo(envoi.plusSeconds(7200));
            assertThat(exporte.messages().get(0).luLe()).isNull();
            assertThat(donnees.notifications()).singleElement()
                    .satisfies(n -> assertThat(n.valeur()).isEqualTo("Ma vidange"));
            assertThat(donnees.avis()).singleElement()
                    .satisfies(a -> assertThat(a.commentaire()).isEqualTo("Travail soigné."));
        }

        @Test
        @DisplayName("restitue les devis tels qu'ils ont été figés : client, véhicule, lignes et totaux")
        void devisEmis() {
            compteSansDonnees();
            Panier panier = new Panier(marie);
            panier.ajouterPiece(plaquettes, 2);
            Devis emis = Devis.depuisLePanier("DEV-2026-0003", panier, golf,
                    Instant.parse("2026-11-24T09:30:00Z"), LocalDate.of(2026, 11, 24), Langue.fr);
            when(devis.pourMembre(EMAIL)).thenReturn(List.of(emis));

            ExportDonnees.DevisExport exporte = service.assembler(EMAIL).donneesPersonnelles().devis().get(0);

            assertThat(exporte.numero()).isEqualTo("DEV-2026-0003");
            assertThat(exporte.valableJusquAu()).isEqualTo(LocalDate.of(2026, 12, 24));
            assertThat(exporte.clientNom()).isEqualTo("Dupont");
            assertThat(exporte.vehiculePlaque()).isEqualTo(golf.getPlaque());
            assertThat(exporte.montantTvac()).isEqualByComparingTo(emis.getMontantTvac());
            assertThat(exporte.lignes()).singleElement()
                    .satisfies(ligne -> assertThat(ligne.quantite()).isEqualTo((short) 2));
        }

        @Test
        @DisplayName("restitue un vehicule supprime logiquement, marque comme tel")
        void vehiculeSupprime() {
            compteSansDonnees();
            golf.marquerSupprime(EMAIL, Instant.parse("2026-06-20T09:00:00Z"));
            avecLaGolfAuParc();

            List<ExportDonnees.VehiculeExport> exportes =
                    service.assembler(EMAIL).donneesPersonnelles().vehicules();

            // La ligne reste en base : l'effacer effacerait l'historique d'atelier,
            // donc la donnée est détenue et l'article 15 impose de la restituer.
            assertThat(exportes).singleElement().satisfies(vehicule -> {
                assertThat(vehicule.plaque()).isEqualTo("1-ABC-123");
                assertThat(vehicule.supprime()).isTrue();
                // Sans marqueur, le membre croirait posseder encore ce véhicule.
                assertThat(vehicule.dateSuppression()).isNotNull();
            });
        }

        @Test
        @DisplayName("l'historique d'atelier d'un vehicule supprime reste exporte")
        void historiqueDUnVehiculeSupprime() {
            compteSansDonnees();
            golf.marquerSupprime(EMAIL, Instant.parse("2026-06-20T09:00:00Z"));
            avecLaGolfAuParc();
            when(rendezVous.pourMembre(EMAIL)).thenReturn(List.of(rdvDeMarie()));
            Intervention intervention = new Intervention("INT-2026-0001", rdvDeMarie());
            when(interventions.pourVehicules(Set.of(ID_GOLF))).thenReturn(List.of(intervention));

            ExportDonnees.DonneesPersonnelles donnees =
                    service.assembler(EMAIL).donneesPersonnelles();

            // Retirer un véhicule du parc ne doit pas faire disparaître ses dossiers
            // de l'export : la suppression est logique précisément pour les garder.
            // La plaque est rapprochée depuis le parc, pas lue sur la relation.
            assertThat(donnees.rendezVous()).singleElement()
                    .satisfies(rdv -> assertThat(rdv.vehicule()).isEqualTo("1-ABC-123"));
            assertThat(donnees.interventions()).singleElement()
                    .satisfies(interv -> assertThat(interv.vehicule()).isEqualTo("1-ABC-123"));
        }

        @Test
        @DisplayName("sans vehicule, aucune intervention n'est cherchee")
        void aucunVehicule() {
            compteSansDonnees();

            assertThat(service.assembler(EMAIL).donneesPersonnelles().interventions()).isEmpty();
            // Un IN () vide n'a pas de sens et n'a pas à être soumis à la base.
            verify(interventions, never()).pourVehicules(any());
        }

        @Test
        @DisplayName("restitue le panier en cours : lignes, prix figes et date d'ajout")
        void panierEnCours() {
            compteSansDonnees();
            Panier panier = new Panier(marie);
            ReflectionTestUtils.setField(panier, "createdAt", CREATION_COMPTE);
            LignePanier ligne = panier.ajouterPiece(plaquettes, 2);
            ReflectionTestUtils.setField(ligne, "id", 7L);
            when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.of(panier));
            when(panierExport.datesAjout(any())).thenReturn(
                    List.of(new AjoutAuPanier(7L, Instant.parse("2026-08-20T09:00:00Z"))));

            ExportDonnees.PanierExport exporte =
                    service.assembler(EMAIL).donneesPersonnelles().panierEnCours();

            assertThat(exporte.dateCreation()).isEqualTo(CREATION_COMPTE);
            assertThat(exporte.nombreArticles()).isEqualTo(2);
            assertThat(exporte.totalHtva()).isEqualByComparingTo("39.98");
            assertThat(exporte.totalTva()).isEqualByComparingTo("8.40");
            assertThat(exporte.totalTvac()).isEqualByComparingTo("48.38");
            assertThat(exporte.lignes()).singleElement().satisfies(l -> {
                assertThat(l.libelle()).isEqualTo("Plaquettes avant");
                assertThat(l.quantite()).isEqualTo((short) 2);
                // Prix et taux figés à l'ajout (RM-30), pas ceux du catalogue courant.
                assertThat(l.prixUnitaireHtva()).isEqualByComparingTo("19.99");
                assertThat(l.tauxTva()).isEqualByComparingTo("21.00");
                assertThat(l.totalTvac()).isEqualByComparingTo("48.38");
                assertThat(l.dateAjout()).isEqualTo(Instant.parse("2026-08-20T09:00:00Z"));
            });
        }

        @Test
        @DisplayName("le panier en cours figure dans le document JSON livre")
        void panierDansLeJson() {
            compteSansDonnees();
            Panier panier = new Panier(marie);
            LignePanier ligne = panier.ajouterPiece(plaquettes, 1);
            ReflectionTestUtils.setField(ligne, "id", 7L);
            when(paniers.findByMembreEmail(EMAIL)).thenReturn(Optional.of(panier));
            when(panierExport.datesAjout(any())).thenReturn(
                    List.of(new AjoutAuPanier(7L, Instant.parse("2026-08-20T09:00:00Z"))));

            assertThat(documentJson(service.assembler(EMAIL)))
                    .contains("\"panier_en_cours\"")
                    .contains("\"date_ajout\" : \"2026-08-20T09:00:00Z\"")
                    .contains("Plaquettes avant");
        }

        @Test
        @DisplayName("sans panier, la section existe et annonce zero article")
        void panierAbsent() {
            compteSansDonnees();

            ExportDonnees.PanierExport exporte =
                    service.assembler(EMAIL).donneesPersonnelles().panierEnCours();

            // Une section vide affirme que rien n'est détenu. L'absence de
            // section laisserait planer un doute sur un oubli.
            assertThat(exporte.lignes()).isEmpty();
            assertThat(exporte.nombreArticles()).isZero();
            assertThat(exporte.totalTvac()).isEqualByComparingTo("0.00");
            assertThat(exporte.dateCreation()).isNull();
            // RM-19 : une lecture ne provoque aucune création de panier.
            verify(panierExport, never()).datesAjout(any());
        }

        @Test
        @DisplayName("restitue les interventions au statut percu par le membre (RM-16)")
        void interventions() {
            compteSansDonnees();
            avecLaGolfAuParc();
            Intervention intervention = new Intervention("INT-2026-0001", rdvDeMarie());
            intervention.demarrer(MAINTENANT);
            intervention.suspendre();
            when(interventions.pourVehicules(Set.of(ID_GOLF))).thenReturn(List.of(intervention));

            List<ExportDonnees.InterventionExport> exportees =
                    service.assembler(EMAIL).donneesPersonnelles().interventions();

            assertThat(exportees).singleElement().satisfies(interv -> {
                assertThat(interv.numero()).isEqualTo("INT-2026-0001");
                // SUSPENDUE est une mécanique interne d'atelier : le membre lit
                // « En cours », dans l'export comme sur son écran de suivi.
                assertThat(interv.statut()).isEqualTo("En cours");
                assertThat(interv.rendezVous()).isEqualTo("RDV-2026-0001");
                assertThat(interv.vehicule()).isEqualTo("1-ABC-123");
                assertThat(interv.montantDevisInitialHtva()).isEqualByComparingTo("49.00");
                assertThat(interv.lignes()).singleElement().satisfies(ligne -> {
                    assertThat(ligne.libelle()).isEqualTo("Vidange");
                    assertThat(ligne.type()).isEqualTo("MAIN_OEUVRE");
                    assertThat(ligne.accordMembre()).isNull();
                });
            });
        }

        @Test
        @DisplayName("joint le rappel legal du traitement, dans la langue du membre")
        void informationsTraitement() {
            compteSansDonnees();
            marie.setLangue(Langue.nl);

            ExportDonnees export = service.assembler(EMAIL);

            assertThat(export.informationsTraitement().finalites()).isNotEmpty();
            assertThat(export.informationsTraitement().destinataires()).isNotEmpty();
            assertThat(export.informationsTraitement().dureesConservation()).isNotEmpty();
            assertThat(export.informationsTraitement().droits()).isNotEmpty();
            assertThat(export.informationsTraitement().responsableTraitement())
                    .contains("verwerking");
        }
    }

    @Nested
    @DisplayName("Consentements")
    class Consentements {

        @Test
        @DisplayName("restitue l'adresse IP et l'horodatage : ce sont des donnees du membre")
        void adresseIpRestituee() {
            compteSansDonnees();
            when(consentements.pourMembre(EMAIL)).thenReturn(List.of(
                    Consentement.acceptation(marie, TypeDocumentConsentement.CGV,
                            "CGV-2026-01", "81.240.10.7",
                            Instant.parse("2026-03-01T07:59:00Z"))));

            List<ExportDonnees.ConsentementExport> exportes =
                    service.assembler(EMAIL).donneesPersonnelles().consentements();

            assertThat(exportes).singleElement().satisfies(preuve -> {
                assertThat(preuve.typeDocument()).isEqualTo("CGV");
                assertThat(preuve.versionAcceptee()).isEqualTo("CGV-2026-01");
                assertThat(preuve.accorde()).isTrue();
                assertThat(preuve.adresseIp()).isEqualTo("81.240.10.7");
                assertThat(preuve.dateConsentement())
                        .isEqualTo(Instant.parse("2026-03-01T07:59:00Z"));
            });
        }

        @Test
        @DisplayName("l'IP du consentement figure aussi dans le document JSON livre")
        void adresseIpDansLeJson() {
            compteSansDonnees();
            when(consentements.pourMembre(EMAIL)).thenReturn(List.of(
                    Consentement.acceptation(marie, TypeDocumentConsentement.CGV,
                            "CGV-2026-01", "81.240.10.7", MAINTENANT)));

            assertThat(documentJson(service.assembler(EMAIL)))
                    .contains("\"adresse_ip\"")
                    .contains("81.240.10.7");
        }

        @Test
        @DisplayName("le consentement marketing suit la derniere preuve NEWSLETTER, retrait compris")
        void marketingSuitLeRetrait() {
            compteSansDonnees();
            Consentement inscription = Consentement.acceptation(marie,
                    TypeDocumentConsentement.NEWSLETTER, "NL-2026-01", "81.240.10.7",
                    Instant.parse("2026-02-01T10:00:00Z"));
            // La table est append-only : un retrait s'écrit en nouvelle ligne
            // accorde = false. Aucune fabrique publique ne le fait encore (F25) :
            // le test simule la ligne que la base sait déjà porter.
            Consentement retrait = Consentement.acceptation(marie,
                    TypeDocumentConsentement.NEWSLETTER, "NL-2026-01", "81.240.10.7",
                    Instant.parse("2026-05-01T10:00:00Z"));
            ReflectionTestUtils.setField(retrait, "accorde", false);
            when(consentements.pourMembre(EMAIL)).thenReturn(List.of(inscription, retrait));

            ExportDonnees export = service.assembler(EMAIL);

            assertThat(export.donneesPersonnelles().profil().consentementMarketing()).isFalse();
            // L'historique complet reste restitué : le retrait ne fait pas
            // disparaître la preuve de l'acceptation initiale.
            assertThat(export.donneesPersonnelles().consentements()).hasSize(2);
        }

        @Test
        @DisplayName("aucune preuve NEWSLETTER vaut consentement marketing refuse")
        void marketingAbsentVautRefus() {
            compteSansDonnees();

            assertThat(service.assembler(EMAIL).donneesPersonnelles().profil()
                    .consentementMarketing()).isFalse();
        }
    }

    @Nested
    @DisplayName("Exclusions")
    class Exclusions {

        @Test
        @DisplayName("le document ne contient jamais le mot de passe, meme hache")
        void aucunMotDePasse() {
            compteSansDonnees();

            String document = documentJson(service.assembler(EMAIL));

            assertThat(document)
                    .doesNotContain(EMPREINTE)
                    .doesNotContain("$2a$")
                    .doesNotContain("mot_de_passe_hache")
                    .doesNotContain("motDePasseHache");
        }

        @Test
        @DisplayName("le document ne contient aucun secret technique ni jeton")
        void aucunSecretTechnique() {
            compteSansDonnees();
            marie.enregistrerJetonVerification("jeton-secret-a-ne-jamais-exporter",
                    MAINTENANT.plus(Duration.ofHours(1)));

            String document = documentJson(service.assembler(EMAIL));

            assertThat(document)
                    .doesNotContain("jeton-secret-a-ne-jamais-exporter")
                    .doesNotContain("jeton_verification");
        }

        @Test
        @DisplayName("annonce explicitement l'absence de donnees de carte bancaire")
        void noteSurLesDonneesBancaires() {
            compteSansDonnees();

            ExportDonnees export = service.assembler(EMAIL);

            assertThat(export.exclusions().donneesBancaires())
                    .isNotBlank()
                    .containsIgnoringCase("carte bancaire");
            assertThat(export.exclusions().motDePasse()).isNotBlank();
            assertThat(export.exclusions().secretsTechniques()).isNotBlank();
        }

        @Test
        @DisplayName("restitue les donnees de connexion sans les jetons associes")
        void donneesDeConnexion() {
            compteSansDonnees();
            marie.enregistrerConnexionReussie(Instant.parse("2026-08-20T06:00:00Z"));
            marie.confirmerAdresseEmail(Instant.parse("2026-08-19T10:00:00Z"));

            ExportDonnees.ConnexionExport connexion =
                    service.assembler(EMAIL).donneesPersonnelles().connexionEtSecurite();

            assertThat(connexion.derniereConnexion())
                    .isEqualTo(Instant.parse("2026-08-20T06:00:00Z"));
            assertThat(connexion.emailVerifie()).isTrue();
            assertThat(connexion.emailVerifieLe()).isEqualTo(Instant.parse("2026-08-19T10:00:00Z"));
            assertThat(connexion.tentativesEchoueesEnCours()).isZero();
            assertThat(connexion.premierEchecEnCoursLe()).isNull();
            assertThat(connexion.compteVerrouilleJusquA()).isNull();
        }
    }

    @Nested
    @DisplayName("Etancheite")
    class Etancheite {

        @Test
        @DisplayName("interroge chaque source avec la seule adresse du membre connecte")
        void toutesLesRequetesPortentSurLeMembreConnecte() {
            compteSansDonnees();
            avecLaGolfAuParc();

            service.assembler(EMAIL);

            // Aucune section ne peut ramener la donnée d'un tiers : l'adresse du
            // membre connecté est la condition de chaque chargement, pas un filtre
            // appliqué après coup. L'étanchéité réelle, côté SQL, est prouvée par
            // ExportDonneesIT sur deux membres en base.
            verify(utilisateurs).findByEmail(EMAIL);
            verify(vehicules).pourMembre(ID_MARIE);
            verify(rendezVous).pourMembre(EMAIL);
            verify(commandes).pourMembre(EMAIL);
            verify(consentements).pourMembre(EMAIL);
            verify(paniers).findByMembreEmail(EMAIL);
            // Les interventions sont cherchées par les véhicules du membre, seule
            // liste qui inclut ceux qu'il a retirés de son parc.
            verify(interventions).pourVehicules(Set.of(ID_GOLF));
        }

        @Test
        @DisplayName("refuse d'exporter pour une adresse sans compte")
        void adresseInconnue() {
            when(utilisateurs.findByEmail("inconnu@exemple.be"))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.assembler("inconnu@exemple.be"))
                    .isInstanceOf(RessourceIntrouvableException.class);
        }
    }

    @Nested
    @DisplayName("Gardes de l'export")
    class Gardes {

        private void motDePasseValide() {
            lenient().when(encodeur.matches("MotDePasseDeMarie!", EMPREINTE)).thenReturn(true);
        }

        @Test
        @DisplayName("produit une archive datée du jour, document JSON compris, quand les deux gardes passent")
        void exportNominal() {
            compteSansDonnees();
            motDePasseValide();

            FichierExport fichier = service.exporter(EMAIL, "MotDePasseDeMarie!");

            assertThat(fichier.nom()).isEqualTo("mes-donnees-2026-08-22.zip");
            assertThat(LectureArchive.document(fichier.contenu()))
                    .contains("\"donnees_personnelles\"")
                    .contains("\"informations_traitement\"");
        }

        @Test
        @DisplayName("verifie le mot de passe par l'encodeur, jamais par egalite de chaines")
        void reauthentificationParEncodeur() {
            compteSansDonnees();
            motDePasseValide();

            service.exporter(EMAIL, "MotDePasseDeMarie!");

            verify(encodeur).matches("MotDePasseDeMarie!", EMPREINTE);
        }

        @Test
        @DisplayName("mauvais mot de passe : refus, et aucun octet produit")
        void mauvaisMotDePasse() {
            compteSansDonnees();
            when(encodeur.matches("mauvais", EMPREINTE)).thenReturn(false);

            assertThatThrownBy(() -> service.exporter(EMAIL, "mauvais"))
                    .isInstanceOf(ReauthentificationEchoueeException.class);
            // Aucune source n'est même interrogée : la garde précède l'agrégation.
            verify(vehicules, never()).pourMembre(any());
        }

        @Test
        @DisplayName("mot de passe absent : refus sans solliciter l'encodeur")
        void motDePasseAbsent() {
            compteSansDonnees();

            assertThatThrownBy(() -> service.exporter(EMAIL, null))
                    .isInstanceOf(ReauthentificationEchoueeException.class);
            assertThatThrownBy(() -> service.exporter(EMAIL, ""))
                    .isInstanceOf(ReauthentificationEchoueeException.class);
            // BCrypt lève sur un mot de passe nul : la garde le traite comme un
            // échec métier, pas comme une panne technique.
            verify(encodeur, never()).matches(any(), any());
        }

        @Test
        @DisplayName("un echec de mot de passe ne consomme pas le quota de 24 heures")
        void echecNeConsommePasLeQuota() {
            compteSansDonnees();
            motDePasseValide();
            when(encodeur.matches("mauvais", EMPREINTE)).thenReturn(false);

            assertThatThrownBy(() -> service.exporter(EMAIL, "mauvais"))
                    .isInstanceOf(ReauthentificationEchoueeException.class);

            // Le membre reste en droit d'exporter : sinon, un tiers pourrait le
            // priver de son droit d'accès en saisissant un mot de passe au hasard.
            assertThat(service.attenteRestante(EMAIL)).isEmpty();
            assertThat(service.exporter(EMAIL, "MotDePasseDeMarie!").contenu()).isNotEmpty();
        }

        @Test
        @DisplayName("un second export dans les 24 heures est refuse, avec le temps restant")
        void secondExportRefuse() {
            compteSansDonnees();
            motDePasseValide();
            service.exporter(EMAIL, "MotDePasseDeMarie!");

            assertThatThrownBy(() -> service.exporter(EMAIL, "MotDePasseDeMarie!"))
                    .isInstanceOf(ExportTropRecentException.class)
                    .satisfies(refus -> assertThat(
                            ((ExportTropRecentException) refus).getAttenteRestante())
                            .isEqualTo(RegistreExportsRecents.DELAI_ENTRE_EXPORTS));
        }

        @Test
        @DisplayName("la limite est propre a chaque membre")
        void limitePropreAuMembre() {
            compteSansDonnees();
            motDePasseValide();
            service.exporter(EMAIL, "MotDePasseDeMarie!");

            assertThat(service.attenteRestante(EMAIL)).isPresent();
            assertThat(service.attenteRestante("jean@exemple.be")).isEmpty();
        }

        @Test
        @DisplayName("expose l'echeance a l'ecran avant meme la tentative")
        void echeanceExposee() {
            compteSansDonnees();
            motDePasseValide();

            assertThat(service.attenteRestante(EMAIL)).isEmpty();
            service.exporter(EMAIL, "MotDePasseDeMarie!");
            assertThat(service.attenteRestante(EMAIL))
                    .contains(RegistreExportsRecents.DELAI_ENTRE_EXPORTS);
        }
    }
}
