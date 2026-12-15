package be.autoservplus.intervention.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.intervention.domain.StatutIntervention;
import be.autoservplus.intervention.service.InterventionService;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Travaux ajoutés en attente de l'accord du client (RM-15) : le garage enregistre la réponse
 * donnée par téléphone ou au comptoir, ou retire les travaux, et le dossier reprend. Avant, seule
 * l'annulation du dossier entier l'en sortait sans la réponse du client en ligne.
 *
 * <p>Le dépôt des notifications suit la validation de la transaction, que ce test annule : il
 * est vérifié par {@code NotificationEvenementListenerTest}.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(username = ReponseDuClientHorsLigneIT.ADMIN, roles = "ADMINISTRATEUR")
@DisplayName("Réponse du client enregistrée par le garage, retrait des travaux ajoutés (intégration)")
class ReponseDuClientHorsLigneIT extends SocleIntegration {

    static final String ADMIN = "reponse-admin@garage.be";
    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private InterventionService service;
    @Autowired private JdbcTemplate jdbc;

    private Long idMarie;
    private Long idAdmin;
    private Piece flexible;

    @BeforeEach
    void setUp() {
        int n = COMPTEUR.getAndIncrement();
        idMarie = utilisateurs.save(MembresDeTest.membre("reponse-marie" + n + "@exemple.be", "$2a$12$h",
                "Dupont", "Marie")).getId();
        idAdmin = utilisateurs.findByEmail(ADMIN).orElseGet(() -> utilisateurs.save(
                new Utilisateur(ADMIN, "$2a$12$h", "Garage", "Paul", TypeUtilisateur.ADMINISTRATEUR))).getId();
        Categorie freinage = categories.save(new Categorie("IT-REP-" + n, "Freinage", TypeCategorie.PIECE));
        Piece piece = new Piece(freinage, "IT-REP-" + n, "Flexible IT", new BigDecimal("40.00"));
        piece.setQuantiteStock(3);
        flexible = pieces.save(piece);
    }

    /** Entrée directe démarrée au devis nul : la pièce ajoutée attend l'accord du client. */
    private UUID dossierEnAttente() throws Exception {
        int n = COMPTEUR.getAndIncrement();
        Long vehicule = jdbc.queryForObject("INSERT INTO vehicule (reference, membre_id, plaque, marque, "
                        + "modele, motorisation) VALUES (gen_random_uuid(), ?, ?, 'VW', 'Golf', 'DIESEL') "
                        + "RETURNING id", Long.class, idMarie, "REP" + n);
        UUID reference = jdbc.queryForObject("INSERT INTO intervention (numero, vehicule_id, statut, "
                        + "montant_devis_htva) VALUES (?, ?, 'PLANIFIEE', 0) RETURNING reference",
                UUID.class, "INT-REP-" + n, vehicule);
        service.demarrer(reference, false);
        mvc.perform(post("/admin/interventions/{ref}/lignes/piece", reference)
                        .param("piece", flexible.getReference().toString()).param("quantite", "1").with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(statut(reference)).isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE.name());
        return reference;
    }

    private String statut(UUID reference) {
        return jdbc.queryForObject("SELECT statut FROM intervention WHERE reference = ?", String.class, reference);
    }

    private Map<String, Object> derniereTransition(UUID reference) {
        return jdbc.queryForMap("""
                SELECT h.statut_avant, h.statut_apres, h.motif, h.auteur_id FROM historique_statut_intervention h
                JOIN intervention i ON i.id = h.intervention_id WHERE i.reference = ?
                ORDER BY h.horodatage DESC, h.id DESC LIMIT 1""", reference);
    }

    private Boolean accordDeLaPiece(UUID reference) {
        return jdbc.queryForObject("""
                SELECT l.accord_membre FROM ligne_intervention l JOIN intervention i ON i.id = l.intervention_id
                WHERE i.reference = ? AND l.piece_id IS NOT NULL""", Boolean.class, reference);
    }

