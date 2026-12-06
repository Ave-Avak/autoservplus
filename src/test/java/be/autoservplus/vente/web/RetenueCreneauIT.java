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
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.support.CommandesDeTest;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.service.CommandeService;
import be.autoservplus.vente.service.ExpirationCommandesJob;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Retenue du créneau choisi pendant le paiement (V993) : prise au clic, tout ou rien,
 * une seule pour deux clients simultanés, gardée tant que la commande attend son paiement,
 * y compris après l'échéance RM-21 quand un paiement commencé est encore en cours, libérée
 * avec la commande annulée, cédée au rendez-vous au paiement, et le cas d'incident où le
 * paiement arrive après l'expiration sur un créneau pris entre-temps.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Retenue du créneau pendant le paiement (intégration)")
class RetenueCreneauIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final String MARIE = "marie.retenue@exemple.be";
    private static final String JEAN = "jean.retenue@exemple.be";
    private static final String ADMIN = "admin@autoservplus.be";

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CategorieRepository categories;
    @Autowired private PrestationRepository prestations;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private PanierService panierService;
    @Autowired private CommandeService commandeService;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private ExpirationCommandesJob echeance;
    @Autowired private FuseauGarage fuseau;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    private UUID golfDeMarie;
    private UUID clioDeMarie;
    private UUID poloDeJean;

    @BeforeEach
    void setUp() {
        transactions.executeWithoutResult(statut -> {
            Utilisateur marie = utilisateurs.findByEmail(MARIE).orElseGet(() -> utilisateurs.save(
                    MembresDeTest.membre(MARIE, "$2a$12$h", "Dupont", "Marie")));
            Utilisateur jean = utilisateurs.findByEmail(JEAN).orElseGet(() -> utilisateurs.save(
                    MembresDeTest.membre(JEAN, "$2a$12$h", "Martin", "Jean")));
            if (vehicules.findByMembre(MARIE).isEmpty()) {
                vehicules.save(new Vehicule(marie, "2-RET-%03d".formatted(COMPTEUR.getAndIncrement()),
                        "Volkswagen", "Golf", Motorisation.DIESEL));
                vehicules.save(new Vehicule(marie, "2-RET-%03d".formatted(COMPTEUR.getAndIncrement()),
                        "Renault", "Clio", Motorisation.ESSENCE));
            }
            if (vehicules.findByMembre(JEAN).isEmpty()) {
                vehicules.save(new Vehicule(jean, "2-RET-%03d".formatted(COMPTEUR.getAndIncrement()),
                        "Volkswagen", "Polo", Motorisation.ESSENCE));
            }
        });
        golfDeMarie = vehicule(MARIE, "Golf");
        clioDeMarie = vehicule(MARIE, "Clio");
        poloDeJean = vehicule(JEAN, "Polo");
        viderLesPaniers();
    }

    /** Aucune retenue ne survit au test : elle occuperait un poste pour les classes suivantes. */
    @AfterEach
    void libererLesRetenues() {
        jdbc.update("UPDATE retenue_creneau SET liberee_le = now(), motif_liberation = 'EXPIREE' WHERE liberee_le IS NULL");
        jdbc.update("UPDATE poste_atelier SET actif = TRUE, libelle = substring(libelle FROM 8) WHERE libelle LIKE 'IT-RET %'");
        viderLesPaniers();
    }

    private void viderLesPaniers() {
        jdbc.update("""
                DELETE FROM ligne_panier WHERE commande_id IS NULL AND panier_id IN (
                    SELECT p.id FROM panier p JOIN utilisateur u ON u.id = p.membre_id WHERE u.email IN (?, ?))""",
                MARIE, JEAN);
    }

    private UUID vehicule(String email, String modele) {
        return vehicules.findByMembre(email).stream().filter(v -> v.getModele().equals(modele))
                .findFirst().orElseThrow().getReference();
    }

    private Prestation prestation(String libelle) {
        return transactions.execute(statut -> {
            Categorie atelier = categories.findByCode("IT-RET-ATE").orElseGet(() -> categories.save(
                    new Categorie("IT-RET-ATE", "Entretien", TypeCategorie.SERVICE)));
            return prestations.save(new Prestation(atelier, "IT-RET-" + COMPTEUR.getAndIncrement(),
                    libelle, new BigDecimal("49.00"), 30));
        });
    }

    /**
     * Appel de service sous l'identité du membre. Une requête MockMvc avec {@code user(...)}
     * vide le contexte de sécurité du test en sortant : il est posé à chaque appel.
     */
    private <T> T commeMembre(String email, Supplier<T> appel) {
        List<SimpleGrantedAuthority> roles = List.of(new SimpleGrantedAuthority("ROLE_MEMBRE"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new User(email, "n/a", roles), "n/a", roles));
        try {
            return appel.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** Met une prestation au panier du membre, sur le véhicule donné. */
    private void auPanier(String email, String libelle, UUID vehicule) {
        UUID prestation = prestation(libelle).getReference();
        commeMembre(email, () -> panierService.ajouterService(email, prestation, 1));
        Long ligne = jdbc.queryForObject("""
                SELECT max(l.id) FROM ligne_panier l JOIN panier p ON p.id = l.panier_id
                JOIN utilisateur u ON u.id = p.membre_id WHERE u.email = ? AND l.commande_id IS NULL""",
                Long.class, email);
        commeMembre(email, () -> panierService.choisirVehicule(email, ligne, vehicule));
    }

    /** Premier créneau proposé au récapitulatif du membre pour ce véhicule. */
    private CreneauVue premierCreneau(String email, UUID vehicule) {
        LocalDate jour = LocalDate.now(fuseau.zone());
        for (int i = 0; i < 60; i++, jour = jour.plusDays(1)) {
            LocalDate ce = jour;
            List<CreneauVue> creneaux = commeMembre(email,
                    () -> commandeService.creneauxAuRecapitulatif(email, vehicule, ce, true));
            if (!creneaux.isEmpty()) {
                return creneaux.get(0);
            }
        }
        throw new AssertionError("Aucun créneau proposé au récapitulatif.");
    }

    /** Créneau proposé à ce membre, ce jour-là, à cette heure, ou rien. */
    private List<CreneauVue> proposesA(String email, UUID vehicule, String creneau) {
        LocalDate jour = Instant.parse(creneau).atZone(fuseau.zone()).toLocalDate();
        return commeMembre(email, () -> commandeService.creneauxAuRecapitulatif(email, vehicule, jour, true)).stream()
                .filter(c -> c.valeur().equals(creneau)).toList();
    }

    private MvcResult conclure(String email, String... vehiculesEtCreneaux) throws Exception {
        var requete = post("/commande").with(user(email).roles("MEMBRE")).with(csrf()).locale(Locale.FRENCH)
                .param("cgv", "true").param("renonciationVi53", "true");
        for (int i = 0; i < vehiculesEtCreneaux.length; i += 2) {
            requete.param("creneau-" + vehiculesEtCreneaux[i], vehiculesEtCreneaux[i + 1]);
        }
        return mvc.perform(requete).andReturn();
    }

    private UUID referenceDe(MvcResult resultat) {
        return UUID.fromString(CommandesDeTest.reference(resultat.getResponse().getRedirectedUrl(), jdbc));
    }

    private void payer(UUID commande) throws Exception {
        String chezLePrestataire = jdbc.queryForObject("SELECT p.reference_mollie FROM paiement p JOIN commande c "
                + "ON c.id = p.commande_id WHERE c.reference = ?", String.class, commande);
        prestataireFictif.programmerStatut(chezLePrestataire, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement").with(csrf()).param("id", chezLePrestataire))
                .andExpect(status().isOk());
    }

    /** Ne laisse qu'un poste actif : un créneau n'a plus qu'une place. Rétabli après chaque test. */
    private void unSeulPoste() {
        jdbc.update("UPDATE poste_atelier SET libelle = 'IT-RET ' || libelle, actif = FALSE "
                + "WHERE actif AND id <> (SELECT min(id) FROM poste_atelier WHERE actif)");
    }

    private List<String> retenuesDe(UUID commande) {
        return jdbc.queryForList("""
                SELECT coalesce(r.motif_liberation, 'ACTIVE') FROM retenue_creneau r JOIN commande c ON c.id = r.commande_id
                WHERE c.reference = ? ORDER BY r.id""", String.class, commande);
    }

    private int rendezVousDe(UUID commande) {
        return jdbc.queryForObject("""
                SELECT count(DISTINCT rs.rdv_id) FROM rdv_service rs JOIN ligne_panier lp ON lp.id = rs.ligne_panier_id
                JOIN commande c ON c.id = lp.commande_id WHERE c.reference = ?""", Integer.class, commande);
    }

    @Test
    @DisplayName("au clic, le créneau est retenu pour le client : il sort des disponibilités des autres, la page dit l'échéance de 30 minutes")
    void retenuAuClic() throws Exception {
        auPanier(MARIE, "Vidange retenue au clic", golfDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        auPanier(JEAN, "Vidange de Jean", poloDeJean);
        int placesPourJean = proposesA(JEAN, poloDeJean, choisi.valeur()).get(0).postesLibres();

        UUID commande = referenceDe(conclure(MARIE, golfDeMarie.toString(), choisi.valeur()));

        assertThat(retenuesDe(commande)).containsExactly("ACTIVE");
        // Sa date d'expiration n'est qu'une borne, la limite haute de 95 minutes : la retenue
        // suit la commande, que l'échéance ou la limite annulent.
        assertThat(jdbc.queryForObject("""
                SELECT extract(epoch FROM r.expire_le - now()) / 60 FROM retenue_creneau r
                JOIN commande c ON c.id = r.commande_id WHERE c.reference = ?""", Double.class, commande))
                .isBetween(93.0, 95.0);
        List<CreneauVue> pourJean = proposesA(JEAN, poloDeJean, choisi.valeur());
        assertThat(pourJean.isEmpty() ? 0 : pourJean.get(0).postesLibres()).isEqualTo(placesPourJean - 1);
        mvc.perform(get("/commande/{ref}/confirmation", commande).with(user(MARIE).roles("MEMBRE")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Créneau réservé pour vous jusqu&#39;à "
                        + jdbc.queryForObject("SELECT date_commande FROM commande WHERE reference = ?", Timestamp.class, commande)
                        .toInstant().plus(ExpirationCommandesJob.DELAI_PAIEMENT).atZone(fuseau.zone())
                        .format(DateTimeFormatter.ofPattern("HH:mm")))));
    }

    @Test
    @DisplayName("paiement reçu pendant la retenue : le rendez-vous prend le créneau, la retenue lui cède la place")
    void payePendantLaRetenue() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange payée à temps", golfDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        UUID commande = referenceDe(conclure(MARIE, golfDeMarie.toString(), choisi.valeur()));

        payer(commande);

        assertThat(rendezVousDe(commande)).isEqualTo(1);
        assertThat(retenuesDe(commande)).containsExactly("PAYEE");
    }

    @Test
    @DisplayName("deux véhicules : si un seul créneau ne peut être retenu, aucun ne l'est et la commande n'est pas conclue")
    void toutOuRien() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange de la Golf", golfDeMarie);
        auPanier(MARIE, "Vidange de la Clio", clioDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        Integer avant = jdbc.queryForObject("SELECT count(*) FROM commande", Integer.class);

        // Les deux véhicules visent le même créneau d'un atelier à une place.
        MvcResult resultat = conclure(MARIE, golfDeMarie.toString(), choisi.valeur(),
                clioDeMarie.toString(), choisi.valeur());

        assertThat(resultat.getResponse().getStatus()).isEqualTo(200);
        assertThat(resultat.getResponse().getContentAsString()).contains("être pris");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commande", Integer.class)).isEqualTo(avant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM retenue_creneau r JOIN utilisateur u ON u.id = r.membre_id "
                + "WHERE u.email = ? AND r.liberee_le IS NULL", Integer.class, MARIE)).isZero();
    }

    @Test
    @DisplayName("deux clients cliquent au même instant sur la même place : un seul obtient la retenue")
    void deuxClientsSimultanes() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange simultanée de Marie", golfDeMarie);
        auPanier(JEAN, "Vidange simultanée de Jean", poloDeJean);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        assertThat(proposesA(JEAN, poloDeJean, choisi.valeur())).isNotEmpty();

        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService deux = Executors.newFixedThreadPool(2);
        try {
            List<Callable<MvcResult>> clics = List.of(
                    () -> { depart.await(); return conclure(MARIE, golfDeMarie.toString(), choisi.valeur()); },
                    () -> { depart.await(); return conclure(JEAN, poloDeJean.toString(), choisi.valeur()); });
            List<Future<MvcResult>> enCours = new ArrayList<>();
            clics.forEach(clic -> enCours.add(deux.submit(clic)));
            depart.countDown();
            List<Integer> statuts = new ArrayList<>();
            for (Future<MvcResult> clic : enCours) {
                statuts.add(clic.get(60, TimeUnit.SECONDS).getResponse().getStatus());
            }

            assertThat(statuts).containsExactlyInAnyOrder(302, 200);
        } finally {
            deux.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM retenue_creneau WHERE liberee_le IS NULL AND debut = ?",
                Integer.class, Timestamp.from(Instant.parse(choisi.valeur())))).isEqualTo(1);
    }

    @Test
    @DisplayName("paiement arrivé après l'expiration, créneau encore libre : le rendez-vous se crée normalement")
    void payeApresExpirationCreneauLibre() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange payée en retard", golfDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        UUID commande = referenceDe(conclure(MARIE, golfDeMarie.toString(), choisi.valeur()));
        expirer(commande);

        payer(commande);

        assertThat(rendezVousDe(commande)).isEqualTo(1);
        assertThat(retenuesDe(commande)).containsExactly("PAYEE");
    }

    @Test
    @DisplayName("incident : paiement arrivé après l'expiration sur un créneau pris entre-temps, commande à planifier, client prévenu, badge au garage")
    void payeApresExpirationCreneauPris() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange au créneau repris", golfDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        UUID commande = referenceDe(conclure(MARIE, golfDeMarie.toString(), choisi.valeur()));
        expirer(commande);
        auPanier(JEAN, "Vidange de Jean sur la place libérée", poloDeJean);
        assertThat(proposesA(JEAN, poloDeJean, choisi.valeur())).isNotEmpty();
        UUID deJean = referenceDe(conclure(JEAN, poloDeJean.toString(), choisi.valeur()));
        assertThat(retenuesDe(deJean)).containsExactly("ACTIVE");

        payer(commande);

        assertThat(rendezVousDe(commande)).isZero();
        assertThat(retenuesDe(commande)).containsExactly("EXPIREE");
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande))
                .isEqualTo("PAYEE");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN utilisateur u ON u.id = n.membre_id
                WHERE u.email = ? AND n.type = 'CRENEAU_PRIS_AVEC_RETRACTATION' AND n.corps = (SELECT numero FROM commande WHERE reference = ?)""",
                Integer.class, MARIE, commande)).isEqualTo(1);
        mvc.perform(get("/admin/commandes-a-planifier").with(user(ADMIN).roles("ADMINISTRATEUR")).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Créneau choisi perdu")));
    }

    /** La commande a été conclue il y a {@code minutes} minutes : l'échéance ou la limite haute sont passées. */
    private void concluIlYA(UUID commande, int minutes) {
        jdbc.update("UPDATE commande SET date_commande = now() - make_interval(mins => ?) WHERE reference = ?",
                minutes, commande);
    }

    private String chezLePrestataire(UUID commande) {
        return jdbc.queryForObject("SELECT p.reference_mollie FROM paiement p JOIN commande c "
                + "ON c.id = p.commande_id WHERE c.reference = ?", String.class, commande);
    }

    private String statutDe(UUID commande) {
        return jdbc.queryForObject("SELECT statut FROM commande WHERE reference = ?", String.class, commande);
    }

    @Test
    @DisplayName("paiement non annulable commencé avant l'échéance, réglé après : le rendez-vous prend le créneau retenu")
    void nonAnnulableRegleApresLEcheance() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange réglée à la 45e minute", golfDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        UUID commande = referenceDe(conclure(MARIE, golfDeMarie.toString(), choisi.valeur()));
        prestataireFictif.programmerAnnulable(chezLePrestataire(commande), false);
        concluIlYA(commande, 45);

        echeance.annulerLesCommandesExpirees();

        // L'échéance est passée, mais le paiement commencé est honoré : la commande attend,
        // et le créneau reste retenu, hors des disponibilités des autres.
        assertThat(statutDe(commande)).isEqualTo("EN_ATTENTE_PAIEMENT");
        assertThat(retenuesDe(commande)).containsExactly("ACTIVE");
        auPanier(JEAN, "Vidange de Jean pendant l'attente", poloDeJean);
        assertThat(proposesA(JEAN, poloDeJean, choisi.valeur())).isEmpty();

        payer(commande);

        assertThat(statutDe(commande)).isEqualTo("PAYEE");
        assertThat(rendezVousDe(commande)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT r.debut FROM rdv r JOIN rdv_service rs ON rs.rdv_id = r.id
                JOIN ligne_panier l ON l.id = rs.ligne_panier_id JOIN commande c ON c.id = l.commande_id
                WHERE c.reference = ?""", Timestamp.class, commande).toInstant()).isEqualTo(Instant.parse(choisi.valeur()));
        assertThat(retenuesDe(commande)).containsExactly("PAYEE");
    }

    @Test
    @DisplayName("paiement non annulable qui expire chez le prestataire après l'échéance : commande annulée, créneau libéré")
    void nonAnnulableQuiExpire() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange au paiement expiré", golfDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        UUID commande = referenceDe(conclure(MARIE, golfDeMarie.toString(), choisi.valeur()));
        String tentative = chezLePrestataire(commande);
        prestataireFictif.programmerAnnulable(tentative, false);
        concluIlYA(commande, 31);
        echeance.annulerLesCommandesExpirees();
        assertThat(retenuesDe(commande)).containsExactly("ACTIVE");

        prestataireFictif.programmerStatut(tentative, StatutPaiement.EXPIRE);
        echeance.annulerLesCommandesExpirees();

        assertThat(statutDe(commande)).isEqualTo("ANNULEE");
        assertThat(retenuesDe(commande)).containsExactly("EXPIREE");
        auPanier(JEAN, "Vidange de Jean sur le créneau rendu", poloDeJean);
        assertThat(proposesA(JEAN, poloDeJean, choisi.valeur())).isNotEmpty();
    }

    @Test
    @DisplayName("échéance sans tentative ouverte : commande annulée, créneau libéré")
    void echeanceSansTentative() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange jamais payée", golfDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        UUID commande = referenceDe(conclure(MARIE, golfDeMarie.toString(), choisi.valeur()));
        // Le paiement n'est jamais parti chez le prestataire.
        jdbc.update("UPDATE paiement SET reference_mollie = NULL WHERE commande_id = "
                + "(SELECT id FROM commande WHERE reference = ?)", commande);
        concluIlYA(commande, 31);

        echeance.annulerLesCommandesExpirees();

        assertThat(statutDe(commande)).isEqualTo("ANNULEE");
        assertThat(retenuesDe(commande)).containsExactly("EXPIREE");
        auPanier(JEAN, "Vidange de Jean après l'annulation", poloDeJean);
        assertThat(proposesA(JEAN, poloDeJean, choisi.valeur())).isNotEmpty();
    }

    @Test
    @DisplayName("limite haute de 95 minutes atteinte, paiement toujours ouvert : commande annulée, créneau libéré")
    void limiteHauteAtteinte() throws Exception {
        unSeulPoste();
        auPanier(MARIE, "Vidange au paiement sans fin", golfDeMarie);
        CreneauVue choisi = premierCreneau(MARIE, golfDeMarie);
        UUID commande = referenceDe(conclure(MARIE, golfDeMarie.toString(), choisi.valeur()));
        prestataireFictif.programmerAnnulable(chezLePrestataire(commande), false);
        concluIlYA(commande, 96);

        echeance.annulerLesCommandesExpirees();

        assertThat(statutDe(commande)).isEqualTo("ANNULEE");
        assertThat(retenuesDe(commande)).containsExactly("EXPIREE");
        // La tentative reste ouverte de notre côté : un règlement tardif est reconnu (V64).
        assertThat(jdbc.queryForObject("SELECT p.statut FROM paiement p JOIN commande c ON c.id = p.commande_id "
                + "WHERE c.reference = ?", String.class, commande)).isEqualTo("INITIE");
    }

    /** La retenue de la commande arrive à son terme, comme si l'heure était passée. */
    private void expirer(UUID commande) {
        jdbc.update("""
                UPDATE retenue_creneau r SET created_at = now() - interval '2 hours', expire_le = now() - interval '1 minute'
                FROM commande c WHERE c.id = r.commande_id AND c.reference = ?""", commande);
    }
}
