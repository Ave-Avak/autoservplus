package be.autoservplus.retractation.web;

import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.retractation.domain.DemandeAnnulation;
import be.autoservplus.retractation.repository.DemandeAnnulationRepository;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.repository.CommandeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.FlashMap;
import org.springframework.web.util.HtmlUtils;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Rendu reel des ecrans de retractation (F30) contre le contexte Spring complet.
 *
 * <p>C est ici qu une cle i18n manquante se voit : pas dans un {@code @WebMvcTest},
 * qui court-circuite le gabarit. Le projet a deja perdu un bloc entier de cles a un
 * merge sans que rien ne le signale avant l execution : ces trois ecrans sont neufs
 * et entierement traduits, ils doivent etre rendus au moins une fois dans chaque
 * langue par la build.</p>
 *
 * <p>Les requetes fixent la locale : MockMvc est anglophone par defaut, et un test
 * qui ne la fixerait pas ne prouverait rien sur les fichiers FR et NL.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(username = "marie@exemple.be")
@DisplayName("Ecrans de retractation (integration)")
class RetractationTemplatesIT extends SocleIntegration {

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CommandeRepository commandes;
    @Autowired private DemandeAnnulationRepository demandes;
    /**
     * Meme horloge que les services. Les dates de ces jeux d essai en derivent au
     * lieu d etre ecrites en dur : une commande datee d un jour fixe finit par sortir
     * de la fenetre de retractation de quatorze jours, et ces ecrans cessent alors de
     * se rendre a une date qui n a rien a voir avec le code qu ils verifient.
     */
    @Autowired private Clock horloge;

    private Utilisateur marie;

    /** Conclusion d une commande assez recente pour rester retractable (F30). */
    private Instant hier() {
        return horloge.instant().minus(Duration.ofDays(1));
    }

    @BeforeEach
    void setUp() {
        marie = utilisateurs.save(new Utilisateur(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE));
    }

    private Commande commandePayee(String numero) {
        Instant conclusion = hier();
        Commande commande = new Commande(numero, marie, new BigDecimal("39.98"),
                new BigDecimal("8.40"), new BigDecimal("48.38"), conclusion);
        commande.confirmerPaiement(conclusion.plus(Duration.ofMinutes(5)));
        return commandes.saveAndFlush(commande);
    }

    // --- ecran membre -------------------------------------------------------------------

    @Test
    @DisplayName("le formulaire de demande se rend en francais, avec ses mentions legales")
    void formulaireEnFrancais() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0001");

