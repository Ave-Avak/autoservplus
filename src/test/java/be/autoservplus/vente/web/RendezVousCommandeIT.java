package be.autoservplus.vente.web;

import be.autoservplus.support.CommandesDeTest;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.communication.service.Courriel;
import be.autoservplus.communication.service.TransportCourriel;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.service.InterventionService;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.AdminRdvService;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.retractation.service.AdminRetractationService;
import be.autoservplus.retractation.service.RetractationService;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.RelevesDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.DelaiRetractation;
import be.autoservplus.vente.domain.PrestationUniqueAuPanierException;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.service.CommandeService;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import be.autoservplus.vente.service.RendezVousCommandeService;
import org.hamcrest.Matchers;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Prestation payée en ligne, puis planifiée par le membre : la commande annonce ce qui
 * reste à planifier, le rendez-vous reprend la ligne payée, et un rendez-vous annulé la
 * rend de nouveau à planifier.
 */
@SpringBootTest
@AutoConfigureMockMvc
@WithMockUser(username = "marie.planif@exemple.be", roles = "MEMBRE")
@DisplayName("Rendez-vous d'une prestation payée en ligne (intégration)")
class RendezVousCommandeIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final String MARIE = "marie.planif@exemple.be";
    private static final String JEAN = "jean.planif@exemple.be";
    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");

    @Autowired private MockMvc mvc;
    @Autowired private Clock horloge;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private PanierService panierService;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private RendezVousCommandeService service;
    @Autowired private FuseauGarage fuseau;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private RetractationService retractations;
    @Autowired private AdminRdvService adminRdv;
    @Autowired private AdminRetractationService adminRetractations;
    @Autowired private ApplicationEventPublisher evenements;
    @Autowired private CommandeService commandeService;
    @Autowired private InterventionService dossiers;
    @Autowired private RdvService rdvService;
    /** Espionné, pas remplacé : les courriels partent comme ailleurs, le test compte ceux du client. */
    @MockitoSpyBean private TransportCourriel transport;

    private UUID golf;

    @BeforeEach
    void setUp() {
        golf = transactions.execute(statut -> {
            Utilisateur marie = utilisateurs.findByEmail(MARIE).orElseGet(() -> utilisateurs.save(
                    MembresDeTest.membre(MARIE, "$2a$12$h", "Dupont", "Marie")));
            utilisateurs.findByEmail(JEAN).orElseGet(() -> utilisateurs.save(
                    MembresDeTest.membre(JEAN, "$2a$12$h", "Martin", "Jean")));
            return vehicules.findByMembre(MARIE).stream().findFirst()
                    .orElseGet(() -> vehicules.save(new Vehicule(marie, "2-PLA-%03d".formatted(COMPTEUR.getAndIncrement()),
                            "Volkswagen", "Golf", Motorisation.DIESEL)))
                    .getReference();
        });
    }

    private Prestation prestation(String libelle) {
        return transactions.execute(statut -> {
            Categorie atelier = categories.findByCode("IT-PLA-ATE").orElseGet(() -> categories.save(
                    new Categorie("IT-PLA-ATE", "Entretien", TypeCategorie.SERVICE)));
            return prestations.save(new Prestation(atelier, "IT-PLA-" + COMPTEUR.getAndIncrement(),
                    libelle, new BigDecimal("49.00"), 30));
        });
    }

    /** Commande d'une prestation, payée jusqu'au webhook confirmé. Rend sa référence. */
    private UUID commandePayee(Prestation prestation, boolean renonciationVi53) throws Exception {
        panierService.ajouterService(MARIE, prestation.getReference(), 1);
        return conclureEtPayer(MARIE, renonciationVi53);
    }

    /** Conclut le panier du membre et le paie jusqu'au webhook confirmé. Rend la référence. */
    private UUID conclureEtPayer(String email, boolean renonciationVi53) throws Exception {
        String redirection = mvc.perform(post("/commande").with(user(email).roles("MEMBRE")).with(csrf())
                        .param("cgv", "true").param("renonciationVi53", String.valueOf(renonciationVi53)))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        UUID reference = UUID.fromString(CommandesDeTest.reference(redirection, jdbc));
        String paiement = mvc.perform(post("/commande/{ref}/payer", reference)
                        .with(user(email).roles("MEMBRE")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        String chezLePrestataire = paiement.substring(paiement.lastIndexOf('/') + 1);
        prestataireFictif.programmerStatut(chezLePrestataire, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement").with(csrf()).param("id", chezLePrestataire))
                .andExpect(status().isOk());
        return reference;
    }

    private static final String ADMIN = "admin@autoservplus.be";

    @Test
    @DisplayName("garage qui confirme lui-même les demandes : le rendez-vous d'une prestation payée est confirmé d'office")
    void rendezVousPayeConfirmeDOffice() throws Exception {
        jdbc.update("UPDATE parametre_atelier SET confirmation_automatique = false");
        try {
            UUID rdv = planifier(commandePayee(prestation("Vidange payée à confirmer"), true));
            assertThat(jdbc.queryForObject("SELECT statut || ' ' || (echeance_reponse IS NULL) FROM rdv WHERE reference = ?",
                    String.class, rdv)).isEqualTo("CONFIRME true");
            // Une demande ordinaire attend toujours la réponse du garage.
            UUID ordinaire = rendezVousOrdinaire("Diagnostic à confirmer");
            assertThat(jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, ordinaire))
                    .isEqualTo("EN_ATTENTE");
        } finally {
            jdbc.update("UPDATE parametre_atelier SET confirmation_automatique = true");
        }
    }

    @Test
    @DisplayName("rétractation d'une prestation dont l'exécution est demandée : la page dit la part due et la fin du droit")
    void retractationDitLaLimiteDuDroit() throws Exception {
        UUID avecDemande = commandePayee(prestation("Vidange avec demande"), true);
        // Le paiement passe par MockMvc, qui vide le contexte de sécurité du test : Marie le retrouve.
        List<SimpleGrantedAuthority> roles = List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new User(MARIE, "n/a", roles), "n/a", roles));
        UUID sansDemande = commandePayee(prestation("Vidange sans demande d'exécution"), false);
        var marie = user(MARIE).roles("MEMBRE");
        mvc.perform(get("/commandes/{ref}/annulation", avecDemande).with(marie).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("vous devez au garage un montant proportionnel")))
                .andExpect(content().string(containsString("CDE, art. VI.51, § 3")));
        mvc.perform(get("/commandes/{ref}/annulation", sansDemande).with(marie).locale(Locale.FRENCH))
                .andExpect(content().string(Matchers.not(containsString("montant proportionnel"))));
    }

    /** Rendez-vous ordinaire de Marie, sans paiement ni dossier, au premier créneau libre. */
    private UUID rendezVousOrdinaire(String nom) {
        UUID prestation = prestation(nom).getReference();
        LocalDate jour = fuseau.jour(horloge.instant()).plusDays(2);
        for (int i = 0; i < 40; i++, jour = jour.plusDays(1)) {
            var creneaux = rdvService.creneauxPour(jour, List.of(prestation));
            if (!creneaux.isEmpty()) {
                String debut = creneaux.get(0).valeur();
                return executerEn(MARIE, "ROLE_MEMBRE", () -> rdvService.reserver(MARIE, golf, List.of(prestation),
                        Instant.parse(debut), null).getReference());
            }
        }
        throw new AssertionError("Aucun créneau pour un rendez-vous ordinaire.");
    }

    private Integer filsDe(UUID fil) {
        return jdbc.queryForObject("SELECT count(*) FROM conversation WHERE reference = ?", Integer.class, fil);
    }

    @Test
    @DisplayName("un échange par rendez-vous : le premier message ouvre un fil sur le rendez-vous, le même lien le rouvre ensuite")
    void echangeParRendezVous() throws Exception {
        UUID rdv = rendezVousOrdinaire("Contrôle à discuter");
        var marie = user(MARIE).roles("MEMBRE");

        mvc.perform(get("/mes-messages/nouveau").param("rendezVous", rdv.toString()).with(marie).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Rendez-vous RDV-")))
                .andExpect(content().string(Matchers.not(containsString("citez son numéro"))));
        String redirection = mvc.perform(post("/mes-messages/nouveau").with(marie).with(csrf())
                        .param("rendezVous", rdv.toString()).param("sujet", "Rendez-vous à discuter")
                        .param("corps", "Puis-je déposer la voiture la veille ?"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        UUID fil = UUID.fromString(redirection.replace("/mes-messages/", ""));
        assertThat(jdbc.queryForObject("SELECT r.reference FROM conversation c JOIN rdv r ON r.id = c.rdv_id "
                + "WHERE c.reference = ?", UUID.class, fil)).isEqualTo(rdv);

        mvc.perform(get("/mes-messages/nouveau").param("rendezVous", rdv.toString()).with(marie))
                .andExpect(redirectedUrl("/mes-messages/" + fil));
        // Le fil mène à son rendez-vous, et chaque message porte son heure.
        mvc.perform(get("/mes-messages/{ref}", fil).with(marie).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("/mes-rendez-vous/" + rdv)))
                .andExpect(content().string(Matchers.matchesPattern("(?s).*\\d{4}, \\d{2}:\\d{2}.*")));
        mvc.perform(get("/mes-messages/nouveau").param("rendezVous", rdv.toString()).with(user(JEAN).roles("MEMBRE")))
                .andExpect(status().isNotFound());

        // Le dossier ouvert à l'arrivée du client retrouve le fil de son rendez-vous.
        jdbc.update("UPDATE rdv SET debut = now() - interval '2 hours', fin = now() - interval '1 hour', "
                + "statut = 'CONFIRME' WHERE reference = ?", rdv);
        executerEn(ADMIN, "ROLE_ADMINISTRATEUR", () -> adminRdv.marquerHonore(rdv));
        UUID dossier = dossierDuRendezVous(rdv);
        mvc.perform(get("/admin/interventions/{ref}", dossier).with(user(ADMIN).roles("ADMINISTRATEUR")))
                .andExpect(content().string(containsString("/admin/messages/" + fil)));
    }

    @Test
    @DisplayName("le garage écrit depuis le dossier : un seul fil, le client notifié, et son lien mène au même fil")
    void garageEcritDepuisLeDossier() throws Exception {
        UUID commande = commandePayee(prestation("Vidange à commenter"), true);
        UUID rdv = planifier(commande);
        UUID dossier = dossierDuRendezVous(rdv);
        var admin = user(ADMIN).roles("ADMINISTRATEUR");

        String redirection = mvc.perform(post("/admin/interventions/{ref}/message", dossier).with(admin).with(csrf())
                        .param("sujet", "Votre vidange").param("corps", "Nous avons besoin de la carte grise."))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        UUID fil = UUID.fromString(redirection.replace("/admin/messages/", ""));
        assertThat(filsDe(fil)).isEqualTo(1);
        mvc.perform(get("/admin/messages/{ref}", fil).with(admin).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("/admin/interventions/" + dossier)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification n JOIN utilisateur u ON u.id = n.membre_id "
                + "WHERE u.email = ? AND n.type = 'MESSAGE_RECU' AND n.cible_reference = ?", Integer.class, MARIE, fil))
                .isEqualTo(1);

        mvc.perform(get("/mes-messages/nouveau").param("rendezVous", rdv.toString()).with(user(MARIE).roles("MEMBRE")))
                .andExpect(redirectedUrl("/mes-messages/" + fil));
        // Un second message du garage entre dans le même fil.
        mvc.perform(post("/admin/interventions/{ref}/message", dossier).with(admin).with(csrf())
                        .param("corps", "Merci, c'est reçu."))
                .andExpect(redirectedUrl("/admin/messages/" + fil));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation c JOIN intervention i ON i.id = c.intervention_id "
                + "WHERE i.reference = ?", Integer.class, dossier)).isEqualTo(1);
    }

    /** Dossier non annulé né du rendez-vous, ou nul. */
    private UUID dossierDuRendezVous(UUID rdv) {
        return jdbc.query("SELECT i.reference FROM intervention i JOIN rdv r ON r.id = i.rdv_id "
                + "WHERE r.reference = ? AND i.statut <> 'ANNULEE'", (ligne, n) -> (UUID) ligne.getObject(1), rdv)
                .stream().findFirst().orElse(null);
    }

    @Test
    @DisplayName("rendez-vous fixé pour une prestation payée : son dossier s'ouvre aussitôt, planifié, sans entamer la commande")
    void dossierOuvertAuRendezVousFixe() throws Exception {
        UUID commande = commandePayee(prestation("Vidange au dossier ouvert"), true);
        UUID rdv = planifier(commande);

        UUID dossier = dossierDuRendezVous(rdv);
        assertThat(dossier).isNotNull();
        // La page du rendez-vous dit ce qui est payé et ce qui reste, dans les mots du dossier.
        mvc.perform(get("/mes-rendez-vous/{ref}", rdv).with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("Payé en ligne")))
                .andExpect(content().string(containsString("À régler à l&#39;atelier")))
                .andExpect(content().string(Matchers.not(containsString("Montant estimé TVA comprise"))));
        assertThat(statutDuDossier(dossier)).isEqualTo("PLANIFIEE");
        // La liste des prestations à planifier lit ce dossier et y mène, sous « Toutes » : par
        // défaut, elle ne montre que ce qui reste à planifier (K36).
        mvc.perform(get("/admin/commandes-a-planifier").param("toutes", "true")
                        .with(user(ADMIN).roles("ADMINISTRATEUR")).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("/admin/interventions/" + dossier)));
        mvc.perform(get("/admin/commandes-a-planifier").with(user(ADMIN).roles("ADMINISTRATEUR")).locale(Locale.FRENCH))
                .andExpect(content().string(not(containsString("/admin/commandes-a-planifier/" + commande))));
        // Ouvrir n'est pas démarrer : le garage peut toujours annuler la commande.
        mvc.perform(get("/admin/commandes/{ref}", commande).with(user(ADMIN).roles("ADMINISTRATEUR")))
                .andExpect(content().string(containsString("/admin/commandes/" + commande + "/annuler")));
    }

    @Test
    @DisplayName("prestations à planifier : le garage lit le libellé dans la langue de son écran, pas celui figé pour le client (K36)")
    void libelleDansLaLangueDuGarage() throws Exception {
        UUID commande = commandePayee(prestation("Vidange du garage francophone"), false);
        // Figé à l'ajout au panier dans la langue du client, néerlandophone ici.
        jdbc.update("UPDATE ligne_panier SET libelle_fige = 'Olieverversing van de klant' "
                + "WHERE commande_id = (SELECT id FROM commande WHERE reference = ?)", commande);

        mvc.perform(get("/admin/commandes-a-planifier").with(user(ADMIN).roles("ADMINISTRATEUR")).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("Vidange du garage francophone")))
                .andExpect(content().string(not(containsString("Olieverversing van de klant"))));
    }

    @Test
    @DisplayName("rendez-vous annulé puis replanifié : le même dossier suit le nouveau rendez-vous")
    void dossierSuitLeRendezVousSuivant() throws Exception {
        UUID commande = commandePayee(prestation("Vidange replanifiée"), true);
        UUID premier = planifier(commande);
        UUID dossier = dossierDuRendezVous(premier);
        executerEn(ADMIN, "ROLE_ADMINISTRATEUR", () -> adminRdv.annulerParLeGarage(premier, "Pont en panne"));

        UUID second = planifier(commande);

        assertThat(dossierDuRendezVous(second)).isEqualTo(dossier);
        assertThat(statutDuDossier(dossier)).isEqualTo("PLANIFIEE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM intervention i JOIN ligne_intervention li "
                + "ON li.intervention_id = i.id JOIN ligne_panier lp ON lp.id = li.ligne_panier_id "
                + "JOIN commande c ON c.id = lp.commande_id WHERE c.reference = ? AND i.statut <> 'ANNULEE'",
                Integer.class, commande)).isEqualTo(1);
    }

    @Test
    @DisplayName("dossier né du rendez-vous, sans demande VI.53 : démarrer avant la fin du délai demande la confirmation")
    void demarrageDansLeDelaiSansDemande() throws Exception {
        UUID commande = commandePayee(prestation("Vidange sans demande"), false);
        UUID dossier = dossierDuRendezVous(planifier(commande));

        assertThat(executerEn(ADMIN, "ROLE_ADMINISTRATEUR", () -> dossiers.confirmationDemarrageRequise(dossier)))
                .isTrue();
    }

    @Test
    @DisplayName("dossier clos avant la date du rendez-vous : le rendez-vous est honoré au moment des travaux, son créneau libéré")
    void rendezVousHonoreALaCloture() throws Exception {
        UUID commande = commandePayee(prestation("Vidange avancée"), true);
        UUID rdv = planifier(commande);
        Timestamp prevu = jdbc.queryForObject("SELECT debut FROM rdv WHERE reference = ?",
                Timestamp.class, rdv);
        UUID dossier = dossierDuRendezVous(rdv);

        executerEn(ADMIN, "ROLE_ADMINISTRATEUR", () -> dossiers.demarrer(dossier, true));
        executerEn(ADMIN, "ROLE_ADMINISTRATEUR",
                () -> dossiers.terminer(dossier, RelevesDeTest.complet()));

        assertThat(jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, rdv))
                .isEqualTo("HONORE");
        assertThat(jdbc.queryForObject("SELECT debut_prevu FROM rdv WHERE reference = ?",
                Timestamp.class, rdv)).isEqualTo(prevu);
        assertThat(jdbc.queryForObject("SELECT fin <= now() FROM rdv WHERE reference = ?", Boolean.class, rdv))
                .isTrue();
        // Le créneau prévu est libéré : le rendez-vous, honoré, n'y est plus, et un autre membre peut le réserver.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv r JOIN rdv m ON m.poste_id = r.poste_id "
                + "WHERE m.reference = ? AND r.statut IN ('EN_ATTENTE', 'CONFIRME') AND r.debut = ?",
                Integer.class, rdv, prevu)).isZero();
        // Le garage lit la date prévue et le dossier sur la page du rendez-vous.
        mvc.perform(get("/admin/rendez-vous/{ref}", rdv).with(user(ADMIN).roles("ADMINISTRATEUR")).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("avancé à la clôture du dossier")))
                .andExpect(content().string(containsString("/admin/interventions/" + dossier)));
        // Prestation exécutée après la demande VI.53 : la rétractation n'est plus offerte (art. VI.53, 1°).
        assertThat(detail(commande)).doesNotContain("Renoncer au contrat ici");
    }

    @Test
    @DisplayName("commande à planifier au back-office : demande VI.53 dite, rendez-vous et dossier cliquables, ouverture sans rendez-vous sur le véhicule choisi")
    void pageDeLaCommandeAPlanifier() throws Exception {
        UUID commande = commandePayee(prestation("Vidange au comptoir"), false);
        var admin = user(ADMIN).roles("ADMINISTRATEUR");

        String page = mvc.perform(get("/admin/commandes-a-planifier/{ref}", commande).with(admin).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        // Le champ du formulaire sans rendez-vous, rendu sur deux lignes. Celui du formulaire des
        // créneaux n'existe que si le premier jour de la fenêtre en a : commandée le 10/12/2026,
        // la commande ouvrait sa fenêtre le 25/12, férié.
        assertThat(page).contains("n&#39;a pas demandé l&#39;exécution pendant le délai de rétractation")
                .containsPattern("name=\"vehicule\"\\s+value=\"" + golf + "\">\\s*"
                        + Pattern.quote("<p>Véhicule choisi par le client : Volkswagen Golf"))
                .contains("Ouvrir le dossier sans rendez-vous");

        String redirection = mvc.perform(post("/admin/commandes-a-planifier/{ref}", commande).with(admin).with(csrf())
                        .param("vehicule", golf.toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/admin/interventions/*"))
                .andReturn().getResponse().getRedirectedUrl();
        UUID dossier = UUID.fromString(redirection.replace("/admin/interventions/", ""));
        mvc.perform(get("/admin/commandes-a-planifier/{ref}", commande).with(admin).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("/admin/interventions/" + dossier)));
        // Le numéro de la commande d'origine mène à sa page, dans la liste des dossiers comme sur
        // le dossier, et la liste dit quand chaque dossier a été ouvert.
        // La date d'ouverture est dans la colonne « Ouvert le » du tableau, sur la ligne du dossier.
        Document liste = Jsoup.parse(mvc.perform(get("/admin/interventions").with(admin).locale(Locale.FRENCH))
                .andReturn().getResponse().getContentAsString());
        Element ligne = liste.selectFirst("tbody tr:has(a[href='/admin/commandes/" + commande + "'])");
        assertThat(ligne).as("ligne du dossier, avec le lien de sa commande").isNotNull();
        int colonne = liste.select("thead th").eachText().indexOf("Ouvert le");
        assertThat(colonne).as("colonne « Ouvert le »").isNotNegative();
        assertThat(ligne.select("td").get(colonne).text()).matches("\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2}");
        mvc.perform(get("/admin/interventions/{ref}", dossier).with(admin).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("href=\"/admin/commandes/" + commande + "\"")));
    }

    /** Ouvre le dossier sans rendez-vous, comme le garage au back-office, et rend sa référence. */
    private UUID ouvrirLeDossier(UUID commande) {
        return executerEn(ADMIN, "ROLE_ADMINISTRATEUR",
                () -> dossiers.creerDepuisCommande(commande, golf).getReference());
    }

    private String statutDuDossier(UUID dossier) {
        return jdbc.queryForObject("SELECT statut FROM intervention WHERE reference = ?", String.class, dossier);
    }

    @Test
    @DisplayName("dossier seulement planifié puis rétractation acceptée : la commande n'est pas entamée, le dossier tombe avec elle")
    void dossierPlanifiePuisRetractation() throws Exception {
        UUID commande = commandePayee(prestation("Vidange rétractée, dossier planifié"), true);
        UUID dossier = ouvrirLeDossier(commande);

        UUID demande = executerEn(MARIE, "ROLE_MEMBRE",
                () -> retractations.demander(MARIE, commande, null).getReference());
        executerEn(ADMIN, "ROLE_ADMINISTRATEUR", () -> adminRetractations.valider(demande, ADMIN));

        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("REMBOURSEE");
        assertThat(statutDuDossier(dossier)).isEqualTo("ANNULEE");
    }

    @Test
    @DisplayName("dossier seulement planifié puis annulation par le garage : acceptée, le dossier tombe avec la commande")
    void dossierPlanifiePuisAnnulationParLeGarage() throws Exception {
        UUID commande = commandePayee(prestation("Vidange annulée, dossier planifié"), true);
        UUID dossier = ouvrirLeDossier(commande);
        var admin = user(ADMIN).roles("ADMINISTRATEUR");

        mvc.perform(get("/admin/commandes/{ref}", commande).with(admin).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("/admin/commandes/" + commande + "/annuler")));
        mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf())
                        .param("motif", "Pont élévateur hors service").locale(Locale.FRENCH))
                .andExpect(redirectedUrl("/admin/commandes/" + commande));

        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("REMBOURSEE");
        assertThat(statutDuDossier(dossier)).isEqualTo("ANNULEE");
    }

    @Test
    @DisplayName("dossier démarré : la commande est entamée, l'annulation par le garage est refusée et le dossier reste en cours")
    void dossierDemarrePuisRefus() throws Exception {
        UUID commande = commandePayee(prestation("Vidange commencée"), true);
        UUID dossier = ouvrirLeDossier(commande);
        executerEn(ADMIN, "ROLE_ADMINISTRATEUR", () -> dossiers.demarrer(dossier, true));
        var admin = user(ADMIN).roles("ADMINISTRATEUR");

        mvc.perform(get("/admin/commandes/{ref}", commande).with(admin).locale(Locale.FRENCH))
                .andExpect(content().string(Matchers.not(
                        containsString("/admin/commandes/" + commande + "/annuler"))))
                .andExpect(content().string(containsString("Des travaux de cette commande sont commencés ou terminés")));
        mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf())
                        .param("motif", "Pont élévateur hors service").locale(Locale.FRENCH))
                .andExpect(flash().attribute("erreur", containsString("commencés ou terminés")));

        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("PAYEE");
        assertThat(statutDuDossier(dossier)).isEqualTo("EN_COURS");
    }

    /** Premier créneau proposé au récapitulatif pour la Golf, avec ou sans la demande VI.53. */
    private String premierCreneauAuRecapitulatif(boolean renonciationVi53) {
        LocalDate jour = fuseau.jour(horloge.instant());
        for (int i = 0; i < 60; i++, jour = jour.plusDays(1)) {
            var creneaux = commandeService.creneauxAuRecapitulatif(MARIE, golf, jour, renonciationVi53);
            if (!creneaux.isEmpty()) {
                return creneaux.get(0).valeur();
            }
        }
        throw new AssertionError("Aucun créneau proposé au récapitulatif.");
    }

    /** Conclut le panier avec le créneau choisi pour la Golf, et rend la référence de la commande. */
    private UUID conclureAvecLeCreneau(boolean renonciationVi53, String creneau) throws Exception {
        String redirection = mvc.perform(post("/commande").with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("cgv", "true").param("renonciationVi53", String.valueOf(renonciationVi53))
                        .param("creneau-" + golf, creneau))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        return UUID.fromString(CommandesDeTest.reference(redirection, jdbc));
    }

    /** Paie la commande par la notification du prestataire, puis rend la redirection du retour du membre. */
    private String payer(UUID commande) throws Exception {
        String chezLePrestataire = jdbc.queryForObject("SELECT p.reference_mollie FROM paiement p JOIN commande c "
                + "ON c.id = p.commande_id WHERE c.reference = ?", String.class, commande);
        prestataireFictif.programmerStatut(chezLePrestataire, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement").with(csrf()).param("id", chezLePrestataire))
                .andExpect(status().isOk());
        return mvc.perform(get("/commande/{ref}/retour", commande).with(user(MARIE).roles("MEMBRE")))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
    }

    @Test
    @DisplayName("créneau choisi au récapitulatif : le rendez-vous se crée au paiement, sur ce créneau, une seule fois")
    void creneauChoisiReserveAuPaiement() throws Exception {
        panierService.ajouterService(MARIE, prestation("Vidange choisie au récapitulatif").getReference(), 1);
        String creneau = premierCreneauAuRecapitulatif(true);
        UUID commande = conclureAvecLeCreneau(true, creneau);
        assertThat(rendezVousQuiExecutent(commande)).isZero();

        assertThat(payer(commande)).isEqualTo("/mes-rendez-vous");
        assertThat(jdbc.queryForList("SELECT r.debut FROM rdv r JOIN rdv_service rs ON rs.rdv_id = r.id "
                + "JOIN ligne_panier l ON l.id = rs.ligne_panier_id JOIN commande c ON c.id = l.commande_id "
                + "WHERE c.reference = ?", Timestamp.class, commande))
                .singleElement().satisfies(debut -> assertThat(debut.toInstant()).isEqualTo(Instant.parse(creneau)));
        // Le retour après la notification du prestataire ne réserve pas une seconde fois.
        mvc.perform(get("/commande/{ref}/retour", commande).with(user(MARIE).roles("MEMBRE")));
        assertThat(rendezVousQuiExecutent(commande)).isEqualTo(1);
        assertThat(detail(commande)).doesNotContain("Choisir mon rendez-vous");
    }

    @Test
    @DisplayName("créneau pris avant le paiement : la prestation reste payée, le membre choisit une autre date ou se rétracte tant que rien n'est entamé")
    void creneauChoisiPrisAvantLePaiement() throws Exception {
        panierService.ajouterService(MARIE, prestation("Vidange au créneau perdu").getReference(), 1);
        String creneau = premierCreneauAuRecapitulatif(true);
        UUID commande = conclureAvecLeCreneau(true, creneau);
        Instant debut = Instant.parse(creneau);
        jdbc.update("INSERT INTO indisponibilite (poste_id, debut, fin, motif) VALUES (NULL, ?, ?, 'Créneau perdu')",
                Timestamp.from(debut), Timestamp.from(debut.plus(Duration.ofHours(3))));
        try {
            String retour = payer(commande);

            assertThat(retour).isEqualTo("/commandes/" + commande + "/rendez-vous");
            assertThat(rendezVousQuiExecutent(commande)).isZero();
            assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                    .isEqualTo("PAYEE");
            // Rien n'est entamé : la notification et le retour disent les deux choix, avec le
            // dernier jour de la rétractation.
            assertThat(notificationsSur(commande)).contains("CRENEAU_PRIS_AVEC_RETRACTATION " + jdbc.queryForObject(
                    "SELECT numero FROM commande WHERE reference = ?", String.class, commande));
            LocalDate dernierJour = DelaiRetractation.dernierJour(fuseau.jour(jdbc.queryForObject(
                    "SELECT date_commande FROM commande WHERE reference = ?", Timestamp.class, commande)
                    .toInstant()));
            String jusquAu = "jusqu'au " + dernierJour.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH))
                    + " inclus : rien n'ayant été exécuté, elle vous est remboursée en entier.";
            // Après le délai, l'annulation à la demande du client de l'article 6 des CGV.
            String apres = "Après cette date, ou si aucune date ne vous convient, écrivez au garage : il annule"
                    + " la commande et vous la rembourse en entier, tant qu'aucune prestation n'a été exécutée"
                    + " (conditions générales, article 6).";
            mvc.perform(get("/mes-notifications").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                    .andExpect(content().string(containsString(jusquAu.replace("'", "&#39;"))))
                    .andExpect(content().string(containsString(apres.replace("'", "&#39;"))));
            mvc.perform(get("/commande/{ref}/retour", commande).with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                    .andExpect(flash().attribute("erreur", containsString("le créneau choisi n'est plus disponible")))
                    .andExpect(flash().attribute("erreur", containsString(jusquAu + " " + apres)));

            // Pièces remises entre-temps : la commande est entamée, le retour ne propose plus
            // que la nouvelle date, comme la notification dans ce cas.
            jdbc.update("UPDATE commande SET date_remise = current_date WHERE reference = ?", commande);
            mvc.perform(get("/commande/{ref}/retour", commande).with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                    .andExpect(flash().attribute("erreur", "Votre paiement a bien été reçu, mais le créneau choisi n'est "
                            + "plus disponible. Choisissez une autre date, la prestation reste payée."));
        } finally {
            jdbc.update("DELETE FROM indisponibilite WHERE motif = 'Créneau perdu'");
        }
    }

    @Test
    @DisplayName("case VI.53 décochée après le choix : le créneau sort de la fenêtre, la commande n'est pas conclue")
    void creneauHorsDeLaFenetreSansLaDemande() throws Exception {
        panierService.ajouterService(MARIE, prestation("Vidange trop tôt").getReference(), 1);
        String tot = premierCreneauAuRecapitulatif(true);
        // Le premier jour avec la demande précède celui sans elle : sans la case, il est refusé.
        Assumptions.assumeTrue(!premierCreneauAuRecapitulatif(false).equals(tot));
        Integer avant = jdbc.queryForObject("SELECT count(*) FROM commande", Integer.class);

        mvc.perform(post("/commande").with(user(MARIE).roles("MEMBRE")).with(csrf()).locale(Locale.FRENCH)
                        .param("cgv", "true").param("creneau-" + golf, tot))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Sans la demande d")))
                .andExpect(content().string(containsString("le premier rendez-vous possible pour")));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commande", Integer.class)).isEqualTo(avant);
        jdbc.update("DELETE FROM ligne_panier WHERE panier_id IN (SELECT p.id FROM panier p JOIN utilisateur u "
                + "ON u.id = p.membre_id WHERE u.email = ?)", MARIE);
    }

    /** Premier créneau proposé à partir du premier jour de la commande. */
    private CreneauVue premierCreneau(UUID commande) {
        return premierCreneau(commande, MARIE, golf);
    }

    private CreneauVue premierCreneau(UUID commande, String email, UUID vehicule) {
        var vue = service.aPlanifier(commande, email);
        for (LocalDate jour = vue.premierJour(); !jour.isAfter(vue.dernierJour()); jour = jour.plusDays(1)) {
            List<CreneauVue> creneaux = service.creneaux(commande, email, jour, vehicule);
            if (!creneaux.isEmpty()) {
                return creneaux.get(0);
            }
        }
        throw new AssertionError("Aucun créneau proposé pour la commande " + commande);
    }

    private String detail(UUID commande) throws Exception {
        return detailEn(commande, Locale.FRENCH);
    }

    private String detailEn(UUID commande, Locale langue) throws Exception {
        return mvc.perform(get("/commandes/{ref}", commande).with(user(MARIE).roles("MEMBRE"))
                        .locale(langue))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private Integer rendezVousQuiExecutent(UUID commande) {
        return jdbc.queryForObject("""
                SELECT count(DISTINCT rs.rdv_id) FROM rdv_service rs
                JOIN ligne_panier lp ON lp.id = rs.ligne_panier_id
                JOIN commande c ON c.id = lp.commande_id
                WHERE c.reference = ?
                """, Integer.class, commande);
    }

    @Test
    @DisplayName("retour payé : le membre arrive sur le choix du créneau, « Mes rendez-vous » montre la commande à planifier, puis le rendez-vous à venir, puis passé une fois annulé (K24)")
    void retourPayeVersLeChoixDuCreneau() throws Exception {
        UUID commande = commandePayee(prestation("Vidange à planifier"), true);

        mvc.perform(get("/commande/{ref}/retour", commande).with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commandes/" + commande + "/rendez-vous"))
                .andExpect(flash().attribute("succes", containsString("Choisissez maintenant la date")));
        String numero = jdbc.queryForObject("SELECT numero FROM commande WHERE reference = ?", String.class, commande);
        mvc.perform(get("/mes-rendez-vous").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("À planifier")))
                .andExpect(content().string(containsString("Commande " + numero)))
                .andExpect(content().string(containsString("/commandes/" + commande + "/rendez-vous")));

        // Rendez-vous pris : plus rien à planifier, la section disparaît, et le rendez-vous est
        // à venir (K24).
        UUID rdv = planifier(commande);
        String page = mvc.perform(get("/mes-rendez-vous").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(content().string(Matchers.not(containsString("Commande " + numero + " :"))))
                .andReturn().getResponse().getContentAsString();
        assertThat(page.indexOf("/mes-rendez-vous/" + rdv)).isGreaterThan(page.indexOf("id=\"titre-a-venir\""));
        assertThat(page.indexOf("id=\"titre-a-venir\"")).isPositive();

        // Annulé : il passe dans les rendez-vous passés.
        mvc.perform(post("/mes-rendez-vous/{ref}/annuler", rdv).with(user(MARIE).roles("MEMBRE")).with(csrf()))
                .andExpect(status().is3xxRedirection());
        page = mvc.perform(get("/mes-rendez-vous").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andReturn().getResponse().getContentAsString();
        assertThat(page.indexOf("/mes-rendez-vous/" + rdv)).isGreaterThan(page.indexOf("id=\"titre-passes\""));
        assertThat(page.indexOf("id=\"titre-passes\"")).isPositive();
    }

    @Test
    @DisplayName("payée : la commande propose de choisir le rendez-vous, puis nomme celui qui est pris")
    void payerPuisPlanifier() throws Exception {
        UUID commande = commandePayee(prestation("Vidange planifiée"), true);
        assertThat(detail(commande)).contains("Choisir mon rendez-vous")
                .contains("Choisissez la date qui vous convient")
                .contains("/commandes/" + commande + "/rendez-vous");

        CreneauVue creneau = premierCreneau(commande);
        String redirection = mvc.perform(post("/commandes/{ref}/rendez-vous", commande)
                        .with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", creneau.valeur()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/mes-rendez-vous/*"))
                .andReturn().getResponse().getRedirectedUrl();

        assertThat(rendezVousQuiExecutent(commande)).isEqualTo(1);
        String page = detail(commande);
        assertThat(page).doesNotContain("Choisir mon rendez-vous");
        assertThat(page).contains(redirection);
        // Rien à repayer : la ligne du rendez-vous garde le prix payé.
        assertThat(jdbc.queryForObject("""
                SELECT rs.prix_unitaire_htva FROM rdv_service rs JOIN rdv r ON r.id = rs.rdv_id
                WHERE r.reference = ?
                """, BigDecimal.class, UUID.fromString(redirection.replace("/mes-rendez-vous/", ""))))
                .isEqualByComparingTo("49.00");
    }

    @Test
    @DisplayName("rendez-vous annulé : les prestations redeviennent à planifier")
    void annulationRendAPlanifier() throws Exception {
        UUID commande = commandePayee(prestation("Géométrie replanifiée"), true);
        String redirection = mvc.perform(post("/commandes/{ref}/rendez-vous", commande)
                        .with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", premierCreneau(commande).valeur()))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();

        mvc.perform(post(redirection + "/annuler").with(user(MARIE).roles("MEMBRE")).with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(detail(commande)).contains("Choisir mon rendez-vous");
    }

    @Test
    @DisplayName("sans demande expresse VI.53 : aucun jour avant la fin du délai de rétractation")
    void sansRenonciationApresLeDelai() throws Exception {
        UUID commande = commandePayee(prestation("Freins après délai"), false);
        LocalDate conclusion = fuseau.jour(jdbc.queryForObject(
                "SELECT date_commande FROM commande WHERE reference = ?", Timestamp.class, commande)
                .toInstant());
        LocalDate permis = DelaiRetractation.dernierJour(conclusion).plusDays(1);

        assertThat(service.aPlanifier(commande, MARIE).premierJour()).isAfterOrEqualTo(permis);
        assertThat(service.creneaux(commande, MARIE, permis.minusDays(1), golf)).isEmpty();
    }

    @Test
    @DisplayName("créneau avant le premier jour envoyé à la main : refusé, aucun rendez-vous")
    void creneauTropTotRefuse() throws Exception {
        UUID commande = commandePayee(prestation("Embrayage trop tôt"), false);
        LocalDate veille = service.aPlanifier(commande, MARIE).premierJour().minusDays(1);

        mvc.perform(post("/commandes/{ref}/rendez-vous", commande)
                        .with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("vehicule", golf.toString())
                        .param("debut", veille.atTime(9, 0).atZone(fuseau.zone()).toInstant().toString())
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("plus disponible")));

        assertThat(rendezVousQuiExecutent(commande)).isZero();
    }

    @Test
    @DisplayName("commande d'un autre membre : 404 sur l'écran comme sur l'envoi")
    void commandeDAutrui() throws Exception {
        UUID commande = commandePayee(prestation("Pneus d'autrui"), true);

        mvc.perform(get("/commandes/{ref}/rendez-vous", commande).with(user(JEAN).roles("MEMBRE")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/commandes/{ref}/rendez-vous", commande).with(user(JEAN).roles("MEMBRE")).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", "2026-12-21T08:00:00Z"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("tout est planifié : l'écran renvoie au détail, sans bouton")
    void rienAPlanifier() throws Exception {
        UUID commande = commandePayee(prestation("Contrôle planifié"), true);
        mvc.perform(post("/commandes/{ref}/rendez-vous", commande)
                        .with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", premierCreneau(commande).valeur()))
                .andExpect(status().is3xxRedirection());

        mvc.perform(get("/commandes/{ref}/rendez-vous", commande).with(user(MARIE).roles("MEMBRE")))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/commandes/*"));
        assertThat(detail(commande)).doesNotContain("Choisir mon rendez-vous");
    }

    @Test
    @DisplayName("rétractation acceptée après planification : le rendez-vous à venir est annulé, motif dans la langue du membre")
    void retractationAnnuleLeRendezVous() throws Exception {
        UUID commande = commandePayee(prestation("Pneus rétractés"), true);
        String redirection = mvc.perform(post("/commandes/{ref}/rendez-vous", commande)
                        .with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", premierCreneau(commande).valeur()))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        UUID rdv = UUID.fromString(redirection.replace("/mes-rendez-vous/", ""));

        UUID demande = executerEn(MARIE, "ROLE_MEMBRE",
                () -> retractations.demander(MARIE, commande, null).getReference());
        executerEn("admin@autoservplus.be", "ROLE_ADMINISTRATEUR",
                () -> adminRetractations.valider(demande, "admin@autoservplus.be"));

        assertThat(jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, rdv))
                .isEqualTo("ANNULE");
        assertThat(jdbc.queryForObject("SELECT motif_refus FROM rdv WHERE reference = ?", String.class, rdv))
                .contains("Rétractation de la commande");
        assertThat(detail(commande)).doesNotContain("Choisir mon rendez-vous");
        // Chaque notification nomme ce qui s'est passé : la rétractation du membre, jamais « le
        // garage a annulé », et mène à son objet.
        String numero = jdbc.queryForObject("SELECT numero FROM commande WHERE reference = ?", String.class, commande);
        assertThat(notificationsSur(commande)).containsExactly("COMMANDE_PAYEE " + numero, "RETRACTATION_ACCEPTEE " + numero);
        assertThat(notificationsSur(rdv)).last().asString().startsWith("RDV_ANNULE_PAR_RETRACTATION ");
    }

    /** Type et première valeur des notifications de Marie qui mènent à cet objet, de la plus ancienne à la plus récente. */
    private List<String> notificationsSur(UUID objet) {
        return jdbc.queryForList("""
                SELECT n.type || ' ' || n.corps FROM notification n JOIN utilisateur u ON u.id = n.membre_id
                WHERE u.email = ? AND n.cible_reference = ? ORDER BY n.id
                """, String.class, MARIE, objet);
    }

    /** Planifie au premier créneau et rend la référence du rendez-vous. */
    private UUID planifier(UUID commande) throws Exception {
        String redirection = mvc.perform(post("/commandes/{ref}/rendez-vous", commande)
                        .with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", premierCreneau(commande).valeur()))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        return UUID.fromString(redirection.replace("/mes-rendez-vous/", ""));
    }

    @Test
    @DisplayName("prestation retirée du catalogue après l'achat : planifiable au prix payé, marquée payée en ligne")
    void prestationRetireeAuPrixPaye() throws Exception {
        Prestation alignement = prestation("Alignement retiré");
        UUID commande = commandePayee(alignement, true);
        transactions.executeWithoutResult(statut -> {
            Prestation relue = prestations.findByReference(alignement.getReference()).orElseThrow();
            relue.desactiver();
            prestations.save(relue);
        });
        jdbc.update("UPDATE service SET prix_htva = 99.00 WHERE reference = ?", alignement.getReference());

        UUID rdv = planifier(commande);

        assertThat(jdbc.queryForObject("""
                SELECT rs.prix_unitaire_htva FROM rdv_service rs JOIN rdv r ON r.id = rs.rdv_id
                WHERE r.reference = ?
                """, BigDecimal.class, rdv)).isEqualByComparingTo("49.00");
        mvc.perform(get("/mes-rendez-vous/{ref}", rdv).with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("payée en ligne")));
    }

    @Test
    @DisplayName("rendez-vous annulé par le garage : les prestations redeviennent à planifier")
    void annulationParLeGarage() throws Exception {
        UUID commande = commandePayee(prestation("Climatisation annulée"), true);
        UUID rdv = planifier(commande);

        executerEn("admin@autoservplus.be", "ROLE_ADMINISTRATEUR",
                () -> adminRdv.annulerParLeGarage(rdv, "Pont en panne"));

        assertThat(detail(commande)).contains("Choisir mon rendez-vous");
    }

    /**
     * Pose le statut « absent » comme le fait le garage au back-office. En SQL : le domaine ne
     * marque absent qu'un rendez-vous dont l'heure est passée, et ceux de ces tests sont à venir.
     */
    private void marquerAbsent(UUID rdv) {
        assertThat(jdbc.update("UPDATE rdv SET statut = 'ABSENT' WHERE reference = ?", rdv)).isEqualTo(1);
        // L'événement que publie le marquage au back-office : notification et courriel en partent.
        transactions.executeWithoutResult(statut -> evenements.publishEvent(new RdvStatutModifieEvent(rdv)));
    }

    /** Type et argument de la dernière notification du membre. */
    private Map<String, Object> derniereNotification(String email) {
        return jdbc.queryForMap("""
                SELECT n.type, n.corps FROM notification n JOIN utilisateur u ON u.id = n.membre_id
                WHERE u.email = ? ORDER BY n.id DESC LIMIT 1
                """, email);
    }

    private UUID planifier(UUID commande, String email, UUID vehicule) throws Exception {
        String redirection = mvc.perform(post("/commandes/{ref}/rendez-vous", commande)
                        .with(user(email).roles("MEMBRE")).with(csrf())
                        .param("vehicule", vehicule.toString())
                        .param("debut", premierCreneau(commande, email, vehicule).valeur()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/mes-rendez-vous/*"))
                .andReturn().getResponse().getRedirectedUrl();
        return UUID.fromString(redirection.replace("/mes-rendez-vous/", ""));
    }

    @Test
    @DisplayName("rendez-vous manqué : la prestation payée redevient à planifier, le compte reste non supprimable")
    void absenceRendAPlanifier() throws Exception {
        UUID commande = commandePayee(prestation("Vidange manquée une fois"), true);
        marquerAbsent(planifier(commande));

        // La page dit l'absence, nomme le véhicule, laisse choisir une date et rappelle la
        // rétractation : le délai court et rien de la commande n'est exécuté ni remis.
        String apresUneAbsence = detail(commande);
        assertThat(apresUneAbsence).contains("Choisir mon rendez-vous")
                .contains("Le garage a noté votre absence à un rendez-vous pour Volkswagen Golf")
                .contains("Vous pouvez aussi vous rétracter de cette commande")
                .contains("/mes-messages/nouveau");
        // Le message de l'absence se lit avant le bouton, et il invite seul à choisir une date.
        assertThat(apresUneAbsence.indexOf("Le garage a noté votre absence"))
                .isLessThan(apresUneAbsence.indexOf("Choisir mon rendez-vous"));
        assertThat(apresUneAbsence).doesNotContain("Choisissez la date qui vous convient");
        assertThat(derniereNotification(MARIE)).containsEntry("type", "ABSENCE_A_REPLANIFIER")
                .extractingByKey("corps").asString().contains("RDV-", "Volkswagen Golf");
        assertThat(service.aPlanifier(commande, MARIE).groupes()).singleElement().satisfies(groupe -> {
            assertThat(groupe.absences()).isEqualTo(1);
            assertThat(groupe.choixEnLigne()).isTrue();
        });
        // L'absence n'a rien exécuté ni rien remboursé : la garde de la suppression tient.
        mvc.perform(get("/supprimer-mon-compte").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("/commandes/" + commande)));

        UUID second = planifier(commande);
        assertThat(rendezVousQuiExecutent(commande)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, second))
                .isIn("EN_ATTENTE", "CONFIRME");
        assertThat(detail(commande)).doesNotContain("Choisir mon rendez-vous");
    }

    @Test
    @DisplayName("deuxième absence sur le véhicule : plus de date en ligne pour le membre, le garage fixe encore le rendez-vous")
    void deuxiemeAbsenceFinDuChoixEnLigne() throws Exception {
        UUID commande = commandePayee(prestation("Vidange manquée deux fois"), true);
        marquerAbsent(planifier(commande));
        String creneau = premierCreneau(commande).valeur();
        marquerAbsent(planifier(commande));

        // Rien n'est exécuté ni remis : le garage peut encore annuler et rembourser, les textes le disent.
        String numero = jdbc.queryForObject("SELECT numero FROM commande WHERE reference = ?", String.class, commande);
        // Le choix en ligne est fermé : plus de bouton, et plus d'invitation à choisir une date.
        assertThat(detail(commande)).doesNotContain("Choisir mon rendez-vous")
                .doesNotContain("Choisissez la date qui vous convient")
                .contains("Les prestations payées de cette commande attendent leur rendez-vous.")
                .contains("Deux rendez-vous ont été manqués pour Volkswagen Golf")
                .contains("remboursera la commande");
        assertThat(derniereNotification(MARIE)).containsEntry("type", "ABSENCE_DATE_AVEC_LE_GARAGE")
                .extractingByKey("corps").asString().contains(numero, "Volkswagen Golf");
        var vue = service.aPlanifier(commande, MARIE);
        assertThat(vue.groupes()).singleElement().satisfies(groupe -> {
            assertThat(groupe.absences()).isEqualTo(2);
            assertThat(groupe.choixEnLigne()).isFalse();
        });
        for (LocalDate jour = vue.premierJour(); !jour.isAfter(vue.premierJour().plusDays(14)); jour = jour.plusDays(1)) {
            assertThat(service.creneaux(commande, MARIE, jour, golf)).as("créneaux du %s", jour).isEmpty();
        }
        // Une date envoyée à la main est refusée : aucun troisième rendez-vous.
        mvc.perform(post("/commandes/{ref}/rendez-vous", commande).with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", creneau))
                .andExpect(status().is3xxRedirection());
        assertThat(rendezVousQuiExecutent(commande)).isEqualTo(2);

        // Le garage, lui, fixe encore le rendez-vous.
        var admin = user("admin@autoservplus.be").roles("ADMINISTRATEUR");
        List<CreneauVue> duGarage = List.of();
        for (LocalDate jour = vue.premierJour(); duGarage.isEmpty() && !jour.isAfter(vue.dernierJour());
             jour = jour.plusDays(1)) {
            LocalDate essai = jour;
            duGarage = executerEn("admin@autoservplus.be", "ROLE_ADMINISTRATEUR",
                    () -> service.creneauxParLeGarage(commande, essai, golf));
        }
        assertThat(duGarage).as("créneaux proposés au garage").isNotEmpty();
        mvc.perform(post("/admin/commandes-a-planifier/{ref}/rendez-vous", commande).with(admin).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", duGarage.get(0).valeur()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/admin/rendez-vous/*"));
        assertThat(rendezVousQuiExecutent(commande)).isEqualTo(3);
    }

    @Test
    @DisplayName("deuxième absence sur une commande entamée : ni remboursement ni rétractation dans les textes")
    void deuxiemeAbsenceSansRemboursement() throws Exception {
        UUID commande = commandePayee(prestation("Vidange d'une commande entamée"), true);
        marquerAbsent(planifier(commande));
        // Une pièce de la commande a été remise : elle ne s'annule plus en entier.
        jdbc.update("UPDATE commande SET date_remise = CURRENT_DATE WHERE reference = ?", commande);
        assertThat(detail(commande)).contains("Le garage a noté votre absence à un rendez-vous")
                .doesNotContain("Vous pouvez aussi vous rétracter");

        marquerAbsent(planifier(commande));

        assertThat(detail(commande)).doesNotContain("Choisir mon rendez-vous")
                .contains("qui fixera le rendez-vous avec vous")
                .doesNotContain("remboursera", "Vous pouvez aussi vous rétracter");
        assertThat(derniereNotification(MARIE))
                .containsEntry("type", "ABSENCE_DATE_SANS_REMBOURSEMENT");
        assertThat(service.absencePayee(jdbc.queryForObject("""
                SELECT r.reference FROM rdv r JOIN rdv_service rs ON rs.rdv_id = r.id
                JOIN ligne_panier lp ON lp.id = rs.ligne_panier_id JOIN commande c ON c.id = lp.commande_id
                WHERE c.reference = ? ORDER BY r.id DESC LIMIT 1
                """, UUID.class, commande))).get().satisfies(absence -> {
            assertThat(absence.absences()).isEqualTo(2);
            assertThat(absence.remboursementPossible()).isFalse();
            assertThat(absence.retractationJusquAu()).isNull();
        });
    }

    @Test
    @DisplayName("le garage annule une commande payée : remboursée, note de crédit, rendez-vous annulé, compte de nouveau supprimable")
    void annulationDeLaCommandeParLeGarage() throws Exception {
        UUID commande = commandePayee(prestation("Vidange annulée par le garage"), true);
        UUID rdv = planifier(commande);
        var admin = user("admin@autoservplus.be").roles("ADMINISTRATEUR");

        // La page prévient que le motif part chez le client, et l'exige.
        assertThat(mvc.perform(get("/admin/commandes/{ref}/annuler", commande).with(admin).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .contains("Le motif est envoyé au client tel que vous");
        mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf()).param("motif", " ")
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Indiquez le motif")));
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("PAYEE");

        mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf())
                        .param("motif", "Pont élévateur hors service").locale(Locale.FRENCH))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/commandes/" + commande));

        assertThat(jdbc.queryForMap("SELECT statut, motif_annulation FROM commande WHERE reference = ?", commande))
                .containsEntry("statut", "REMBOURSEE").containsEntry("motif_annulation", "EXCEPTION_ADMIN");
        assertThat(jdbc.queryForMap("""
                SELECT d.origine, d.statut, d.motif_decision, a.motif FROM demande_annulation d
                JOIN commande c ON c.id = d.commande_id JOIN avoir a ON a.id = d.avoir_id
                WHERE c.reference = ?
                """, commande))
                .containsEntry("origine", "GARAGE").containsEntry("statut", "VALIDEE")
                .containsEntry("motif_decision", "Pont élévateur hors service")
                .containsEntry("motif", "ANNULATION_GARAGE");
        assertThat(jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, rdv))
                .isEqualTo("ANNULE");
        // La page du membre dit qui a annulé, quand et pourquoi, dans sa langue. Le motif reste
        // tel que le garage l'a écrit.
        String jour = fuseau.jour(jdbc.queryForObject("""
                SELECT d.decide_le FROM demande_annulation d JOIN commande c ON c.id = d.commande_id
                WHERE c.reference = ?
                """, Timestamp.class, commande).toInstant())
                .format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH));
        assertThat(detail(commande))
                .contains("Le garage a annulé cette commande le " + jour + ". Motif : Pont élévateur hors service")
                .contains("a été demandé sur le moyen de paiement utilisé");
        assertThat(detailEn(commande, Locale.forLanguageTag("nl")))
                .contains("De garage heeft deze bestelling op ")
                .contains("geannuleerd. Reden: Pont élévateur hors service")
                .contains("is aangevraagd via het betaalmiddel dat u gebruikte");
        assertThat(detailEn(commande, Locale.ENGLISH))
                .contains("The garage cancelled this order on ")
                .contains("Reason: Pont élévateur hors service")
                .contains("has been requested to the payment method you used")
                .contains("your bank&#39;s usual processing time");
        // Remboursée, la prestation ne retient plus le compte.
        mvc.perform(get("/supprimer-mon-compte").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(content().string(Matchers.not(containsString("/commandes/" + commande))));
        // Un second envoi, après le premier, n'a plus rien à annuler : toujours une seule note
        // de crédit et un seul remboursement.
        mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf())
                        .param("motif", "Encore").locale(Locale.FRENCH))
                .andExpect(flash().attribute("erreur", "Seule une commande payée peut être annulée et remboursée."));
        assertThat(annulationsDe(commande)).containsExactly(1, 1, 1);
    }

    /** Notes de crédit, annulations enregistrées et paiements remboursés de la commande. */
    private List<Integer> annulationsDe(UUID commande) {
        return List.of(
                jdbc.queryForObject("""
                        SELECT count(*) FROM avoir a JOIN facture f ON f.id = a.facture_id
                        JOIN commande c ON c.id = f.commande_id WHERE c.reference = ?
                        """, Integer.class, commande),
                jdbc.queryForObject("""
                        SELECT count(*) FROM demande_annulation d JOIN commande c ON c.id = d.commande_id
                        WHERE c.reference = ?
                        """, Integer.class, commande),
                jdbc.queryForObject("""
                        SELECT count(*) FROM paiement p JOIN commande c ON c.id = p.commande_id
                        WHERE c.reference = ? AND p.reference_remboursement IS NOT NULL
                        """, Integer.class, commande));
    }

    @Test
    @DisplayName("deux annulations simultanées de la même commande : une seule aboutit, un seul remboursement, une seule note de crédit")
    void annulationsSimultanees() throws Exception {
        UUID commande = commandePayee(prestation("Vidange annulée deux fois"), true);
        var depart = new CountDownLatch(1);
        var executeur = Executors.newFixedThreadPool(2);
        try {
            Callable<String> envoi = () -> {
                depart.await();
                try {
                    executerEn("admin@autoservplus.be", "ROLE_ADMINISTRATEUR", () -> adminRetractations
                            .annulerParLeGarage(commande, "Pont élévateur hors service", "admin@autoservplus.be"));
                    return "faite";
                } catch (RuntimeException e) {
                    return e.getClass().getSimpleName();
                }
            };
            var premier = executeur.submit(envoi);
            var second = executeur.submit(envoi);
            depart.countDown();

            assertThat(List.of(premier.get(), second.get())).containsExactlyInAnyOrder("faite", "RefusTraduit");
        } finally {
            executeur.shutdownNow();
        }
        assertThat(annulationsDe(commande)).containsExactly(1, 1, 1);
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("REMBOURSEE");
    }

    @Test
    @DisplayName("commande entamée : l'annulation par le garage est refusée, le refus dit qu'il peut fixer le rendez-vous")
    void annulationRefuseeSiEntamee() throws Exception {
        UUID commande = commandePayee(prestation("Vidange d'une commande remise"), true);
        jdbc.update("UPDATE commande SET date_remise = CURRENT_DATE WHERE reference = ?", commande);
        var admin = user("admin@autoservplus.be").roles("ADMINISTRATEUR");

        for (var requete : List.of(get("/admin/commandes/{ref}/annuler", commande),
                post("/admin/commandes/{ref}/annuler", commande).with(csrf()).param("motif", "Erreur"))) {
            mvc.perform(requete.with(admin).locale(Locale.FRENCH))
                    .andExpect(redirectedUrl("/admin/commandes/" + commande))
                    .andExpect(flash().attribute("erreur", containsString(
                            "Vous pouvez fixer vous-même le rendez-vous des prestations restantes.")));
        }
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("PAYEE");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM demande_annulation d JOIN commande c ON c.id = d.commande_id WHERE c.reference = ?
                """, Integer.class, commande)).isZero();
    }

    @Test
    @DisplayName("remboursement refusé par Mollie : l'écran dit où lire la raison et le virement, rien n'est annulé")
    void remboursementRefuseParMollie() throws Exception {
        UUID commande = commandePayee(prestation("Vidange au remboursement refusé par Mollie"), true);
        var admin = user("admin@autoservplus.be").roles("ADMINISTRATEUR");
        String chezLePrestataire = jdbc.queryForObject("""
                SELECT p.reference_mollie FROM paiement p JOIN commande c ON c.id = p.commande_id WHERE c.reference = ?
                """, String.class, commande);

        prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, true);
        try {
            mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf())
                            .param("motif", "Pont élévateur hors service").locale(Locale.FRENCH))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Mollie a refusé de rembourser ce paiement.")))
                    .andExpect(content().string(containsString("remboursez le client par virement")))
                    .andExpect(content().string(containsString(">Pont élévateur hors service</textarea>")));
        } finally {
            prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, false);
        }
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("PAYEE");
        assertThat(annulationsDe(commande)).containsExactly(0, 0, 0);
    }

    @Test
    @DisplayName("refus de Mollie puis virement noté : commande annulée, note de crédit qui dit le virement, courriel qui le dit (V1003)")
    void virementApresRefusDeMollie() throws Exception {
        UUID commande = commandePayee(prestation("Vidange remboursée par virement"), true);
        var admin = user("admin@autoservplus.be").roles("ADMINISTRATEUR");
        String chezLePrestataire = jdbc.queryForObject("""
                SELECT p.reference_mollie FROM paiement p JOIN commande c ON c.id = p.commande_id WHERE c.reference = ?
                """, String.class, commande);
        LocalDate jour = LocalDate.ofInstant(horloge.instant(), BRUXELLES);
        String aujourdhui = jour.toString();
        String hier = jour.minusDays(1).toString();

        // Avant tout refus, le virement n'est ni proposé ni accepté.
        mvc.perform(get("/admin/commandes/{ref}/annuler", commande).with(admin).locale(Locale.FRENCH))
                .andExpect(content().string(not(containsString("/annuler/virement"))));
        mvc.perform(post("/admin/commandes/{ref}/annuler/virement", commande).with(admin).with(csrf())
                        .param("motif", "Pont élévateur hors service").param("date", aujourdhui)
                        .param("reference", "VIR-2026-0042").param("accord", "true").param("dateAccord", hier)
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("seulement après un refus ou un échec du remboursement chez Mollie")));
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("PAYEE");

        prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, true);
        try {
            mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf())
                            .param("motif", "Pont élévateur hors service").locale(Locale.FRENCH))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("puis notez-le ci-dessous.")))
                    .andExpect(content().string(containsString("/admin/commandes/" + commande + "/annuler/virement")));
            assertThat(jdbc.queryForObject("SELECT echec_remboursement_le IS NOT NULL FROM paiement WHERE reference_mollie = ?",
                    Boolean.class, chezLePrestataire)).as("refus noté").isTrue();

            // Sans l'accord exprès du client, rien n'est fait, et la page le dit.
            mvc.perform(post("/admin/commandes/{ref}/annuler/virement", commande).with(admin).with(csrf())
                            .param("motif", "Pont élévateur hors service").param("date", aujourdhui)
                            .param("reference", "VIR-2026-0042").param("dateAccord", hier).locale(Locale.FRENCH))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Cochez l&#39;accord exprès du client")));
            assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                    .isEqualTo("PAYEE");

            mvc.perform(post("/admin/commandes/{ref}/annuler/virement", commande).with(admin).with(csrf())
                            .param("motif", "Pont élévateur hors service").param("date", aujourdhui)
                            .param("reference", "VIR-2026-0042").param("accord", "true").param("dateAccord", hier)
                            .locale(Locale.FRENCH))
                    .andExpect(redirectedUrl("/admin/commandes/" + commande))
                    .andExpect(flash().attribute("message", containsString("remboursée par virement")));
        } finally {
            prestataireFictif.programmerRefusDuRemboursement(chezLePrestataire, false);
        }

        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("REMBOURSEE");
        assertThat(jdbc.queryForMap("""
                SELECT statut, mode_remboursement, reference_virement, reference_remboursement FROM paiement
                 WHERE reference_mollie = ?""", chezLePrestataire))
                .containsEntry("statut", "REMBOURSE").containsEntry("mode_remboursement", "VIREMENT")
                .containsEntry("reference_virement", "VIR-2026-0042").containsEntry("reference_remboursement", null);
        assertThat(jdbc.queryForMap("""
                SELECT a.mode_remboursement, a.virement_le FROM avoir a JOIN facture f ON f.id = a.facture_id
                JOIN commande c ON c.id = f.commande_id WHERE c.reference = ?""", commande))
                .containsEntry("mode_remboursement", "VIREMENT")
                .containsEntry("virement_le", Date.valueOf(jour));
        // La note de crédit émise est figée, mode de remboursement compris.
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE avoir SET mode_remboursement = 'PRESTATAIRE' WHERE facture_id =
                (SELECT f.id FROM facture f JOIN commande c ON c.id = f.commande_id WHERE c.reference = ?)""", commande))
                .isInstanceOf(DataAccessException.class);

        ArgumentCaptor<Courriel> remis = ArgumentCaptor.forClass(Courriel.class);
        verify(transport, atLeast(1)).transmettre(remis.capture());
        assertThat(remis.getAllValues()).filteredOn(c -> "commande-annulee-garage".equals(c.type())
                        && MARIE.equals(c.adresse()))
                .last().extracting(Courriel::corps).asString()
                .contains("par virement bancaire").contains("sans frais pour vous");
        // La page du client dit le virement, et plus le moyen de paiement utilisé.
        mvc.perform(get("/commandes/{ref}", commande).with(user(MARIE)).locale(Locale.FRENCH))
                .andExpect(content().string(containsString("par virement bancaire le")))
                .andExpect(content().string(not(containsString("demandé sur le moyen de paiement utilisé"))));
    }

    @Test
    @DisplayName("remboursement refusé par le prestataire : rien n'est annulé, le garage garde son motif et recommence")
    void remboursementRefuseParLePrestataire() throws Exception {
        UUID commande = commandePayee(prestation("Vidange au remboursement refusé"), true);
        UUID rdv = planifier(commande);
        var admin = user("admin@autoservplus.be").roles("ADMINISTRATEUR");
        String chezLePrestataire = jdbc.queryForObject("""
                SELECT p.reference_mollie FROM paiement p JOIN commande c ON c.id = p.commande_id WHERE c.reference = ?
                """, String.class, commande);
        String statutDuRdv = jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, rdv);
        List<String> courrielsAvant = courrielsA(MARIE);
        Integer notificationsAvant = notificationsDe(MARIE);

        prestataireFictif.programmerPanne(chezLePrestataire, true);
        mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf())
                        .param("motif", "Pont élévateur hors service").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("message-erreur")))
                .andExpect(content().string(containsString("été annulé ni remboursé, réessayez dans un instant.")))
                .andExpect(content().string(containsString(">Pont élévateur hors service</textarea>")));

        // Le remboursement est le dernier appel de la transaction : son refus défait tout le reste.
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("PAYEE");
        assertThat(annulationsDe(commande)).containsExactly(0, 0, 0);
        assertThat(jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, rdv))
                .isEqualTo(statutDuRdv);
        assertThat(courrielsA(MARIE)).isEqualTo(courrielsAvant);
        assertThat(notificationsDe(MARIE)).isEqualTo(notificationsAvant);

        // Le prestataire de nouveau joignable, le même envoi aboutit.
        prestataireFictif.programmerPanne(chezLePrestataire, false);
        mvc.perform(post("/admin/commandes/{ref}/annuler", commande).with(admin).with(csrf())
                        .param("motif", "Pont élévateur hors service").locale(Locale.FRENCH))
                .andExpect(redirectedUrl("/admin/commandes/" + commande))
                .andExpect(flash().attributeExists("message"));
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("REMBOURSEE");
        assertThat(annulationsDe(commande)).containsExactly(1, 1, 1);
        assertThat(jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, rdv))
                .isEqualTo("ANNULE");
        List<String> courrielsApres = courrielsA(MARIE);
        assertThat(courrielsApres.subList(courrielsAvant.size(), courrielsApres.size()))
                .containsExactly("commande-annulee-garage");
        // La notification dit ce que disent le courriel et la page : le garage a annulé, le
        // motif, la note de crédit. Le rendez-vous annulé avec elle le dit aussi.
        String numero = jdbc.queryForObject("SELECT numero FROM commande WHERE reference = ?", String.class, commande);
        assertThat(jdbc.queryForObject("""
                SELECT n.type || ' ' || n.corps || ' ' || n.valeur_2 FROM notification n
                JOIN utilisateur u ON u.id = n.membre_id WHERE u.email = ? AND n.cible_reference = ?
                AND n.type = 'COMMANDE_ANNULEE_PAR_LE_GARAGE'
                """, String.class, MARIE, commande))
                .isEqualTo("COMMANDE_ANNULEE_PAR_LE_GARAGE " + numero + " Pont élévateur hors service");
        assertThat(notificationsSur(rdv)).last().asString().startsWith("RDV_ANNULE_AVEC_LA_COMMANDE ");
    }

    /** Types des courriels remis au transport pour cette adresse, dans l'ordre des envois. */
    private List<String> courrielsA(String adresse) {
        ArgumentCaptor<Courriel> remis = ArgumentCaptor.forClass(Courriel.class);
        verify(transport, atLeast(0)).transmettre(remis.capture());
        return remis.getAllValues().stream().filter(courriel -> adresse.equals(courriel.adresse()))
                .map(Courriel::type).toList();
    }

    private Integer notificationsDe(String email) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN utilisateur u ON u.id = n.membre_id WHERE u.email = ?
                """, Integer.class, email);
    }

    @Test
    @DisplayName("deux véhicules, une absence chacun : le choix en ligne reste ouvert, il se ferme par véhicule")
    void absencesCompteesParVehicule() throws Exception {
        String paul = "paul.absent.%d@exemple.be".formatted(COMPTEUR.getAndIncrement());
        List<UUID> parc = transactions.execute(statut -> {
            Utilisateur membre = utilisateurs.save(MembresDeTest.membre(paul, "$2a$12$h", "Durand", "Paul"));
            return List.of(
                    vehicules.save(new Vehicule(membre, "4-PLA-%03d".formatted(COMPTEUR.getAndIncrement()),
                            "Renault", "Clio", Motorisation.ESSENCE)).getReference(),
                    vehicules.save(new Vehicule(membre, "4-PLA-%03d".formatted(COMPTEUR.getAndIncrement()),
                            "Volkswagen", "Polo", Motorisation.DIESEL)).getReference());
        });
        UUID clio = parc.get(0);
        UUID polo = parc.get(1);
        Prestation vidange = prestation("Vidange de deux véhicules manquée");
        panierService.ajouterService(paul, vidange.getReference(), 1);
        choisirVehicule(paul, lignesDuPanier(paul).get(0), clio);
        executerEn(paul, "ROLE_MEMBRE", () -> panierService.ajouterService(paul, vidange.getReference(), 1));
        choisirVehicule(paul, lignesDuPanier(paul).get(1), polo);
        UUID commande = conclureEtPayer(paul, true);

        marquerAbsent(planifier(commande, paul, clio));
        marquerAbsent(planifier(commande, paul, polo));

        // Deux absences sur la commande, une par véhicule : rien n'est fermé.
        assertThat(service.aPlanifier(commande, paul).groupes())
                .extracting(RendezVousCommandeService.GroupeAPlanifier::vehicule,
                        RendezVousCommandeService.GroupeAPlanifier::absences,
                        RendezVousCommandeService.GroupeAPlanifier::choixEnLigne)
                .containsExactly(tuple(clio, 1, true), tuple(polo, 1, true));

        marquerAbsent(planifier(commande, paul, clio));

        assertThat(service.aPlanifier(commande, paul).groupes())
                .extracting(RendezVousCommandeService.GroupeAPlanifier::vehicule,
                        RendezVousCommandeService.GroupeAPlanifier::choixEnLigne)
                .containsExactly(tuple(clio, false), tuple(polo, true));
        planifier(commande, paul, polo);
    }

    @Test
    @DisplayName("prestation payée non exécutée : la page de suppression du compte nomme la commande")
    void suppressionDuCompteBloquee() throws Exception {
        UUID commande = commandePayee(prestation("Distribution à exécuter"), true);
        String numero = jdbc.queryForObject("SELECT numero FROM commande WHERE reference = ?", String.class, commande);

        mvc.perform(get("/supprimer-mon-compte").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ne peut pas être supprimé")))
                .andExpect(content().string(containsString("/commandes/" + commande)))
                .andExpect(content().string(containsString(numero)));
    }

    @Test
    @DisplayName("récapitulatif d'une prestation : à partir du lendemain de la rétractation, au plus tard après le délai d'engagement")
    void recapitulatifADeuxBornes() throws Exception {
        panierService.ajouterService(MARIE, prestation("Freins annoncés").getReference(), 1);
        LocalDate aujourdhui = fuseau.jour(horloge.instant());
        DateTimeFormatter format =
                DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);
        int engagement = jdbc.queryForObject("SELECT delai_engagement_jours FROM parametre_atelier", Integer.class);

        String page = mvc.perform(get("/commande").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        // Le premier jour annoncé est le premier de la liste des jours : le lendemain du délai,
        // ou plus tard s'il est fermé ou complet.
        LocalDate premierJour = executerEn(MARIE, "ROLE_MEMBRE",
                () -> commandeService.premierJourAuRecapitulatif(MARIE, false)).orElseThrow();
        assertThat(premierJour).isAfterOrEqualTo(DelaiRetractation.dernierJour(aujourdhui).plusDays(1));
        assertThat(page).contains("Exécution des prestations")
                .contains("à partir du <span id=\"recap-a-partir-du\">" + premierJour.format(format))
                .contains(aujourdhui.plusDays(engagement).format(format));
        mvc.perform(post("/panier/vider").with(user(MARIE).roles("MEMBRE")).with(csrf()));
    }

    /** Action de service sous une identité posée à la main, dans sa transaction. */
    private <T> T executerEn(String email, String role, Supplier<T> action) {
        SecurityContext precedent = SecurityContextHolder.getContext();
        SecurityContext contexte = SecurityContextHolder.createEmptyContext();
        List<SimpleGrantedAuthority> roles = List.of(new SimpleGrantedAuthority(role));
        contexte.setAuthentication(new UsernamePasswordAuthenticationToken(
                new User(email, "n/a", roles), "n/a", roles));
        SecurityContextHolder.setContext(contexte);
        try {
            return transactions.execute(statut -> action.get());
        } finally {
            SecurityContextHolder.setContext(precedent);
        }
    }

    private List<Long> lignesDuPanier(String email) {
        return jdbc.queryForList("""
                SELECT lp.id FROM ligne_panier lp
                JOIN panier p ON p.id = lp.panier_id
                JOIN utilisateur u ON u.id = p.membre_id
                WHERE u.email = ? ORDER BY lp.id
                """, Long.class, email);
    }

    /** Texte du PDF de la facture de la commande, téléchargé par son titulaire. */
    private String texteDeLaFacture(UUID commande, String email) throws Exception {
        UUID facture = jdbc.queryForObject("SELECT f.reference FROM facture f "
                + "JOIN commande c ON c.id = f.commande_id WHERE c.reference = ?", UUID.class, commande);
        byte[] pdf = mvc.perform(get("/factures/{ref}/pdf", facture).with(user(email).roles("MEMBRE")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        PdfReader lecteur = new PdfReader(pdf);
        try {
            StringBuilder texte = new StringBuilder();
            for (int page = 1; page <= lecteur.getNumberOfPages(); page++) {
                texte.append(new PdfTextExtractor(lecteur).getTextFromPage(page)).append(' ');
            }
            return texte.toString().replaceAll("[ \t\r\n]+", " ");
        } finally {
            lecteur.close();
        }
    }

    private Long vehiculeDeLaLigne(Long ligne) {
        return jdbc.queryForObject("SELECT vehicule_id FROM ligne_panier WHERE id = ?", Long.class, ligne);
    }

    private void choisirVehicule(String email, Long ligne, UUID vehicule) throws Exception {
        mvc.perform(post("/panier/lignes/{id}/vehicule", ligne).with(user(email).roles("MEMBRE")).with(csrf())
                        .param("vehicule", vehicule.toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/panier"));
    }

    @Test
    @DisplayName("deux véhicules : choisi sur chaque ligne du panier, exigé à la commande, un rendez-vous par véhicule")
    void unRendezVousParVehicule() throws Exception {
        String paul = "paul.planif.%d@exemple.be".formatted(COMPTEUR.getAndIncrement());
        List<UUID> parc = transactions.execute(statut -> {
            Utilisateur membre = utilisateurs.save(MembresDeTest.membre(paul, "$2a$12$h", "Durand", "Paul"));
            return List.of(
                    vehicules.save(new Vehicule(membre, "3-PLA-%03d".formatted(COMPTEUR.getAndIncrement()),
                            "Renault", "Clio", Motorisation.ESSENCE)).getReference(),
                    vehicules.save(new Vehicule(membre, "3-PLA-%03d".formatted(COMPTEUR.getAndIncrement()),
                            "Volkswagen", "Polo", Motorisation.DIESEL)).getReference());
        });
        UUID clio = parc.get(0);
        UUID polo = parc.get(1);
        Prestation vidange = prestation("Vidange de deux véhicules");

        // Deux véhicules : aucun n'est désigné d'office, et la commande attend le choix.
        panierService.ajouterService(paul, vidange.getReference(), 1);
        Long premiere = lignesDuPanier(paul).get(0);
        assertThat(vehiculeDeLaLigne(premiere)).isNull();
        mvc.perform(post("/commande").with(user(paul).roles("MEMBRE")).with(csrf())
                        .param("cgv", "true").param("renonciationVi53", "true").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Choisissez dans votre panier le véhicule")));

        // La même prestation pour l'autre véhicule fait une seconde ligne, jamais le même véhicule deux fois.
        choisirVehicule(paul, premiere, clio);
        // MockMvc vide le contexte de sécurité du fil après chaque requête : appel direct sous l'identité du membre.
        executerEn(paul, "ROLE_MEMBRE", () -> panierService.ajouterService(paul, vidange.getReference(), 1));
        Long seconde = lignesDuPanier(paul).get(1);
        choisirVehicule(paul, seconde, clio);
        assertThat(vehiculeDeLaLigne(seconde)).isNull();
        choisirVehicule(paul, seconde, polo);
        assertThat(vehiculeDeLaLigne(seconde)).isNotNull().isNotEqualTo(vehiculeDeLaLigne(premiere));
        assertThatThrownBy(() -> executerEn(paul, "ROLE_MEMBRE",
                () -> panierService.ajouterService(paul, vidange.getReference(), 1)))
                .isInstanceOf(PrestationUniqueAuPanierException.class);

        UUID commande = conclureEtPayer(paul, true);
        // Chaque ligne a figé la plaque de son véhicule à la conclusion (V89_1), et la facture
        // émise au paiement l'imprime sous la prestation : c'est la seule facture de ces travaux.
        String plaqueClio = jdbc.queryForObject("SELECT plaque FROM vehicule WHERE reference = ?", String.class, clio);
        String plaquePolo = jdbc.queryForObject("SELECT plaque FROM vehicule WHERE reference = ?", String.class, polo);
        assertThat(jdbc.queryForList("SELECT l.vehicule_plaque FROM ligne_panier l "
                + "JOIN commande c ON c.id = l.commande_id WHERE c.reference = ? ORDER BY l.id", String.class, commande))
                .containsExactly(plaqueClio, plaquePolo);
        assertThat(texteDeLaFacture(commande, paul))
                .contains("Véhicule : " + plaqueClio, "Véhicule : " + plaquePolo);
        // La page de la commande nomme le véhicule de chaque ligne, dans les mots de la facture,
        // côté membre comme au back-office (règle 4).
        mvc.perform(get("/commandes/{ref}", commande).with(user(paul).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Véhicule : " + plaqueClio)))
                .andExpect(content().string(containsString("Véhicule : " + plaquePolo)));
        mvc.perform(get("/admin/commandes/{ref}", commande).with(user("admin@autoservplus.be").roles("ADMINISTRATEUR"))
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Véhicule : " + plaqueClio)))
                .andExpect(content().string(containsString("Véhicule : " + plaquePolo)));
        var vue = service.aPlanifier(commande, paul);
        assertThat(vue.groupes()).extracting(RendezVousCommandeService.GroupeAPlanifier::vehicule)
                .containsExactly(clio, polo);

        mvc.perform(post("/commandes/{ref}/rendez-vous", commande).with(user(paul).roles("MEMBRE")).with(csrf())
                        .param("vehicule", clio.toString())
                        .param("debut", premierCreneau(commande, paul, clio).valeur()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/mes-rendez-vous/*"));
        assertThat(service.aPlanifier(commande, paul).groupes())
                .extracting(RendezVousCommandeService.GroupeAPlanifier::vehicule).containsExactly(polo);

        // Plus rien pour la Clio : renvoyé au détail de la commande, sans second rendez-vous.
        mvc.perform(post("/commandes/{ref}/rendez-vous", commande).with(user(paul).roles("MEMBRE")).with(csrf())
                        .param("vehicule", clio.toString())
                        .param("debut", premierCreneau(commande, paul, polo).valeur()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commandes/" + commande));

        mvc.perform(post("/commandes/{ref}/rendez-vous", commande).with(user(paul).roles("MEMBRE")).with(csrf())
                        .param("vehicule", polo.toString())
                        .param("debut", premierCreneau(commande, paul, polo).valeur()))
                .andExpect(status().is3xxRedirection());
        assertThat(rendezVousQuiExecutent(commande)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT count(DISTINCT r.vehicule_id) FROM rdv r JOIN rdv_service rs ON rs.rdv_id = r.id
                JOIN ligne_panier lp ON lp.id = rs.ligne_panier_id JOIN commande c ON c.id = lp.commande_id
                WHERE c.reference = ?
                """, Integer.class, commande)).isEqualTo(2);
    }

    @Test
    @DisplayName("le garage fixe le rendez-vous au back-office : confirmé, le membre notifié, rien avant le premier jour")
    void planificationParLeGarage() throws Exception {
        UUID commande = commandePayee(prestation("Distribution fixée par le garage"), false);
        var admin = user("admin@autoservplus.be").roles("ADMINISTRATEUR");
        assertThat(mvc.perform(get("/admin/commandes-a-planifier/{ref}", commande).with(admin).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .contains("Fixer le rendez-vous").contains("Distribution fixée par le garage");

        LocalDate veille = service.aPlanifier(commande, MARIE).premierJour().minusDays(1);
        mvc.perform(post("/admin/commandes-a-planifier/{ref}/rendez-vous", commande).with(admin).with(csrf())
                        .param("vehicule", golf.toString())
                        .param("debut", veille.atTime(9, 0).atZone(fuseau.zone()).toInstant().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/admin/commandes-a-planifier/*"));
        assertThat(rendezVousQuiExecutent(commande)).isZero();

        String redirection = mvc.perform(post("/admin/commandes-a-planifier/{ref}/rendez-vous", commande)
                        .with(admin).with(csrf())
                        .param("vehicule", golf.toString()).param("debut", premierCreneau(commande).valeur()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/admin/rendez-vous/*"))
                .andReturn().getResponse().getRedirectedUrl();
        UUID rdv = UUID.fromString(redirection.replace("/admin/rendez-vous/", ""));
        assertThat(jdbc.queryForObject("SELECT statut FROM rdv WHERE reference = ?", String.class, rdv))
                .isEqualTo("CONFIRME");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN utilisateur u ON u.id = n.membre_id
                WHERE u.email = ? AND n.type = 'RDV_PLANIFIE' AND n.corps LIKE ?
                """, Integer.class, MARIE, "%" + jdbc.queryForObject(
                "SELECT numero FROM rdv WHERE reference = ?", String.class, rdv) + "%")).isEqualTo(1);
        assertThat(detail(commande)).doesNotContain("Choisir mon rendez-vous");
    }
}
