package be.autoservplus.vente.web;

import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.service.FactureService;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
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
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Rendu réel de l'écran d'historique contre le contexte Spring complet : c'est ici
 * qu'une clé i18n manquante ou une expression Thymeleaf fautive se voit, pas dans
 * le {@code @WebMvcTest} qui court-circuite le gabarit. Les requêtes fixent la
 * locale : MockMvc est anglophone par défaut.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(username = "marie@exemple.be")
@DisplayName("Ecran historique des commandes (integration)")
class HistoriqueCommandeTemplatesIT extends SocleIntegration {

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private CommandeRepository commandes;
    @Autowired private FactureService factures;
    /**
     * Même horloge que les services. Les dates de ces jeux d'essai en derivent au
     * lieu d'être écrites en dur : une commande datée d'un jour fixe finit par sortir
     * de la fenêtre de rétractation de quatorze jours, et le test devient rouge à une
     * date qui n'a rien à voir avec le code qu'il vérifie.
     */
    @Autowired private Clock horloge;

    private Utilisateur marie;

    /** Conclusion d'une commande assez récente pour rester rétractable (F30). */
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

    @Test
    @DisplayName("une commande facturee affiche son lien de telechargement")
    void afficheLeLienDeTelechargement() throws Exception {
        Commande commande = commandePayee("CMD-IT-HIST-0001");
        Facture facture = factures.emettrePourCommande(commande.getReference());

        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Mes commandes")))
                .andExpect(content().string(containsString("CMD-IT-HIST-0001")))
                .andExpect(content().string(containsString("Payée")))
                .andExpect(content().string(containsString(
                        "/factures/" + facture.getReference() + "/pdf")))
                .andExpect(content().string(containsString(
                        "Voir la facture " + facture.getNumero() + " (PDF)")));
    }

    @Test
    @DisplayName("une commande non facturee n'affiche aucun lien")
    void aucunLienSansFacture() throws Exception {
        Commande enAttente = commandes.saveAndFlush(new Commande("CMD-IT-HIST-0002", marie,
                new BigDecimal("10.00"), new BigDecimal("2.10"), new BigDecimal("12.10"),
                hier()));

        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(enAttente.getNumero())))
                .andExpect(content().string(containsString("En attente de paiement")))
                .andExpect(content().string(not(containsString("/factures/"))));
    }

    @Test
    @DisplayName("l'ecran est traduit : rien n'est en dur dans le gabarit")
    void ecranTraduit() throws Exception {
        commandePayee("CMD-IT-HIST-0003");

        mvc.perform(get("/commandes").locale(Locale.forLanguageTag("nl")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Mijn bestellingen")))
                .andExpect(content().string(containsString("Bedrag incl. btw")))
                // Lien permanent vers le modèle de formulaire, dans la langue de l'écran.
                .andExpect(content().string(containsString("Modelformulier voor herroeping")))
                .andExpect(content().string(not(containsString("Mes commandes"))));
    }

    @Test
    @DisplayName("une commande payee et recente propose la demande d'annulation (F30)")
    void proposeLaDemandeDAnnulation() throws Exception {
        // La colonne d'annulation vient du module rétractation, assemblee par le
        // contrôleur : ce test vérifie que la jointure du gabarit fonctionne, et que
        // le bouton n'apparaît que là où l'éligibilité est réelle.
        Commande commande = commandePayee("CMD-IT-HIST-0004");

        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Rétractation")))
                .andExpect(content().string(containsString(
                        "/commandes/" + commande.getReference() + "/annulation")))
                .andExpect(content().string(containsString("Renoncer au contrat ici")));
    }

    @Test
    @DisplayName("une commande de pièces conclue il y a trente jours propose toujours « Renoncer au contrat ici »")
    void piecesAncienneToujoursRetractable() throws Exception {
        // Le délai d'un bien court de la prise de possession, inconnue en base : le lien
        // ne disparaît pas au quinzième jour après la commande (VI.61/2 §1).
        Instant conclusion = horloge.instant().minus(Duration.ofDays(30));
        Commande commande = new Commande("CMD-IT-HIST-0030", marie, new BigDecimal("39.98"),
                new BigDecimal("8.40"), new BigDecimal("48.38"), conclusion);
        commande.confirmerPaiement(conclusion.plus(Duration.ofMinutes(5)));
        commande = commandes.saveAndFlush(commande);

        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "/commandes/" + commande.getReference() + "/annulation")))
                .andExpect(content().string(containsString("Renoncer au contrat ici")));
    }

    @Test
    @DisplayName("une commande non payee ne propose pas la demande d'annulation")
    void pasDAnnulationSansPaiement() throws Exception {
        // Rien à rembourser : proposer le bouton serait une promesse fausse.
        Commande enAttente = commandes.saveAndFlush(new Commande("CMD-IT-HIST-0005", marie,
                new BigDecimal("10.00"), new BigDecimal("2.10"), new BigDecimal("12.10"),
                hier()));

        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(
                        "/commandes/" + enAttente.getReference() + "/annulation"))));
    }

    @Test
    @DisplayName("échéance de paiement passée sans tentative ouverte : un message, plus de bouton")
    void delaiDePaiementDepasse() throws Exception {
        Commande echue = commandes.saveAndFlush(new Commande("CMD-IT-HIST-0007", marie,
                new BigDecimal("10.00"), new BigDecimal("2.10"), new BigDecimal("12.10"),
                horloge.instant().minus(Duration.ofMinutes(31))));

        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Délai de paiement dépassé")))
                .andExpect(content().string(not(containsString(
                        "/commande/" + echue.getReference() + "/payer"))));
        mvc.perform(get("/commandes/" + echue.getReference()).locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "Le délai de paiement de cette commande est dépassé")))
                .andExpect(content().string(not(containsString("/payer"))));
        mvc.perform(get("/commande/" + echue.getReference() + "/confirmation").locale(Locale.of("nl")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("De betalingstermijn van deze bestelling is verstreken")))
                .andExpect(content().string(not(containsString("/payer"))));
    }

    @Test
    @DisplayName("une commande en attente propose de reprendre son paiement")
    void proposeLaRepriseDuPaiement() throws Exception {
        // Le bouton de la page de confirmation ne sert qu'une fois : sans celui-ci,
        // un membre qui a fermé l'onglet ne pouvait plus payer nulle part.
        Commande enAttente = commandes.saveAndFlush(new Commande("CMD-IT-HIST-0006", marie,
                new BigDecimal("10.00"), new BigDecimal("2.10"), new BigDecimal("12.10"),
                horloge.instant().minus(Duration.ofMinutes(5))));

        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "/commande/" + enAttente.getReference() + "/payer")))
                .andExpect(content().string(containsString("Procéder au paiement")))
                // Plusieurs lignes peuvent attendre leur paiement : le bouton nomme
                // la commande qu'il paie, sinon les boutons sont indistinguables.
                .andExpect(content().string(containsString(
                        "Procéder au paiement de la commande " + enAttente.getNumero())));
    }

    @Test
    @DisplayName("une commande payee ne propose plus de la payer")
    void pasDeRepriseUneFoisPayee() throws Exception {
        // Reproposer le paiement à qui vient de payer invite à payer deux fois.
        Commande payee = commandePayee("CMD-IT-HIST-0007");

        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(
                        "/commande/" + payee.getReference() + "/payer"))));
    }

    @Test
    @DisplayName("sans commande, l'ecran le dit au lieu d'afficher un tableau vide")
    void historiqueVide() throws Exception {
        mvc.perform(get("/commandes").locale(Locale.FRENCH))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("aucune commande")));
    }
}
