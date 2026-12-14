package be.autoservplus.rgpd.service;

import be.autoservplus.support.CommandesDeTest;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.devis.service.DevisService;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.service.FactureService;
import be.autoservplus.facturation.service.PdfFactureService;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.messagerie.service.MessagerieService;
import be.autoservplus.notification.domain.Notification;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.notification.repository.NotificationRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.PosteAtelierRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.reservation.service.VehiculeService;
import be.autoservplus.rgpd.repository.VehiculeAnonymisationRepository;
import be.autoservplus.support.MembresDeTest;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.ExpirationCommandesJob;
import be.autoservplus.vente.service.PrestatairePaiementFictif;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Suppression de compte contre une vraie base (F23) : c'est ici que se vérifient les
 * points qu'aucun test unitaire ne peut voir, les documents comptables restent
 * intacts, le balayage des colonnes d'audit porte réellement, la ligne anonymisée
 * reste jointe malgré le {@code @SQLRestriction}, et l'ancienne adresse redevient
 * libre.
 *
 * <p>Volontairement <b>sans</b> {@code @Transactional} de classe : la facture naît
 * d'un listener AFTER_COMMIT et le balayage est une fonction native. Une transaction
 * englobante rollbackee ne prouverait rien. Conséquence : les données restent en base
 * du conteneur, d'où les adresses uniques par test.</p>
 *
 * <p>Ce fichier n'exerce que le <b>service</b> : ce qui passe par le contrôleur (le
 * refus sans confirmation, l'impossibilité de viser le compte d'autrui, la révocation
 * de session) vit dans {@code SuppressionCompteWebIT}. La séparation n'est pas
 * cosmétique : elle laisse ce fichier compiler et passer sans la couche web, donc
 * prouver l'anonymisation dans le commit qui la livre.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Suppression de compte (integration)")
class SuppressionCompteIT extends SocleIntegration {

    private static final AtomicInteger COMPTEUR = new AtomicInteger(1);
    private static final String MOT_DE_PASSE = "MonMotDePasse2026!";
    private static final String MEMBRE = "ROLE_MEMBRE";

    @Autowired private MockMvc mvc;
    @Autowired private UtilisateurRepository utilisateurs;
    @Autowired private VehiculeRepository vehicules;
    @Autowired private CategorieRepository categories;
    @Autowired private PieceRepository pieces;
    @Autowired private PanierService panierService;
    @Autowired private FactureService factures;
    @Autowired private PdfFactureService pdfFactures;
    @Autowired private SuppressionCompteService suppression;
    @Autowired private DevisService devisService;
    @Autowired private MessagerieService messagerie;
    @Autowired private NotificationRepository notifications;
    @Autowired private PrestatairePaiementFictif prestataireFictif;
    @Autowired private PasswordEncoder encodeur;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PosteAtelierRepository postes;
    @Autowired private PrestationRepository prestations;
    @Autowired private RdvRepository rendezVous;
    @Autowired private VehiculeService vehiculeService;
    @Autowired private ExpirationCommandesJob expiration;

    // --- montage ------------------------------------------------------------------------

    /** Membre neuf, adresse unique : la classe ne rollbacke pas. */
    private Utilisateur membre() {
        String email = "membre-" + COMPTEUR.getAndIncrement() + "@exemple.be";
        return transactions.execute(statut -> {
            Utilisateur nouveau = MembresDeTest.membre(email, encodeur.encode(MOT_DE_PASSE),
                    "Dupont", "Marie");
            nouveau.setTelephone("+32 470 12 34 56");
            nouveau.setRue("Rue de la Loi");
            nouveau.setCodePostal("1000");
            nouveau.setLocalite("Bruxelles");
            nouveau.confirmerAdresseEmail();
            return utilisateurs.saveAndFlush(nouveau);
        });
    }

    private Vehicule vehicule(Utilisateur proprietaire, String plaque) {
        return executerEn(proprietaire.getEmail(), () -> vehicules.saveAndFlush(
                new Vehicule(proprietaire, plaque, "VW", "Golf", Motorisation.DIESEL)));
    }

    private Piece piece() {
        Categorie categorie = transactions.execute(statut -> categories.findByCode("IT-SUP-CAT")
                .orElseGet(() -> categories.save(
                        new Categorie("IT-SUP-CAT", "Pieces", TypeCategorie.PIECE))));
        return transactions.execute(statut -> {
            Piece piece = new Piece(categorie, "IT-SUP-" + COMPTEUR.getAndIncrement(),
                    "Piece de test", new BigDecimal("19.99"));
            piece.setTauxTva(new BigDecimal("21.00"));
            piece.setQuantiteStock(50);
            return pieces.save(piece);
        });
    }