    private String detail(UUID reference) throws Exception {
        return mvc.perform(get("/admin/interventions/{ref}", reference).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    @DisplayName("en attente, le dossier propose d'enregistrer la réponse du client, avec le moyen")
    void formulaireEnAttente() throws Exception {
        UUID dossier = dossierEnAttente();

        assertThat(detail(dossier)).contains("Réponse du client donnée hors du site")
                .contains("/admin/interventions/" + dossier + "/reponse-du-client")
                .contains("value=\"TELEPHONE\"").contains("value=\"COMPTOIR\"");
    }

    @Test
    @DisplayName("accord donné par téléphone : le travail reprend avec la pièce, l'historique garde l'auteur et le moyen")
    void accordParTelephone() throws Exception {
        UUID dossier = dossierEnAttente();

        mvc.perform(post("/admin/interventions/{ref}/reponse-du-client", dossier).locale(Locale.FRENCH)
                        .param("reponse", "ACCORD").param("moyen", "TELEPHONE").with(csrf()))
                .andExpect(redirectedUrl("/admin/interventions/" + dossier))
                .andExpect(flash().attribute("message",
                        containsString("Accord du client enregistré pour INT-REP-")));

        assertThat(statut(dossier)).isEqualTo(StatutIntervention.EN_COURS.name());
        assertThat(accordDeLaPiece(dossier)).isTrue();
        assertThat(derniereTransition(dossier))
                .containsEntry("statut_avant", "ATTENTE_VALIDATION_MEMBRE")
                .containsEntry("statut_apres", "EN_COURS")
                .containsEntry("motif", "ACCORD_TELEPHONE")
                .containsEntry("auteur_id", idAdmin);
        assertThat(detail(dossier)).doesNotContain("Réponse du client donnée hors du site");
    }

    @Test
    @DisplayName("refus donné au comptoir : la pièce reste au dossier, refusée et hors total")
    void refusAuComptoir() throws Exception {
        UUID dossier = dossierEnAttente();

        mvc.perform(post("/admin/interventions/{ref}/reponse-du-client", dossier).locale(Locale.FRENCH)
                        .param("reponse", "REFUS").param("moyen", "COMPTOIR").with(csrf()))
                .andExpect(flash().attribute("message",
                        containsString("Refus du client enregistré")));

        assertThat(statut(dossier)).isEqualTo(StatutIntervention.EN_COURS.name());
        assertThat(accordDeLaPiece(dossier)).isFalse();
        assertThat(derniereTransition(dossier)).containsEntry("motif", "REFUS_COMPTOIR");
    }

    @Test
    @DisplayName("saisie incomplète : rien ne change, la phrase dit ce qui manque")
    void saisieIncomplete() throws Exception {
        UUID dossier = dossierEnAttente();
        Map<String, Object> avant = derniereTransition(dossier);

        mvc.perform(post("/admin/interventions/{ref}/reponse-du-client", dossier).locale(Locale.FRENCH)
                        .param("reponse", "ACCORD").with(csrf()))
                .andExpect(flash().attribute("erreur",
                        containsString("le moyen par lequel il l'a donnée")));

        assertThat(statut(dossier)).isEqualTo(StatutIntervention.ATTENTE_VALIDATION_MEMBRE.name());
        assertThat(derniereTransition(dossier)).isEqualTo(avant);
    }

    @Test
    @DisplayName("le garage retire la pièce en attente : le dossier reprend, l'historique dit pourquoi")
    void retraitDesTravauxAjoutes() throws Exception {
        UUID dossier = dossierEnAttente();
        Long ligne = jdbc.queryForObject("""
                SELECT l.id FROM ligne_intervention l JOIN intervention i ON i.id = l.intervention_id
                WHERE i.reference = ? AND l.piece_id IS NOT NULL""", Long.class, dossier);

        mvc.perform(post("/admin/interventions/{ref}/lignes/{id}/supprimer", dossier, ligne)
                        .locale(Locale.FRENCH).with(csrf()))
                .andExpect(flash().attribute("message",
                        containsString("l'accord du client n'est plus demandé")));

        assertThat(statut(dossier)).isEqualTo(StatutIntervention.EN_COURS.name());
        assertThat(derniereTransition(dossier)).containsEntry("motif", "SUPPLEMENT_RETIRE")
                .containsEntry("auteur_id", idAdmin);
    }

    @Test
    @DisplayName("le journal lit le moyen dans la langue de l'écran")
    void journalLisible() throws Exception {
        UUID dossier = dossierEnAttente();
        mvc.perform(post("/admin/interventions/{ref}/reponse-du-client", dossier)
                .param("reponse", "ACCORD").param("moyen", "COMPTOIR").with(csrf()));

        String journal = mvc.perform(get("/admin/journal").param("type", "INTERVENTION").locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(journal).contains("accord du client donné au comptoir, enregistré par le garage")
                .doesNotContain("ACCORD_COMPTOIR");
    }
}
