package be.autoservplus.journal.web;

import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.service.AdminCatalogueService;
import be.autoservplus.catalogue.service.dto.DonneesPiece;
import be.autoservplus.catalogue.service.dto.DonneesPrestation;
import be.autoservplus.journal.service.JournalService;
import be.autoservplus.journal.service.dto.EntreeJournal;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Journal d'audit de bout en bout (BL-7), sur un PostgreSQL réel.
 *
 * <p>Le risque est concentré dans <b>l'UNION native</b> : elle est assemblée
 * dynamiquement selon le filtre de type, et aucune de ses variantes ne se vérifie à la
 * compilation. Le test exécute les quatre combinaisons, y compris sur une base sans
 * historique.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Journal d audit (integration)")
class JournalIT extends SocleIntegration {

    @Autowired private MockMvc mvc;
    @Autowired private JournalService journal;

    @Nested
    @DisplayName("Requetes et filtres")
    class Filtres {

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("les quatre variantes de l UNION s executent")
        void toutesLesVariantes() {
            assertThatCode(() -> {
                journal.rechercher(null, null, null, null);
                journal.rechercher(EntreeJournal.TYPE_CATALOGUE, null, null, null);
                journal.rechercher(EntreeJournal.TYPE_INTERVENTION, null, null, null);
                journal.rechercher("", "Dupont", LocalDate.of(2026, 1, 1),
                        LocalDate.of(2026, 12, 31));
            }).doesNotThrowAnyException();
        }

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("un type inconnu ne fait pas exploser la requete, il ne rend rien")
        void typeInconnu() {
            List<EntreeJournal> entrees = journal.rechercher("N_EXISTE_PAS", null, null, null);

            assertThat(entrees).isEmpty();
        }

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("le filtre de type restreint bien la source")
        void filtreDeType() {
            List<EntreeJournal> catalogue = journal.rechercher(
                    EntreeJournal.TYPE_CATALOGUE, null, null, null);

            assertThat(catalogue).allMatch(e -> EntreeJournal.TYPE_CATALOGUE.equals(e.type()));
        }

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("une periode sans trace rend une liste vide, pas une erreur")
        void periodeVide() {
            assertThat(journal.rechercher(null, null,
                    LocalDate.of(1999, 1, 1), LocalDate.of(1999, 1, 31))).isEmpty();
        }

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("le plafond de lignes est respecte")
        void plafond() {
            assertThat(journal.rechercher(null, null, null, null))
                    .hasSizeLessThanOrEqualTo(JournalService.LIMITE);
        }
    }

    @Nested
    @DisplayName("Ecran et gardes")
    class Ecran {

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("l ecran repond a l administrateur, avec et sans filtre")
        void ecranAdministrateur() throws Exception {
            mvc.perform(get("/admin/journal")).andExpect(status().isOk());
            mvc.perform(get("/admin/journal")
                            .param("type", "INTERVENTION")
                            .param("acteur", "Dupont")
                            .param("depuis", "2026-01-01")
                            .param("jusqua", "2026-12-31"))
                    .andExpect(status().isOk());
        }

        @Test
        @WithMockUser(username = "membre@exemple.be", roles = "MEMBRE")
        @DisplayName("niveau URL : un membre n atteint pas le journal")
        void urlReservee() throws Exception {
            mvc.perform(get("/admin/journal")).andExpect(status().isForbidden());
        }

        @Test
        @WithMockUser(username = "membre@exemple.be", roles = "MEMBRE")
        @DisplayName("niveau methode : le service refuse meme sans passer par l URL")
        void serviceRedouble() {
            assertThatThrownBy(() -> journal.rechercher(null, null, null, null))
                    .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @WithAnonymousUser
        @DisplayName("l anonyme est renvoye vers la connexion")
        void anonymeRefuse() throws Exception {
            mvc.perform(get("/admin/journal")).andExpect(status().is3xxRedirection());
        }
    }

    /**
     * Lecture d'une ligne REELLE, et non d'un résultat vide.
     *
     * <p>C'est le trou que les cas précédents laissaient : ils vérifient que les quatre
     * variantes de l'UNION s'exécutent et qu'une période sans trace rend une liste vide,
     * donc jamais la <b>conversion</b> d'une ligne. Le service castait l'horodatage en
     * {@code java.sql.Timestamp} alors que le pilote rend un {@code java.time.Instant}
     * pour une colonne {@code TIMESTAMPTZ} : l'écran tombait en 500 dès la première trace
     * écrite, et aucun test ne le voyait parce que les deux tables d'historique
     * n'avaient jamais été alimentées hors de ce fichier.</p>
     */
    @Nested
    @DisplayName("Conversion d une ligne reelle")
    class LigneReelle {

