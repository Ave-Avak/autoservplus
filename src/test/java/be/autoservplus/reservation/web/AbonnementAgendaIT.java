package be.autoservplus.reservation.web;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.AbonnementAgendaRepository;
import be.autoservplus.reservation.repository.PosteAtelierRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Abonnement à l'agenda (F38), sous la vraie chaîne de sécurité : l'adresse à jeton est
 * lue sans session, et elle seule.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DisplayName("Abonnement à l'agenda (intégration)")
class AbonnementAgendaIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final Pattern ADRESSE = Pattern.compile("/agenda/([A-Za-z0-9_-]{43})\\.ics");

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private PosteAtelierRepository postes;
    @Autowired private RdvRepository rdvs;
    @Autowired private AbonnementAgendaRepository abonnements;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Clock horloge;

    private Utilisateur marie;
    private Vehicule golf;
    private Prestation vidange;
    private Rdv rdvDeMarie;
    private Rdv rdvDePaul;

    @BeforeEach
    void setUp() {
        String suffixe = UUID.randomUUID().toString().substring(0, 8);
        marie = utilisateurs.save(new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE));
        marie.setStatut(StatutUtilisateur.ACTIF);
        Utilisateur paul = utilisateurs.save(new Utilisateur("paul@exemple.be", "$2a$12$h", "Martin", "Paul", TypeUtilisateur.MEMBRE));
        Categorie entretien = categories.save(new Categorie("IT-AB-" + suffixe, "Entretien", TypeCategorie.SERVICE));
        vidange = prestations.save(new Prestation(entretien, "IT-AB-VID-" + suffixe, "Vidange",
                new BigDecimal("49.00"), 60));
        golf = vehicules.save(new Vehicule(marie, "1-ABC-123", "Volkswagen", "Golf", Motorisation.DIESEL));
        rdvDeMarie = rdv(marie, golf, vidange);
        rdvDePaul = rdv(paul, vehicules.save(new Vehicule(paul, "1-XYZ-789", "Renault", "Clio", Motorisation.ESSENCE)), vidange);
    }

    private Rdv rdv(Utilisateur membre, Vehicule vehicule, Prestation prestation) {
        // Dans les jours qui viennent : la fenêtre publiée part de 30 jours avant la lecture.
        return rdv(membre, vehicule, prestation, horloge.instant().plus(Duration.ofDays(3)));
    }

    private Rdv rdv(Utilisateur membre, Vehicule vehicule, Prestation prestation, Instant debut) {
        PosteAtelier poste = postes.save(new PosteAtelier("Pont " + UUID.randomUUID().toString().substring(0, 8)));
        return rdvs.saveAndFlush(new Rdv("RDV-2026-%04d".formatted(COMPTEUR.getAndIncrement()), membre, vehicule,
                poste, debut, Duration.ofMinutes(30), List.of(prestation), null));
    }

    /** Crée l'abonnement de Marie par le formulaire et rend le jeton lu dans la page. */
    private String creerParLeFormulaire() throws Exception {
        String page = mvc.perform(post("/mes-rendez-vous/abonnement").with(csrf()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Matcher adresse = ADRESSE.matcher(page);
        assertThat(adresse.find()).as("adresse affichée après la création").isTrue();
        return adresse.group(1);
    }

    @Test
    @WithMockUser(username = "marie@exemple.be")
    @DisplayName("lue sans session, l'adresse donne les rendez-vous du membre seul, en attente provisoires")
    void lectureAnonyme() throws Exception {
        String jeton = creerParLeFormulaire();

        mvc.perform(get("/agenda/{jeton}.ics", jeton).with(anonymous()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/calendar"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"))
                .andExpect(content().string(containsString("UID:" + rdvDeMarie.getReference() + "@autoservplus")))
                .andExpect(content().string(containsString("STATUS:TENTATIVE")))
                .andExpect(content().string(not(containsString(rdvDePaul.getReference().toString()))));

        assertThat(jdbc.queryForObject("SELECT dernier_acces_le IS NOT NULL FROM abonnement_agenda "
                + "WHERE membre_id = ? AND revoque_le IS NULL", Boolean.class, marie.getId())).isTrue();
    }

    @Test
    @WithMockUser(username = "marie@exemple.be")
    @DisplayName("refusé, annulé et expiré absents du flux, rendez-vous manqué publié confirmé")
    void statutsPublies() throws Exception {
        Instant maintenant = horloge.instant();
        Rdv refuse = rdv(marie, golf, vidange, maintenant.plus(Duration.ofDays(4)));
        refuse.refuser("Atelier complet", maintenant);
        Rdv annule = rdv(marie, golf, vidange, maintenant.plus(Duration.ofDays(5)));
        annule.confirmer(maintenant);
        annule.annulerParLeGarage("Fermeture exceptionnelle", maintenant);
        Rdv expire = rdv(marie, golf, vidange, maintenant.plus(Duration.ofDays(6)));
        expire.fixerEcheanceReponse(maintenant);
        expire.expirer(maintenant);
        Rdv absent = rdv(marie, golf, vidange, maintenant.minus(Duration.ofDays(2)));
        absent.confirmer(absent.getDebut().minus(Duration.ofDays(1)));
        absent.marquerAbsent(maintenant);
        rdvs.saveAllAndFlush(List.of(refuse, annule, expire, absent));
        String jeton = creerParLeFormulaire();

        String ics = mvc.perform(get("/agenda/{jeton}.ics", jeton).with(anonymous()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(ics).doesNotContain(uid(refuse), uid(annule), uid(expire), "STATUS:CANCELLED");
        String evenementAbsent = ics.substring(ics.indexOf(uid(absent)));
        assertThat(evenementAbsent.substring(0, evenementAbsent.indexOf("END:VEVENT")))
                .contains("STATUS:CONFIRMED");
    }

    private static String uid(Rdv rdv) {
        return "UID:" + rdv.getReference() + "@autoservplus";
    }

    @Test
    @WithMockUser(username = "marie@exemple.be")
    @DisplayName("l'adresse n'est montrée qu'à la création, et la base ne garde que son empreinte")
    void adresseMontreeUneFois() throws Exception {
        String jeton = creerParLeFormulaire();

        mvc.perform(get("/mes-rendez-vous/abonnement"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(jeton))));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM abonnement_agenda WHERE empreinte_jeton LIKE ?",
                Integer.class, "%" + jeton + "%")).isZero();
    }

    @Test
    @WithMockUser(username = "marie@exemple.be")
    @DisplayName("une nouvelle adresse révoque l'ancienne, la révocation coupe la nouvelle")
    void regenerationEtRevocation() throws Exception {
        String ancien = creerParLeFormulaire();
        String nouveau = creerParLeFormulaire();

        mvc.perform(get("/agenda/{jeton}.ics", ancien).with(anonymous())).andExpect(status().isNotFound());
        mvc.perform(get("/agenda/{jeton}.ics", nouveau).with(anonymous())).andExpect(status().isOk());

        mvc.perform(post("/mes-rendez-vous/abonnement/revoquer").with(csrf()))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/agenda/{jeton}.ics", nouveau).with(anonymous())).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("jeton inconnu 404, chemin à deux segments fermé, gestion réservée au membre connecté")
    void surface() throws Exception {
        mvc.perform(get("/agenda/{jeton}.ics", "A".repeat(43)).with(anonymous()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/agenda/a/{jeton}.ics", "A".repeat(43)).with(anonymous()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/connexion"));
        mvc.perform(get("/mes-rendez-vous/abonnement").with(anonymous()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/connexion"));
        mvc.perform(post("/mes-rendez-vous/abonnement").with(anonymous()).with(csrf()))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    @WithMockUser(username = "marie@exemple.be")
    @DisplayName("compte suspendu : l'adresse encore active répond 404")
    void compteSuspendu() throws Exception {
        String jeton = creerParLeFormulaire();
        marie.setStatut(StatutUtilisateur.SUSPENDU);
        utilisateurs.saveAndFlush(marie);

        mvc.perform(get("/agenda/{jeton}.ics", jeton).with(anonymous()))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(username = "marie@exemple.be")
    @DisplayName("la page dit, dans les trois langues, quelles données partent vers le service d'agenda")
    void donneesTransmisesAnnoncees() throws Exception {
        Map<String, List<String>> attendus = Map.of(
                "fr", List.of("la plaque du véhicule", "au service d&#39;agenda que vous choisissez",
                        "nomme la première prestation et le modèle, jamais la plaque"),
                "nl", List.of("de nummerplaat van het voertuig", "de agendadienst die u kiest",
                        "noemt de eerste dienst en het model, nooit de nummerplaat"),
                "en", List.of("registration plate of the vehicle", "the calendar service you choose",
                        "names the first service and the model, never the registration plate"));
        for (Map.Entry<String, List<String>> langue : attendus.entrySet()) {
            String page = mvc.perform(get("/mes-rendez-vous/abonnement").param("lang", langue.getKey()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(page).as("langue %s", langue.getKey()).contains(langue.getValue());
        }
    }

    @Test
    @DisplayName("jeton mal formé : 404 et non 500")
    void jetonMalForme() throws Exception {
        mvc.perform(get("/agenda/{jeton}.ics", "trop-court").with(anonymous()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/agenda/{jeton}.ics", "A".repeat(42) + "!").with(anonymous()))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(username = "marie@exemple.be")
    @DisplayName("la suppression du compte efface les abonnements du membre")
    void suppressionDuCompte() throws Exception {
        creerParLeFormulaire();
        creerParLeFormulaire();

        assertThat(abonnements.supprimerDuMembre(marie.getId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM abonnement_agenda WHERE membre_id = ?",
                Integer.class, marie.getId())).isZero();
    }
}