        mvc.perform(get("/commandes/{ref}/annulation", commande.getReference())
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("CMD-IT-RETT-0001")))
                .andExpect(content().string(containsString("48,38")))
                .andExpect(content().string(containsString("rétractation")))
                // Le membre doit savoir qu il n a pas a se justifier.
                .andExpect(content().string(containsString("facultatif")))
                // Aucune cle non resolue ne doit passer.
                .andExpect(content().string(not(containsString("??retractation"))));
    }

    @Test
    @DisplayName("le formulaire se rend aussi en neerlandais et en anglais")
    void formulaireDansLesTroisLangues() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0002");

        mvc.perform(get("/commandes/{ref}/annulation", commande.getReference())
                        .locale(Locale.of("nl")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("herroepingsrecht")))
                .andExpect(content().string(not(containsString("??retractation"))));

        mvc.perform(get("/commandes/{ref}/annulation", commande.getReference())
                        .locale(Locale.ENGLISH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("right of withdrawal")))
                .andExpect(content().string(not(containsString("??retractation"))));
    }

    @Test
    @DisplayName("un motif trop long ramène à la déclaration avec son erreur traduite, rien n'est écrit")
    void motifTropLong() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0003");

        mvc.perform(post("/commandes/{ref}/annulation/verification", commande.getReference())
                        .with(csrf()).locale(Locale.FRENCH).param("motif", "x".repeat(1001)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("1000 caractères")))
                .andExpect(content().string(containsString("/annulation/verification")));

        org.assertj.core.api.Assertions.assertThat(demandes.historiqueDe(commande)).isEmpty();
    }

    @Test
    @DisplayName("fonction de rétractation en ligne : déclaration, puis confirmation, rien n'est écrit avant")
    void parcoursEnDeuxEtapes() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0006");

        // Étape 1 : la déclaration, avec le nom, la commande et l'adresse de l'accusé.
        mvc.perform(get("/commandes/{ref}/annulation", commande.getReference()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Renoncer au contrat")))
                .andExpect(content().string(containsString("Marie Dupont")))
                .andExpect(content().string(containsString("CMD-IT-RETT-0006")))
                .andExpect(content().string(containsString("marie@exemple.be")))
                .andExpect(content().string(containsString("/annulation/verification")));

        // Étape 2 : le récapitulatif et le seul bouton « Confirmer la rétractation ».
        mvc.perform(post("/commandes/{ref}/annulation/verification", commande.getReference())
                        .with(csrf()).locale(Locale.FRENCH).param("motif", "piece non compatible"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Confirmer la rétractation")))
                .andExpect(content().string(containsString("piece non compatible")));
        org.assertj.core.api.Assertions.assertThat(demandes.historiqueDe(commande)).isEmpty();

        mvc.perform(post("/commandes/{ref}/annulation/verification", commande.getReference())
                        .with(csrf()).locale(Locale.of("nl")))
                .andExpect(content().string(containsString("Herroeping bevestigen")));
        mvc.perform(post("/commandes/{ref}/annulation/verification", commande.getReference())
                        .with(csrf()).locale(Locale.ENGLISH))
                .andExpect(content().string(containsString("Confirm withdrawal")));
    }

    @Test
    @DisplayName("une commande inconnue ou celle d'un autre membre répond 404, à l'affichage comme à l'envoi")
    void commandeIntrouvable() throws Exception {
        Commande deMarie = commandePayee("CMD-IT-RETT-0009");
        var paul = user("paul@exemple.be").roles("MEMBRE");

        mvc.perform(get("/commandes/{ref}/annulation", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/commandes/{ref}/annulation", deMarie.getReference()).with(paul))
                .andExpect(status().isNotFound());
        mvc.perform(post("/commandes/{ref}/annulation/verification", deMarie.getReference())
                        .with(paul).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/commandes/{ref}/annulation", deMarie.getReference()).with(paul).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("le parcours nominal redirige vers la liste, qui affiche la confirmation et l'adresse de l'accusé")
    void demandeAcceptee() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0004");

        MvcResult confirmation = mvc.perform(post("/commandes/{ref}/annulation", commande.getReference())
                        .with(csrf()).locale(Locale.FRENCH)
                        .param("motif", "piece non compatible"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commandes"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .flash().attribute("message", containsString("marie@exemple.be")))
                .andReturn();

        org.assertj.core.api.Assertions.assertThat(demandes.historiqueDe(commande)).hasSize(1);
        // La redirection suivie : le message posé en flash doit être rendu par la liste,
        // pas seulement transmis. Un test arrêté à la redirection passait sans qu'il le soit.
        suivre(confirmation, "alert alert-success");
    }

    @Test
    @DisplayName("une seconde demande sur la même commande revient à la liste avec le refus affiché")
    void refusAfficheSurLaListe() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0007");
        mvc.perform(post("/commandes/{ref}/annulation", commande.getReference())
                .with(csrf()).locale(Locale.FRENCH).param("motif", ""));

        MvcResult refus = mvc.perform(post("/commandes/{ref}/annulation", commande.getReference())
                        .with(csrf()).locale(Locale.FRENCH).param("motif", ""))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/commandes"))
                .andReturn();

        suivre(refus, "alert alert-danger");
    }

    /** Ouvre la liste comme le navigateur après la redirection, avec le flash reçu. */
    private void suivre(MvcResult redirection, String classe) throws Exception {
        FlashMap flash = redirection.getFlashMap();
        String texte = (String) flash.getOrDefault("message", flash.get("erreur"));
        org.assertj.core.api.Assertions.assertThat(texte).isNotBlank();
        mvc.perform(get(redirection.getResponse().getRedirectedUrl()).flashAttrs(flash)
                        .locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(classe)))
                .andExpect(content().string(containsString(HtmlUtils.htmlEscape(texte, "UTF-8"))));
    }

    // --- ecran admin --------------------------------------------------------------------

    @Test
    @DisplayName("la file du garage affiche la demande, son anciennete et ses deux actions")
    void fileAdmin() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0005");
        demandes.saveAndFlush(new DemandeAnnulation(commande, "piece non compatible",
                horloge.instant()));

        mvc.perform(get("/admin/retractations").locale(Locale.FRENCH)
                        .with(user("admin@autoservplus.be").roles("ADMINISTRATEUR")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("CMD-IT-RETT-0005")))
                .andExpect(content().string(containsString("Marie")))
                // Le montant est sur le bouton : l administrateur voit ce qu il engage.
                .andExpect(content().string(containsString("48,38")))
                .andExpect(content().string(containsString("Refuser")))
                .andExpect(content().string(not(containsString("??admin.retractations"))));
    }

    @Test
    @DisplayName("l'ecran de refus exige un motif, et le dit dans la langue de la session")
    void refusMotifObligatoire() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0006");
        DemandeAnnulation demande = demandes.saveAndFlush(new DemandeAnnulation(
                commande, null, horloge.instant()));

        mvc.perform(get("/admin/retractations/{ref}/refuser", demande.getReference())
                        .locale(Locale.FRENCH)
                        .with(user("admin@autoservplus.be").roles("ADMINISTRATEUR")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Motif du refus")))
                .andExpect(content().string(not(containsString("??admin.retractations"))));

        mvc.perform(post("/admin/retractations/{ref}/refuser", demande.getReference())
                        .with(csrf()).locale(Locale.FRENCH).param("motif", "  ")
                        .with(user("admin@autoservplus.be").roles("ADMINISTRATEUR")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("obligatoire")));
    }

    @Test
    @DisplayName("la file du garage se rend aussi en neerlandais")
    void fileAdminEnNeerlandais() throws Exception {
        Commande commande = commandePayee("CMD-IT-RETT-0007");
        demandes.saveAndFlush(new DemandeAnnulation(commande, null,
                horloge.instant()));

        mvc.perform(get("/admin/retractations").locale(Locale.of("nl"))
                        .with(user("admin@autoservplus.be").roles("ADMINISTRATEUR")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Annuleringsaanvragen")))
                .andExpect(content().string(not(containsString("??admin.retractations"))));
    }
}