        @Autowired private JdbcTemplate jdbc;

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("une trace de catalogue est convertie sans erreur de type")
        void uneTraceEstConvertie() {
            jdbc.update(
                    "INSERT INTO historique_modification_catalogue "
                            + "(type_entite, entite_id, champ_modifie, valeur_avant, valeur_apres, "
                            + " auteur_id, horodatage, created_by, updated_by) "
                            + "VALUES ('PRESTATION', (SELECT id FROM service ORDER BY id LIMIT 1), "
                            + "        'prix_htva', '65.00', '69.00', "
                            + "        (SELECT id FROM utilisateur WHERE email = 'admin@autoservplus.be'), "
                            + "        now(), 'test', 'test')");

            List<EntreeJournal> entrees = journal.rechercher(null, null, null, null);

            assertThat(entrees)
                    .as("la ligne inseree doit traverser le mapping, pas seulement la requete")
                    .isNotEmpty();
        }
    }

    /**
     * Le journal disait qui avait changé un prix, pas qui avait créé l'article ni qui l'avait
     * retiré de la vente : ces gestes n'écrivaient aucune ligne. Ils passent ici par le
     * service du back-office, sous un vrai compte, et se lisent au journal avec leur auteur
     * et l'article visé.
     */
    @Nested
    @DisplayName("Gestes du back-office sur le catalogue")
    class GestesDuBackOffice {

        @Autowired private JdbcTemplate jdbc;
        @Autowired private AdminCatalogueService catalogue;

        @BeforeEach
        void enFrancais() {
            LocaleContextHolder.setLocale(Locale.FRENCH);
        }

        @AfterEach
        void langueParDefaut() {
            LocaleContextHolder.resetLocaleContext();
        }

        private List<EntreeJournal> entreesDe(String cible) {
            return journal.rechercher(EntreeJournal.TYPE_CATALOGUE, null, null, null).stream()
                    .filter(entree -> cible.equals(entree.cible()))
                    .toList();
        }

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("création, modification et bascule d'une pièce : trois gestes, signés, avec la pièce en cible")
        void piece() {
            String admin = jdbc.queryForObject(
                    "SELECT prenom || ' ' || nom FROM utilisateur WHERE email = 'admin@autoservplus.be'", String.class);
            String categorie = jdbc.queryForObject(
                    "SELECT code FROM categorie WHERE type = 'PIECE' ORDER BY id LIMIT 1", String.class);
            String code = "IT-JRN-" + UUID.randomUUID().toString().substring(0, 8);

            Piece piece = catalogue.creerPiece(new DonneesPiece(categorie, code, "Filtre du journal", "Bosch", null,
                    new BigDecimal("12.50"), new BigDecimal("21.00"), 3, 1, true));
            catalogue.modifierPiece(piece.getReference(), new DonneesPiece(categorie, code, "Filtre du journal",
                    "Bosch", null, new BigDecimal("14.00"), new BigDecimal("21.00"), 3, 1, true));
            catalogue.desactiverPiece(piece.getReference());
            catalogue.activerPiece(piece.getReference());

            assertThat(entreesDe(code))
                    .allSatisfy(entree -> assertThat(entree.acteur()).isEqualTo(admin))
                    // La cible mène à la fiche de la pièce (règle 10 des écrans).
                    .allSatisfy(entree -> assertThat(entree.lien())
                            .isEqualTo("/admin/catalogue/pieces/" + piece.getReference() + "/modifier"))
                    .extracting(EntreeJournal::detail)
                    .containsExactlyInAnyOrder("creation : (vide), puis " + code, "prixHtva : 12.50, puis 14.00",
                            "actif : true, puis false", "actif : false, puis true");
        }

        @Test
        @WithMockUser(username = "admin@autoservplus.be", roles = "ADMINISTRATEUR")
        @DisplayName("création et retrait de la vente d'une prestation")
        void prestation() {
            String categorie = jdbc.queryForObject(
                    "SELECT code FROM categorie WHERE type = 'SERVICE' ORDER BY id LIMIT 1", String.class);
            String code = "IT-JRN-" + UUID.randomUUID().toString().substring(0, 8);

            Prestation prestation = catalogue.creerPrestation(new DonneesPrestation(categorie, code,
                    "Contrôle du journal " + code, null, new BigDecimal("30.00"), new BigDecimal("21.00"), 30, true));
            catalogue.desactiverPrestation(prestation.getReference());

            assertThat(entreesDe(code))
                    .allSatisfy(entree -> assertThat(entree.acteurConnu()).isTrue())
                    .allSatisfy(entree -> assertThat(entree.lien())
                            .isEqualTo("/admin/catalogue/prestations/" + prestation.getReference() + "/modifier"))
                    .extracting(EntreeJournal::detail)
                    .containsExactlyInAnyOrder("creation : (vide), puis " + code, "actif : true, puis false");
        }
    }
}