    /** Panier, commande, paiement confirmé : la commande ressort PAYEE et facturée. */
    private UUID commandePayee(Utilisateur acheteur) throws Exception {
        Piece piece = piece();
        executerEn(acheteur.getEmail(), () -> {
            panierService.ajouterPiece(acheteur.getEmail(), piece.getReference(), 2);
            return null;
        });
        String redirection = mvc.perform(post("/commande").with(user(acheteur.getEmail()))
                        .with(csrf()).param("cgv", "true"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        UUID reference = UUID.fromString(
                CommandesDeTest.reference(redirection, jdbc));

        String paiement = mvc.perform(post("/commande/{ref}/payer", reference)
                        .with(user(acheteur.getEmail())).with(csrf()))
                .andExpect(redirectedUrlPattern("/paiement-fictif/*"))
                .andReturn().getResponse().getRedirectedUrl();
        String referencePrestataire = paiement.substring(paiement.lastIndexOf('/') + 1);
        prestataireFictif.programmerStatut(referencePrestataire, StatutPaiement.REUSSI);
        mvc.perform(post("/webhooks/paiement").with(anonymous())
                .param("id", referencePrestataire)).andExpect(status().isOk());
        return reference;
    }

    private void supprimer(Utilisateur compte) {
        executerEn(compte.getEmail(), () -> {
            suppression.supprimer(compte.getEmail(), MOT_DE_PASSE, "SUPPRIMER");
            return null;
        });
    }

    private Utilisateur recharger(Long id) {
        return transactions.execute(statut -> utilisateurs.findById(id).orElseThrow());
    }

    // --- scenarios ----------------------------------------------------------------------

    @Test
    @DisplayName("rendez-vous à venir annulé, panier vidé, IP sans commande effacée, textes et retraits neutralisés")
    void rendezVousPanierConsentementsEtTextes() {
        Utilisateur marie = membre();
        Vehicule golf = vehicule(marie, "1-SUP-" + COMPTEUR.getAndIncrement());
        PosteAtelier poste = transactions.execute(statut -> postes.save(new PosteAtelier("Pont suppression " + marie.getId())));
        Prestation vidange = transactions.execute(statut -> prestations.findByActifTrueOrderByLibelleAsc().get(0));
        Instant debut = Instant.now().plus(Duration.ofDays(3)).truncatedTo(ChronoUnit.HOURS);
        Long rdv = executerEn(marie.getEmail(), () -> {
            Rdv nouveau = new Rdv("RDV-SUP-" + marie.getId(), marie, golf, poste, debut, Duration.ofMinutes(60),
                    List.of(vidange), "Je passerai avec ma fille Julie");
            nouveau.confirmer(Instant.now());
            return rendezVous.saveAndFlush(nouveau).getId();
        });
        Piece piece = piece();
        executerEn(marie.getEmail(), () -> panierService.ajouterPiece(marie.getEmail(), piece.getReference(), 1));
        Long commande = jdbc.queryForObject("""
                INSERT INTO commande (numero, membre_id, statut, montant_htva, montant_tva, montant_tvac,
                                      motif_annulation, date_annulation)
                VALUES (?, ?, 'ANNULEE', 10, 2.10, 12.10, 'TIMEOUT_PAIEMENT', now()) RETURNING id""",
                Long.class, "CMD-SUP-" + marie.getId(), marie.getId());
        jdbc.update("""
                INSERT INTO consentement (utilisateur_id, type_document, version_acceptee, accorde, date_consentement,
                                          adresse_ip, commande_id)
                VALUES (?, 'COOKIES_ANALYTIQUE', 'v1', TRUE, now(), '198.51.100.7', NULL),
                       (?, 'CGV', 'CGV-2026-04', TRUE, now(), '198.51.100.7', ?)""",
                marie.getId(), marie.getId(), commande);
        Vehicule retiree = vehicule(marie, "1-RET-" + COMPTEUR.getAndIncrement());
        jdbc.update("UPDATE vehicule SET deleted_at = now(), deleted_by = ? WHERE id = ?", marie.getEmail(), retiree.getId());
        // Un dossier annulé pour historique : le véhicule retiré est anonymisé, et non supprimé
        // physiquement, et son deleted_by porte encore l'adresse du membre.
        jdbc.update("INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva) VALUES (?, ?, 'ANNULEE', 0)",
                "INT-RET-" + retiree.getId(), retiree.getId());

        supprimer(marie);

        assertThat(jdbc.queryForMap("SELECT statut, commentaire, motif_refus, origine_annulation FROM rdv WHERE id = ?", rdv))
                .containsEntry("statut", "ANNULE").containsEntry("commentaire", null).containsEntry("motif_refus", null)
                .containsEntry("origine_annulation", "SUPPRESSION_COMPTE");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM ligne_panier l JOIN panier p ON p.id = l.panier_id
                WHERE p.membre_id = ? AND l.commande_id IS NULL""", Long.class, marie.getId()))
                .as("panier vidé").isZero();
        assertThat(jdbc.queryForObject("SELECT adresse_ip FROM consentement WHERE utilisateur_id = ? AND commande_id IS NULL",
                String.class, marie.getId())).as("IP d'un choix de cookies effacée").isNull();
        assertThat(jdbc.queryForObject("SELECT adresse_ip FROM consentement WHERE utilisateur_id = ? AND commande_id = ?",
                String.class, marie.getId(), commande)).as("IP de la preuve du contrat gardée").isEqualTo("198.51.100.7");
        assertThat(jdbc.queryForObject("SELECT deleted_by FROM vehicule WHERE id = ?", String.class, retiree.getId()))
                .as("adresse du membre effacée du véhicule retiré").isNotEqualTo(marie.getEmail());
    }

    @Test
    @DisplayName("une plaque qui commence par ANON- est refusée à la saisie : elle est réservée à l'anonymisation")
    void plaqueReservee() {
        Utilisateur paul = membre();
        assertThatThrownBy(() -> executerEn(paul.getEmail(), () ->
                        vehiculeService.ajouter(paul.getEmail(), "ANON-57", "VW", "Golf", Motorisation.DIESEL, null, null, null)))
                .isInstanceOf(RefusTraduit.class);
    }

    @Test
    @DisplayName("le compte est vide de toute donnee personnelle et l'acces est mort")
    void anonymisationDuCompte() {
        Utilisateur marie = membre();
        String adresseReelle = marie.getEmail();

        supprimer(marie);

        Utilisateur apres = recharger(marie.getId());
        assertThat(apres.getEmail()).isEqualTo("anonyme-" + marie.getId() + "@supprime.invalid");
        assertThat(apres.nomComplet()).isEqualTo("Client supprimé");
        assertThat(apres.getTelephone()).isNull();
        assertThat(apres.getRue()).isNull();
        assertThat(apres.getLocalite()).isNull();
        assertThat(apres.getStatut()).isEqualTo(StatutUtilisateur.SUPPRIME);
        assertThat(apres.getAnonymiseLe()).isNotNull();
        // L'ancien mot de passe ne connecte plus, et la vérification refuse
        // proprement : le hachage reste un BCrypt valide.
        assertThat(encodeur.matches(MOT_DE_PASSE, apres.getMotDePasseHache())).isFalse();
        assertThat(utilisateurs.findByEmail(adresseReelle)).isEmpty();
    }

    /**
     * Le motif d'une modification faite par l'administrateur peut citer la nouvelle
     * adresse : il est remplacé par le marqueur. Les valeurs sont vidées, le champ,
     * l'auteur et la date restent, et la ligne du titulaire garde son motif nul.
     */
    @Test
    @DisplayName("l'historique du compte : valeurs vidées, motif remplacé par le marqueur")
    void historiqueDuCompteAnonymise() {
        Utilisateur marie = membre();
        Utilisateur chef = transactions.execute(statut -> utilisateurs.saveAndFlush(new Utilisateur(
                "chef-suppression-" + COMPTEUR.getAndIncrement() + "@exemple.be",
                encodeur.encode(MOT_DE_PASSE), "Garage", "Chef", TypeUtilisateur.ADMINISTRATEUR)));
        jdbc.update("""
                INSERT INTO historique_modification_compte
                    (utilisateur_id, champ, valeur_avant, valeur_apres, horodatage, auteur_id, motif)
                VALUES (?, 'RUE', 'Rue de la Loi', 'Rue Haute', now(), ?, 'Appel : nouvelle adresse Rue Haute')
                """, marie.getId(), chef.getId());
        jdbc.update("""
                INSERT INTO historique_modification_compte
                    (utilisateur_id, champ, valeur_avant, valeur_apres, horodatage, auteur_id)
                VALUES (?, 'TELEPHONE', '+32 470 12 34 56', '+32 470 65 43 21', now(), ?)
                """, marie.getId(), marie.getId());

        supprimer(marie);

        List<Map<String, Object>> lignes = jdbc.queryForList("""
                SELECT champ, valeur_avant, valeur_apres, auteur_id, motif, horodatage
                FROM historique_modification_compte WHERE utilisateur_id = ? ORDER BY champ
                """, marie.getId());
        assertThat(lignes).hasSize(2);
        assertThat(lignes).allSatisfy(ligne -> {
            assertThat(ligne.get("valeur_avant")).isNull();
            assertThat(ligne.get("valeur_apres")).isNull();
            assertThat(ligne.get("horodatage")).isNotNull();
        });
        assertThat(lignes.get(0)).containsEntry("champ", "RUE")
                .containsEntry("auteur_id", chef.getId())
                .containsEntry("motif", Utilisateur.MARQUEUR_ANONYME);
        assertThat(lignes.get(1)).containsEntry("champ", "TELEPHONE")
                .containsEntry("auteur_id", marie.getId());
        assertThat(lignes.get(1).get("motif")).isNull();
    }

    @Test
    @DisplayName("la ligne reste jointe : deleted_at vide, le compte est encore lisible")
    void ligneNonMasquee() {
        Utilisateur marie = membre();

        supprimer(marie);

        // Le piège du @SQLRestriction : renseigner deleted_at masquerait la ligne de
        // toutes les requêtes, et une facture conservée ne pourrait plus résoudre son
        // titulaire. findById passe par la restriction : s'il rend la ligne, elle
        // n'est pas masquée.
        assertThat(jdbc.queryForObject(
                "SELECT deleted_at FROM utilisateur WHERE id = ?", Object.class, marie.getId()))
                .isNull();
        Optional<Utilisateur> relue =
                transactions.execute(s -> utilisateurs.findById(marie.getId()));
        assertThat(relue).isPresent();
    }

    @Test
    @DisplayName("les documents comptables sont INTACTS : montants, numero, chemin PDF")
    void documentsComptablesIntacts() throws Exception {
        Utilisateur marie = membre();
        UUID commande = commandePayee(marie);
        Facture facture = transactions.execute(s -> factures.factureDe(commande).orElseThrow());
        String numeroAvant = facture.getNumero();
        BigDecimal montantAvant = facture.getMontantTvac();

        supprimer(marie);

        // Article 17.3.b : l'obligation de conservation (art. 60 Code TVA) prime sur
        // l'effacement pour ces documents précis. Rien n'est régénéré, rien n'est
        // réécrit.
        assertThat(jdbc.queryForObject("SELECT numero FROM facture WHERE id = ?",
                String.class, facture.getId())).isEqualTo(numeroAvant);
        // L'instantané du client (V61) reste tel qu'émis : la facture doit porter
        // l'identité du client pendant toute sa conservation (art. 17.3.b RGPD).
        assertThat(jdbc.queryForObject("SELECT client_nom FROM facture WHERE id = ?",
                String.class, facture.getId())).isEqualTo("Dupont");
        assertThat(jdbc.queryForObject("SELECT client_rue FROM facture WHERE id = ?",
                String.class, facture.getId())).isEqualTo("Rue de la Loi");
        assertThat(jdbc.queryForObject("SELECT montant_tvac FROM facture WHERE id = ?",
                BigDecimal.class, facture.getId())).isEqualByComparingTo(montantAvant);
        // La commande garde ses montants. Seule la ligne utilisateur a changé.
        assertThat(jdbc.queryForObject("SELECT montant_tvac FROM commande WHERE reference = ?",
                BigDecimal.class, commande)).isEqualByComparingTo(montantAvant);
    }

    @Test
    @DisplayName("la facture d'un compte anonymise resout son titulaire en « Client supprime »")
    void factureAfficheClientSupprime() throws Exception {
        Utilisateur marie = membre();
        UUID commande = commandePayee(marie);
        Facture facture = transactions.execute(s -> factures.factureDe(commande).orElseThrow());

        supprimer(marie);

        // La relation ne casse pas et n'affiche pas un vide : c'est tout l'intérêt
        // d'avoir laissé la ligne vivante.
        String titulaire = transactions.execute(s -> factures.pourMembre(
                facture.getReference(),
                "anonyme-" + marie.getId() + "@supprime.invalid").getMembre().nomComplet());
        assertThat(titulaire).isEqualTo("Client supprimé");
    }

    /**
     * Depuis l'instantané client (V61), la facture garde le nom et l'adresse figés à son
     * émission, même régénérée après la suppression du compte : elle doit porter
     * l'identité du client pendant toute sa conservation (art. 17.3.b RGPD, Code TVA
     * art. 60). La langue du document est elle aussi celle de l'émission : celle du
     * membre à la conclusion de la commande, bornée par le siège du garage, ici
     * Bruxelles, qui admet le néerlandais.
     */
    @Test
    @DisplayName("la facture régénérée après anonymisation garde l'identité figée, dans la langue d'émission")
    void factureRegenereeGardeLInstantane() throws Exception {
        Utilisateur marie = membre();
        transactions.executeWithoutResult(statut -> {
            Utilisateur relue = utilisateurs.findById(marie.getId()).orElseThrow();
            relue.setLangue(Langue.nl);
            utilisateurs.saveAndFlush(relue);
        });
        UUID commande = commandePayee(marie);
        Facture facture = transactions.execute(s -> factures.factureDe(commande).orElseThrow());

        supprimer(marie);

        byte[] pdf = transactions.execute(s -> pdfFactures.pdfDe(
                factures.pourMembre(facture.getReference(),
                        "anonyme-" + marie.getId() + "@supprime.invalid")));
        assertThat(pdf).startsWith("%PDF".getBytes());
        String texte = texteDe(pdf);
        assertThat(texte)
                .contains("Marie Dupont", "Rue de la Loi")
                .doesNotContain("Verwijderde klant")
                .doesNotContain("Client supprim");
        assertThat(jdbc.queryForObject("SELECT langue_document FROM facture WHERE id = ?",
                String.class, facture.getId())).isEqualTo("nl");
    }

    /** Texte de la première page, flux de contenu decompresse. */
    private static String texteDe(byte[] pdf) throws Exception {
        PdfReader lecteur = new PdfReader(pdf);
        try {
            return new PdfTextExtractor(lecteur).getTextFromPage(1);
        } finally {
            lecteur.close();
        }
    }

    @Test
    @DisplayName("les colonnes d'audit ne contiennent plus l'adresse reelle")
    void tracesDAuditBalayees() throws Exception {
        Utilisateur marie = membre();
        String adresseReelle = marie.getEmail();
        vehicule(marie, "1-SUP-" + marie.getId());
        commandePayee(marie);

        // Avant : JpaAuditingConfig a bien écrit l'adresse en clair.
        assertThat(compterOccurrences(adresseReelle)).isPositive();

        supprimer(marie);

        // Après : plus une seule occurrence, dans AUCUNE table du schéma.
        assertThat(compterOccurrences(adresseReelle))
                .as("Un effacement qui laisse l identifiant de connexion en clair n en est pas un")
                .isZero();
    }

    /** Occurrences de l'adresse dans toutes les colonnes d'audit du schéma. */
    private long compterOccurrences(String adresse) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(n), 0) FROM (
                    SELECT (SELECT count(*) FROM vehicule    WHERE created_by = ? OR updated_by = ?) AS n
                    UNION ALL SELECT (SELECT count(*) FROM commande     WHERE created_by = ? OR updated_by = ?)
                    UNION ALL SELECT (SELECT count(*) FROM paiement     WHERE created_by = ? OR updated_by = ?)
                    UNION ALL SELECT (SELECT count(*) FROM panier       WHERE created_by = ? OR updated_by = ?)
                    UNION ALL SELECT (SELECT count(*) FROM ligne_panier WHERE created_by = ? OR updated_by = ?)
                    UNION ALL SELECT (SELECT count(*) FROM consentement WHERE created_by = ? OR updated_by = ?)
                    UNION ALL SELECT (SELECT count(*) FROM utilisateur  WHERE created_by = ? OR updated_by = ?)
                ) t
                """, Long.class, adresse, adresse, adresse, adresse, adresse, adresse,
                adresse, adresse, adresse, adresse, adresse, adresse, adresse, adresse);
    }

    @Test
    @DisplayName("APRES COMMIT, la propre ligne du membre ne porte plus son adresse")
    void propreLignePostCommit() {
        Utilisateur marie = membre();
        String adresseReelle = marie.getEmail();
        String jeton = "anonyme-" + marie.getId() + "@supprime.invalid";

        supprimer(marie);

        // Le point délicat : l'audit JPA pose updated_by au flush. Si le balayage
        // passait AVANT ce flush, ou si un re-tampon survenait au commit, l'adresse
        // réapparaîtrait sur la ligne même qu'on vient de vider. L'assertion porte
        // donc sur l'état en base APRES commit, lu en SQL brut : la lire par
        // l'entité ne prouverait rien, le cache de session pouvant la masquer.
        assertThat(jdbc.queryForObject(
                "SELECT updated_by FROM utilisateur WHERE id = ?", String.class, marie.getId()))
                .isNotEqualTo(adresseReelle)
                .isEqualTo(jeton);
        assertThat(jdbc.queryForObject(
                "SELECT created_by FROM utilisateur WHERE id = ?", String.class, marie.getId()))
                .isNotEqualTo(adresseReelle);
    }

    @Test
    @DisplayName("les traces d'audit portent le jeton resoluble, jamais NULL")
    void jetonPlutotQueNull() {
        Utilisateur marie = membre();
        String jeton = "anonyme-" + marie.getId() + "@supprime.invalid";
        vehicule(marie, "1-SUP-" + COMPTEUR.getAndIncrement());

        supprimer(marie);

        // Les colonnes d'audit sont nullables : NULL passerait. Le jeton est préféré
        // parce qu'il reste résoluble : savoir QUE la ligne a été créée par le compte
        // 42, désormais anonymisé, est encore de la traçabilité. Un NULL la perdrait.
        assertThat(jdbc.queryForList(
                "SELECT created_by FROM vehicule WHERE membre_id = ?", String.class, marie.getId()))
                .allSatisfy(valeur -> assertThat(valeur).isEqualTo(jeton));
    }

    @Test
    @DisplayName("vehicule sans historique : supprime physiquement")
    void vehiculeSansHistoriqueSupprime() {
        Utilisateur marie = membre();
        Vehicule golf = vehicule(marie, "1-SUP-" + COMPTEUR.getAndIncrement());

        supprimer(marie);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM vehicule WHERE id = ?",
                Integer.class, golf.getId())).isZero();
    }

    @Test
    @DisplayName("vehicule reference par un rendez-vous : anonymise, FK intacte")
    void vehiculeAvecHistoriqueAnonymise() {
        Utilisateur marie = membre();
        Vehicule golf = vehicule(marie, "1-SUP-" + COMPTEUR.getAndIncrement());
        // Un RDV suffit : fk_rdv_vehicule est en ON DELETE RESTRICT. poste_id est
        // NOT NULL et V17 seede les postes. L'intervalle est decale par véhicule
        // pour ne pas heurter l'exclusion ex_rdv_poste_intervalle.
        jdbc.update("""
                INSERT INTO rdv (numero, membre_id, vehicule_id, poste_id, statut, debut, fin)
                SELECT ?, ?, ?, p.id, 'EN_ATTENTE',
                       now() + (? * interval '1 day'), now() + (? * interval '1 day') + interval '1 hour'
                FROM poste_atelier p WHERE p.actif = TRUE AND p.deleted_at IS NULL
                ORDER BY p.id LIMIT 1
                """, "RDV-SUP-" + golf.getId(), marie.getId(), golf.getId(),
                golf.getId(), golf.getId());

        supprimer(marie);

        assertThat(jdbc.queryForObject("SELECT plaque FROM vehicule WHERE id = ?",
                String.class, golf.getId())).isEqualTo("ANON-" + golf.getId());
        assertThat(jdbc.queryForObject("SELECT actif FROM vehicule WHERE id = ?",
                Boolean.class, golf.getId())).isFalse();
        assertThat(jdbc.queryForObject("SELECT numero_chassis FROM vehicule WHERE id = ?",
                String.class, golf.getId())).isNull();
        // La FK tient : l'historique d'atelier reste lisible pour le garage.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv WHERE vehicule_id = ?",
                Integer.class, golf.getId())).isEqualTo(1);
    }

    /**
     * Parcours du membre qui clique sur « Commande avec obligation de paiement » puis abandonne
     * le paiement : la commande est annulée (RM-21), le créneau retenu est libéré mais la
     * retenue garde sa ligne, et le véhicule n'a ni rendez-vous ni dossier.
     */
    @Test
    @DisplayName("véhicule d'une commande abandonnée, créneau retenu puis libéré : anonymisé, la suppression aboutit")
    void vehiculeDUneCommandeAbandonnee() {
        Utilisateur marie = membre();
        Vehicule golf = vehicule(marie, "1-ABA-" + COMPTEUR.getAndIncrement());
        Long commande = commandeAvecLigneSur(marie, golf);
        jdbc.update("""
                UPDATE commande SET statut = 'ANNULEE', motif_annulation = 'ABANDON_PAIEMENT', date_annulation = now()
                WHERE id = ?""", commande);
        jdbc.update("""
                INSERT INTO retenue_creneau (commande_id, vehicule_id, membre_id, poste_id, debut, fin,
                                             liberee_le, motif_liberation)
                SELECT ?, ?, ?, p.id, now() + interval '2 days', now() + interval '2 days 1 hour',
                       now(), 'ECHOUEE'
                FROM poste_atelier p WHERE p.actif = TRUE AND p.deleted_at IS NULL
                ORDER BY p.id LIMIT 1
                """, commande, golf.getId(), marie.getId());

        supprimer(marie);

        assertThat(recharger(marie.getId()).getStatut()).isEqualTo(StatutUtilisateur.SUPPRIME);
        assertThat(jdbc.queryForObject("SELECT plaque FROM vehicule WHERE id = ?",
                String.class, golf.getId())).isEqualTo("ANON-" + golf.getId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM retenue_creneau WHERE vehicule_id = ?",
                Integer.class, golf.getId())).as("la retenue garde son véhicule").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT vehicule_id FROM ligne_panier WHERE commande_id = ?",
                Long.class, commande)).as("la ligne de commande désigne encore le véhicule").isEqualTo(golf.getId());
    }

    /**
     * Une commande qui attend son paiement suspend la suppression : un paiement reçu après
     * l'anonymisation donnerait une facture sans nom ni adresse et une prestation payée que le
     * membre ne pourrait plus faire exécuter. Annulée par l'échéance RM-21, elle ne bloque plus.
     *
     * <p>Sa prestation, dont la date se choisit après le paiement, ne retient aucun créneau :
     * seule la ligne de la commande désigne le véhicule. Une suppression physique la mettrait à
     * NULL (ON DELETE SET NULL, V84), et la commande ne saurait plus sur quel véhicule elle
     * portait.</p>
     */
    @Test
    @DisplayName("commande en attente de paiement : suppression refusée, puis acceptée après l'annulation à l'échéance")
    void commandeEnAttenteDePaiement() {
        Utilisateur marie = membre();
        Vehicule golf = vehicule(marie, "1-ATT-" + COMPTEUR.getAndIncrement());
        Long commande = commandeAvecLigneSur(marie, golf);

        assertThatThrownBy(() -> supprimer(marie))
                .isInstanceOf(RefusTraduit.class)
                .extracting(refus -> ((RefusTraduit) refus).getCleMessage())
                .isEqualTo("suppression.erreur.commande-a-payer");
        assertThat(recharger(marie.getId()).estAnonymise()).as("rien n'est effacé").isFalse();
        assertThat(jdbc.queryForObject("SELECT plaque FROM vehicule WHERE id = ?",
                String.class, golf.getId())).isEqualTo(golf.getPlaque());

        jdbc.update("UPDATE commande SET date_commande = now() - interval '31 minutes' WHERE id = ?", commande);
        expiration.annulerLesCommandesExpirees();
        assertThat(jdbc.queryForObject("SELECT statut FROM commande WHERE id = ?", String.class, commande))
                .isEqualTo("ANNULEE");

        supprimer(marie);

        assertThat(recharger(marie.getId()).estAnonymise()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vehicule WHERE id = ?",
                Integer.class, golf.getId())).as("véhicule gardé").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT plaque FROM vehicule WHERE id = ?",
                String.class, golf.getId())).isEqualTo("ANON-" + golf.getId());
        assertThat(jdbc.queryForObject("SELECT vehicule_id FROM ligne_panier WHERE commande_id = ?",
                Long.class, commande)).isEqualTo(golf.getId());
    }

    /** Commande du membre en attente de paiement, avec une ligne de prestation sur le véhicule. */
    private Long commandeAvecLigneSur(Utilisateur membre, Vehicule vehicule) {
        Prestation prestation = transactions.execute(statut -> prestations.findByActifTrueOrderByLibelleAsc().get(0));
        Long commande = jdbc.queryForObject("""
                INSERT INTO commande (numero, membre_id, statut, montant_htva, montant_tva, montant_tvac)
                VALUES (?, ?, 'EN_ATTENTE_PAIEMENT', 49.00, 10.29, 59.29) RETURNING id""",
                Long.class, "CMD-VEH-" + vehicule.getId(), membre.getId());
        jdbc.update("""
                INSERT INTO ligne_panier (commande_id, service_id, vehicule_id, vehicule_plaque, libelle_fige,
                                          quantite, prix_unitaire_htva, taux_tva)
                VALUES (?, ?, ?, ?, 'Vidange', 1, 49.00, 21.00)""",
                commande, prestation.getId(), vehicule.getId(), vehicule.getPlaque());
        return commande;
    }

    /**
     * Garde du décompte : une clé étrangère vers {@code vehicule} ajoutée par une migration
     * sans sa sous-requête ferait de nouveau supprimer physiquement un véhicule encore
     * référencé, ou échouer la suppression du compte sur un RESTRICT, comme la retenue de
     * créneau oubliée après V993. La liste vient du schéma réel, pas d'une copie.
     */
    @Test
    @DisplayName("toute clé étrangère vers vehicule est comptée par le décompte qui décide de la suppression physique")
    void decompteCouvreToutesLesClesVersVehicule() throws NoSuchMethodException {
        List<String> cles = jdbc.queryForList("""
                SELECT c.conrelid::regclass::text || '.' || a.attname
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
                WHERE c.contype = 'f' AND c.confrelid = 'vehicule'::regclass
                ORDER BY 1""", String.class);
        String requete = VehiculeAnonymisationRepository.class
                .getMethod("nombreReferencesHistoriques", Long.class)
                .getAnnotation(Query.class).value()
                .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);

        assertThat(cles).as("clés étrangères vers vehicule lues dans pg_constraint")
                .contains("retenue_creneau.vehicule_id", "ligne_panier.vehicule_id");
        assertThat(cles).allSatisfy(cle -> {
            String[] tableEtColonne = cle.split("\\.");
            assertThat(requete).as("sous-requête pour " + cle)
                    .contains("from " + tableEtColonne[0] + " where " + tableEtColonne[1] + " = :id");
        });
    }

    @Test
    @DisplayName("les fils, leurs messages et les notifications du membre sont supprimés, ceux d'un autre restent")
    void echangesSupprimes() {
        Utilisateur marie = membre();
        Utilisateur paul = membre();
        for (Utilisateur titulaire : List.of(marie, paul)) {
            executerEn(titulaire.getEmail(), () -> {
                messagerie.ouvrir(titulaire.getEmail(), "Question", "Bonjour, une question.", null);
                return notifications.save(new Notification(titulaire, TypeNotification.MESSAGE_RECU,
                        "Nouveau message", "Question", Instant.parse("2026-11-20T09:00:00Z")));
            });
        }
        Long filDeMarie = jdbc.queryForObject("SELECT id FROM conversation WHERE membre_id = ?",
                Long.class, marie.getId());

        supprimer(marie);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation WHERE membre_id = ?",
                Integer.class, marie.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM message WHERE conversation_id = ?",
                Integer.class, filDeMarie)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification WHERE membre_id = ?",
                Integer.class, marie.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation WHERE membre_id = ?",
                Integer.class, paul.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification WHERE membre_id = ?",
                Integer.class, paul.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("après la suppression, la notification de l'administrateur ne garde que le numéro du fil")
    void notificationAdministrateurSansTexteDuMembre() {
        Utilisateur marie = membre();
        String sujet = "Sujet confidentiel " + COMPTEUR.getAndIncrement();
        Long administrateur = transactions.execute(statut -> {
            Utilisateur compte = new Utilisateur("admin-" + COMPTEUR.getAndIncrement() + "@exemple.be",
                    encodeur.encode(MOT_DE_PASSE), "Atelier", "Admin", TypeUtilisateur.ADMINISTRATEUR);
            // Actif : seuls les administrateurs actifs reçoivent la notification.
            compte.confirmerAdresseEmail();
            return utilisateurs.save(compte).getId();
        });
        executerEn(marie.getEmail(), () ->
                messagerie.ouvrir(marie.getEmail(), sujet, "Mon numéro de châssis est le suivant.", null));
        String numero = jdbc.queryForObject("SELECT numero FROM conversation WHERE membre_id = ?",
                String.class, marie.getId());

        supprimer(marie);

        assertThat(jdbc.queryForList("SELECT corps FROM notification WHERE membre_id = ?",
                String.class, administrateur)).containsExactly(numero);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification WHERE corps LIKE ? OR titre LIKE ?",
                Integer.class, "%" + sujet + "%", "%" + sujet + "%")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversation WHERE numero = ?",
                Integer.class, numero)).isZero();
    }

    @Test
    @DisplayName("les devis du membre sont supprimés, lignes comprises, ceux d'un autre membre restent")
    void devisSupprimes() {
        Utilisateur marie = membre();
        Utilisateur paul = membre();
        for (Utilisateur titulaire : List.of(marie, paul)) {
            Vehicule golf = vehicule(titulaire, "1-SUP-" + COMPTEUR.getAndIncrement());
            Piece piece = piece();
            executerEn(titulaire.getEmail(), () -> {
                panierService.ajouterPiece(titulaire.getEmail(), piece.getReference(), 1);
                return devisService.emettre(titulaire.getEmail(), golf.getReference());
            });
        }
        Long devisDeMarie = jdbc.queryForObject("SELECT id FROM devis WHERE membre_id = ?", Long.class, marie.getId());

        supprimer(marie);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM devis WHERE membre_id = ?",
                Integer.class, marie.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ligne_devis WHERE devis_id = ?",
                Integer.class, devisDeMarie)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM devis WHERE membre_id = ?",
                Integer.class, paul.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("l'ancienne adresse redevient libre : la reinscription est possible")
    void reinscriptionPossible() {
        Utilisateur marie = membre();
        String adresseReelle = marie.getEmail();

        supprimer(marie);

        // uq_utilisateur_email porte sur toute la table : le jeton libere l'adresse.
        Utilisateur nouveau = transactions.execute(statut -> utilisateurs.saveAndFlush(
                MembresDeTest.membre(adresseReelle, encodeur.encode(MOT_DE_PASSE),
                        "Dupont", "Marie")));
        assertThat(nouveau.getId()).isNotEqualTo(marie.getId());
        assertThat(utilisateurs.findByEmail(adresseReelle)).isPresent();
    }

    @Test
    @DisplayName("un compte deja anonymise ne se supprime pas deux fois")
    void pasDeDoubleSuppression() {
        Utilisateur marie = membre();
        String adresseReelle = marie.getEmail();
        supprimer(marie);

        // L'ancienne adresse ne résout plus aucun compte : c'est la garde
        // d'existence qui refuse, avant même celle du mot de passe. L'entité en
        // porte une troisième (estAnonymise), qu'on n'atteint donc jamais par ce
        // chemin : trois étages pour une opération irréversible.
        assertThatThrownBy(() -> executerEn(adresseReelle, () -> {
            suppression.supprimer(adresseReelle, MOT_DE_PASSE, "SUPPRIMER");
            return null;
        })).isInstanceOf(RessourceIntrouvableException.class);

        // Et par le jeton anonyme, le hachage inerte refuse la re-authentification :
        // personne ne connaît le secret aléatoire qui l'a produit.
        String jeton = "anonyme-" + marie.getId() + "@supprime.invalid";
        assertThatThrownBy(() -> executerEn(jeton, () -> {
            suppression.supprimer(jeton, MOT_DE_PASSE, "SUPPRIMER");
            return null;
        })).isInstanceOf(ReauthentificationEchoueeException.class);
    }

    // --- helper d'identité ---------------------------------------------------------------

    /**
     * Exécute sous une identité donnée, dans sa transaction. Le contexte est posé
     * explicitement : la chaîne de filtres vide le {@code SecurityContextHolder} à la
     * fin de chaque requête MockMvc, et les services portent {@code @PreAuthorize}.
     * C'est aussi ce qui fait écrire les colonnes d'audit avec la bonne adresse.
     */
    private <T> T executerEn(String email, Supplier<T> action) {
        SecurityContext contexte = SecurityContextHolder.createEmptyContext();
        List<SimpleGrantedAuthority> roles = List.of(new SimpleGrantedAuthority(MEMBRE));
        contexte.setAuthentication(new UsernamePasswordAuthenticationToken(
                new User(email, "n/a", roles), "n/a", roles));
        SecurityContextHolder.setContext(contexte);
        try {
            return transactions.execute(statut -> action.get());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
