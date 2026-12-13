package be.autoservplus.catalogue.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasProperty;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Le bouton « Prendre rendez-vous » d'une fiche de prestation mène à la réservation.
 *
 * <p>Il pointait {@code /rendez-vous/nouveau}, une route qui n'a jamais existé : un
 * membre connecté recevait un 404. Le cas suit le lien tel que la page le rend, et non
 * une adresse recopiée dans le test, qui aurait pu diverger du gabarit.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Fiche de prestation (integration)")
class FichePrestationIT extends SocleIntegration {

    private static final Pattern BOUTON_RENDEZ_VOUS =
            Pattern.compile("<a class=\"btn btn-action btn-lg\" href=\"([^\"]+)\"[^>]*>Prendre rendez-vous</a>");

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;

    @Test
    @DisplayName("le bouton « Prendre rendez-vous » ouvre le formulaire de réservation")
    void boutonRendezVousOuvreLaReservation() throws Exception {
        UUID prestation = jdbc.queryForObject(
                "SELECT reference FROM service WHERE actif AND deleted_at IS NULL LIMIT 1", UUID.class);
        Utilisateur membre = new Utilisateur("fiche-prestation@exemple.be", "{noop}inutilise",
                "Nom", "Prenom", TypeUtilisateur.MEMBRE);
        membre.confirmerAdresseEmail();
        membre.setStatut(StatutUtilisateur.ACTIF);
        utilisateurs.saveAndFlush(membre);

        String fiche = mvc.perform(get("/services/{ref}", prestation)
                        .with(user(membre.getEmail()).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Matcher bouton = BOUTON_RENDEZ_VOUS.matcher(fiche);
        assertThat(bouton.find()).as("bouton « Prendre rendez-vous » rendu").isTrue();

        assertThat(bouton.group(1)).as("le lien porte la prestation de la fiche")
                .isEqualTo("/mes-rendez-vous/nouveau?prestation=" + prestation);

        mvc.perform(get(bouton.group(1)).with(user(membre.getEmail()).roles("MEMBRE")))
                .andExpect(status().isOk())
                .andExpect(model().attribute("formulaire",
                        hasProperty("prestations", contains(prestation))));
    }

    /**
     * Le code d'une prestation est interne au garage (FILTRE_AIR) : la fiche publique ne le
     * montre plus. Celui d'une pièce est la référence du fabricant, qui reste.
     */
    @Test
    @DisplayName("la fiche d'une prestation ne montre pas son code interne, celle d'une pièce garde sa référence")
    void referenceInterneAbsente() throws Exception {
        UUID prestation = jdbc.queryForObject(
                "SELECT reference FROM service WHERE actif AND deleted_at IS NULL LIMIT 1", UUID.class);
        String code = jdbc.queryForObject("SELECT code FROM service WHERE reference = ?", String.class, prestation);
        Document fiche = Jsoup.parse(mvc.perform(get("/services/{ref}", prestation).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(fiche.select(".fiche-details dt").eachText()).doesNotContain("Référence");
        assertThat(fiche.select(".fiche-details").text()).doesNotContain(code);

        Categorie filtres = categories.save(new Categorie("IT-FICHE-P", "Filtres de la fiche", TypeCategorie.PIECE));
        String fabricant = "FA-2201-IT";
        Piece piece = pieces.save(new Piece(filtres, fabricant, "Filtre de la fiche", new BigDecimal("12.50")));
        Document fichePiece = Jsoup.parse(mvc.perform(get("/pieces/{ref}", piece.getReference()).locale(Locale.FRENCH))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(fichePiece.select(".fiche-details dt").eachText()).contains("Référence");
        assertThat(fichePiece.select(".fiche-details dd.chiffres").eachText()).contains(fabricant);
    }
}
