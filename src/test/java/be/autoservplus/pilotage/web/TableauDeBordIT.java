package be.autoservplus.pilotage.web;

import be.autoservplus.pilotage.repository.IndicateursRepository;
import be.autoservplus.pilotage.service.TableauDeBordService;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tableau de bord de bout en bout (BL-1), sur un PostgreSQL reel.
 *
 * <p>L essentiel de ce qui peut casser ici est <b>dans les requetes</b> : expressions
 * de construction JPQL, {@code EXTRACT(EPOCH ...)} pour convertir un intervalle en
 * minutes, agregats sur des tables vides. Aucune ne se verifie a la compilation, et un
 * mock de repository les rendrait invisibles : d ou un test qui les execute vraiment,
 * y compris sur une base sans donnee.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Tableau de bord (integration)")
class TableauDeBordIT extends SocleIntegration {

    private static final Instant DEBUT = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant FIN = Instant.parse("2027-01-01T00:00:00Z");

    @Autowired private MockMvc mvc;
    @Autowired private IndicateursRepository indicateurs;
    @Autowired private TableauDeBordService service;
    @Autowired private JdbcTemplate jdbc;

    @Nested
    @DisplayName("Requetes d agregation")
    class Agregations {

        /**
         * Une période où l'atelier seul a facturé : la répartition par catégorie en rend le
         * montant, comme le chiffre d'affaires facturé, au lieu d'annoncer « aucune vente »
         * sous un chiffre d'affaires non nul. Un ajout refusé par le client n'y entre pas.
         * Données posées dans la transaction du test, annulée à la fin.
         */
        @Test
        @Transactional
        @DisplayName("une facture d'atelier compte dans la répartition par catégorie, ajouts refusés exclus")
        void factureDAtelierParCategorie() {
            Long membre = jdbc.queryForObject("""
                    INSERT INTO utilisateur (email, mot_de_passe_hache, nom, prenom, type_utilisateur, statut, langue)
                    VALUES ('atelier.categorie@exemple.be', '$2a$12$h', 'Atelier', 'Client', 'MEMBRE', 'ACTIF', 'fr')
                    RETURNING id""", Long.class);
            Long vehicule = jdbc.queryForObject("""
                    INSERT INTO vehicule (membre_id, plaque, marque, modele, motorisation, numero_chassis)
                    VALUES (?, '2-CAT-001', 'Volkswagen', 'Golf', 'DIESEL', 'WVWZZZ1KZCAT00001') RETURNING id""",
                    Long.class, membre);
            Long categorie = jdbc.queryForObject("""
                    INSERT INTO categorie (code, libelle, type) VALUES ('IT-CAT-ATE', 'Freinage atelier', 'SERVICE')
                    RETURNING id""", Long.class);
            Long prestation = jdbc.queryForObject("""
                    INSERT INTO service (categorie_id, code, libelle, prix_htva, duree_minutes)
                    VALUES (?, 'IT-CAT-FREINS', 'Freins avant', 100.00, 60) RETURNING id""", Long.class, categorie);
            Long dossier = jdbc.queryForObject("""
                    INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva, fin_reelle, kilometrage_releve)
                    VALUES ('INT-2001-0001', ?, 'TERMINEE', 100.00, '2001-03-15T10:00:00Z', 50000) RETURNING id""",
                    Long.class, vehicule);
            jdbc.update("""
                    INSERT INTO ligne_intervention (intervention_id, service_id, libelle_fige, quantite, prix_unitaire_htva,
                                                    taux_tva, ajoutee_en_cours, accord_membre, unite)
                    VALUES (?, ?, 'Freins avant', 1, 100.00, 21.00, FALSE, NULL, 'FORFAIT'),
                           (?, ?, 'Freins avant, second passage', 1, 40.00, 21.00, TRUE, FALSE, 'FORFAIT')""",
                    dossier, prestation, dossier, prestation);
            jdbc.update("""
                    INSERT INTO facture (numero, exercice, sequence_annuelle, intervention_id, membre_id, montant_htva,
                                         montant_tva, montant_tvac, taux_tva_applique, date_emission, date_echeance,
                                         client_prenom, client_nom, client_pays, langue_document, vehicule_plaque,
                                         vehicule_chassis, vehicule_kilometrage)
                    VALUES ('2001-0001', 2001, 1, ?, ?, 100.00, 21.00, 121.00, 21.00, '2001-03-15T10:00:00Z',
                            '2001-03-15', 'Client', 'Atelier', 'Belgique', 'fr', '2-CAT-001', 'WVWZZZ1KZCAT00001', 50000)""",
                    dossier, membre);

            Instant debut = Instant.parse("2001-01-01T00:00:00Z");
            Instant fin = Instant.parse("2002-01-01T00:00:00Z");
            assertThat(indicateurs.chiffreAffaireParCategorie(debut, fin, "fr"))
                    .singleElement()
                    .satisfies(ligne -> {
                        assertThat(ligne.categorie()).isEqualTo("Freinage atelier");
                        assertThat(ligne.htva()).isEqualByComparingTo("100.00");
                    });
        }

