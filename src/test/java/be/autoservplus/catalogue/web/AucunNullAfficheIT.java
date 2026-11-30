package be.autoservplus.catalogue.web;

import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Aucune fiche du catalogue n'affiche « null ».
 *
 * <p>Une valeur absente rendue telle quelle par une expression du gabarit s'affiche
 * « null » sans aucune erreur : la fiche d'une prestation sans pose seule annonçait
 * « null € TVA comprise ». Ce balayage ouvre la fiche de chaque prestation et de chaque
 * pièce de la base, en visiteur et en membre (le membre voit le formulaire du panier), et
 * lit le texte rendu, pas le code source.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Aucun « null » sur les fiches du catalogue (intégration)")
class AucunNullAfficheIT extends SocleIntegration {

    private static final String MEMBRE = "fiches-null@exemple.be";
    private static final Pattern NULL_AFFICHE = Pattern.compile("(^|[\\s(«])null([\\s.,)»€]|$)");

    @Autowired private MockMvc mvc;
    @Autowired private PrestationRepository prestations;
    @Autowired private PieceRepository pieces;
    @Autowired private UtilisateurRepository utilisateurs;

    @BeforeEach
    void setUp() {
        utilisateurs.save(MembresDeTest.membre(MEMBRE, "$2a$12$h", "Dupont", "Marie"));
    }

    @Test
    @DisplayName("fiches de toutes les prestations et de toutes les pièces, en visiteur et en membre")
    void aucuneFicheNAfficheNull() throws Exception {
        List<String> adresses = new ArrayList<>();
        prestations.findAll().forEach(p -> adresses.add("/services/" + p.getReference()));
        pieces.findAll().forEach(p -> adresses.add("/pieces/" + p.getReference()));
        assertThat(adresses).as("fiches lues").isNotEmpty();

        List<String> fautives = new ArrayList<>();
        for (String adresse : adresses) {
            for (boolean membre : new boolean[]{false, true}) {
                String texte = texte(adresse, membre);
                if (texte != null && NULL_AFFICHE.matcher(texte).find()) {
                    fautives.add((membre ? "membre " : "visiteur ") + adresse);
                }
            }
        }
        assertThat(fautives).as("fiches qui affichent « null »").isEmpty();
    }

    /**
     * Texte visible de la fiche, après au plus une redirection (une pièce sans rayon est
     * renvoyée vers son rayon). Rien pour une fiche introuvable, comme un article retiré.
     */
    private String texte(String adresse, boolean membre) throws Exception {
        MockHttpServletResponse reponse = ouvrir(adresse, membre);
        if (reponse.getStatus() / 100 == 3 && reponse.getRedirectedUrl() != null) {
            reponse = ouvrir(reponse.getRedirectedUrl(), membre);
        }
        if (reponse.getStatus() != 200) {
            return null;
        }
        return Jsoup.parse(reponse.getContentAsString(StandardCharsets.UTF_8)).body().text();
    }

    private MockHttpServletResponse ouvrir(String adresse, boolean membre) throws Exception {
        MockHttpServletRequestBuilder requete = get(adresse).locale(Locale.FRENCH);
        if (membre) {
            requete = requete.with(user(MEMBRE).roles("MEMBRE"));
        }
        return mvc.perform(requete).andReturn().getResponse();
    }
}
