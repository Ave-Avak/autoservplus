package be.autoservplus.vente.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.AdminRdvService;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.retractation.service.AdminRetractationService;
import be.autoservplus.retractation.service.RetractationService;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.DelaiRetractation;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import be.autoservplus.vente.service.RendezVousCommandeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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

    @Autowired private MockMvc mvc;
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
        String redirection = mvc.perform(post("/commande").with(user(MARIE).roles("MEMBRE")).with(csrf())
                        .param("cgv", "true").param("renonciationVi53", String.valueOf(renonciationVi53)))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        UUID reference = UUID.fromString(redirection.replace("/commande/", "").replace("/confirmation", ""));
        String paiement = mvc.perform(post("/commande/{ref}/payer", reference)
                        .with(user(MARIE).roles("MEMBRE")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        String chezLePrestataire = paiement.substring(paiement.lastIndexOf('/') + 1);
        prestataireFictif.programmerStatut(chezLePrestataire, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement").with(csrf()).param("id", chezLePrestataire))
                .andExpect(status().isOk());
        return reference;
    }

    /** Premier créneau proposé à partir du premier jour de la commande. */
    private CreneauVue premierCreneau(UUID commande) {
        var vue = service.aPlanifier(commande, MARIE);
        for (LocalDate jour = vue.premierJour(); !jour.isAfter(vue.dernierJour()); jour = jour.plusDays(1)) {
            List<CreneauVue> creneaux = service.creneaux(commande, MARIE, jour);
            if (!creneaux.isEmpty()) {
                return creneaux.get(0);
            }
        }
        throw new AssertionError("Aucun créneau proposé pour la commande " + commande);
    }

    private String detail(UUID commande) throws Exception {
        return mvc.perform(get("/commandes/{ref}", commande).with(user(MARIE).roles("MEMBRE"))
                        .locale(Locale.FRENCH))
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
    @DisplayName("payée : la commande propose de choisir le rendez-vous, puis nomme celui qui est pris")
    void payerPuisPlanifier() throws Exception {
        UUID commande = commandePayee(prestation("Vidange planifiée"), true);
        assertThat(detail(commande)).contains("Choisir mon rendez-vous")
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
                "SELECT date_commande FROM commande WHERE reference = ?", java.sql.Timestamp.class, commande)
                .toInstant());
        LocalDate permis = DelaiRetractation.dernierJour(conclusion).plusDays(1);

        assertThat(service.aPlanifier(commande, MARIE).premierJour()).isAfterOrEqualTo(permis);
        assertThat(service.creneaux(commande, MARIE, permis.minusDays(1))).isEmpty();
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
        LocalDate aujourdhui = fuseau.jour(java.time.Instant.now());
        java.time.format.DateTimeFormatter format =
                java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);
        int engagement = jdbc.queryForObject("SELECT delai_engagement_jours FROM parametre_atelier", Integer.class);

        String page = mvc.perform(get("/commande").with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(page).contains("Exécution des prestations")
                .contains(DelaiRetractation.dernierJour(aujourdhui).plusDays(1).format(format))
                .contains(aujourdhui.plusDays(engagement).format(format));
        mvc.perform(post("/panier/vider").with(user(MARIE).roles("MEMBRE")).with(csrf()));
    }

    /** Action de service sous une identité posée à la main, dans sa transaction. */
    private <T> T executerEn(String email, String role, java.util.function.Supplier<T> action) {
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
}