        @Test
        @DisplayName("toutes les agregations s executent sur PostgreSQL")
        void toutesLesRequetesPassent() {
            assertThatCode(() -> {
                indicateurs.chiffreAffaireFacture(DEBUT, FIN);
                indicateurs.avoirsEmis(DEBUT, FIN);
                indicateurs.rendezVousParStatut(DEBUT, FIN);
                indicateurs.minutesReservees(DEBUT, FIN);
                indicateurs.topPrestations(DEBUT, FIN, "fr", 5);
                indicateurs.topPieces(DEBUT, FIN, "nl", 5);
                indicateurs.commandesAEncaisser();
                indicateurs.annulationsMembreEtGarage(DEBUT, FIN);
                indicateurs.nouveauxClients(DEBUT, FIN);
                indicateurs.commandesPayees(DEBUT, FIN);
                indicateurs.chiffreAffaireParCategorie(DEBUT, FIN, "en");
                indicateurs.chiffreAffaireParJour(DEBUT, FIN, ZoneId.of("Europe/Brussels"));
            }).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("une periode sans donnee rend zero, jamais null")
        void periodeVide() {
            Instant tresAncien = Instant.parse("1999-01-01T00:00:00Z");
            Instant unPeuMoins = Instant.parse("1999-02-01T00:00:00Z");

            var ca = indicateurs.chiffreAffaireFacture(tresAncien, unPeuMoins);

            assertThat(ca.htva()).isNotNull().isEqualByComparingTo("0");
            assertThat(ca.tvac()).isNotNull().isEqualByComparingTo("0");
            assertThat(ca.nombre()).isZero();
            assertThat(ca.estVide()).isTrue();
            assertThat(indicateurs.minutesReservees(tresAncien, unPeuMoins)).isZero();
        }
    }

    @Nested
    @DisplayName("Assemblage et gardes")
    class Assemblage {

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("le service assemble un tableau complet sur la base de demo")
        void assemblageComplet() {
            var bord = service.pour(service.periode(null, null, null));

            assertThat(bord.periode().code()).isEqualTo("mois");
            assertThat(bord.trenteJours()).hasSize(30);
            assertThat(bord.chiffreAffaire()).isNotNull();
            assertThat(bord.aEncaisser()).isNotNull();
            assertThat(bord.piecesEnAlerte()).isNotNull();
            // V17 seede trois postes de demonstration : la capacite doit etre connue.
            assertThat(bord.postesActifs()).isPositive();
            assertThat(bord.capaciteConnue())
                    .as("des plages d ouverture et des postes existent au seed")
                    .isTrue();
        }

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("l ecran /admin repond a l administrateur")
        void ecranAdministrateur() throws Exception {
            mvc.perform(get("/admin")).andExpect(status().isOk());
        }

        @Test
        @WithMockUser(username = "membre@exemple.be", roles = "MEMBRE")
        @DisplayName("niveau URL : un membre n atteint pas /admin")
        void urlReservee() throws Exception {
            mvc.perform(get("/admin")).andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(username = "membre@exemple.be", roles = "MEMBRE")
        @DisplayName("niveau methode : le service refuse meme sans passer par l URL")
        void serviceRedouble() {
            assertThatThrownBy(() -> service.pour(service.periode(null, null, null)))
                    .as("le chiffre d affaires du garage n a rien a faire devant un membre")
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @WithAnonymousUser
        @DisplayName("l anonyme est renvoye vers la connexion")
        void anonymeRefuse() throws Exception {
            mvc.perform(get("/admin")).andExpect(status().is3xxRedirection());
        }
    }
}
