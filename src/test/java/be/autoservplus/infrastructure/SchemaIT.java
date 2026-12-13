package be.autoservplus.infrastructure;

import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Rejoue l'ensemble des migrations sur un PostgreSQL neuf et vérifie les éléments de
 * schéma que les tests unitaires ne peuvent pas voir.
 *
 * <p>Ce test est le seul à garantir que la base de production pourra être construite
 * à partir de zéro : extension, contraintes, données structurelles. Il tourne sous
 * Failsafe (suffixe IT) et requiert Docker.</p>
 */
@SpringBootTest
@DisplayName("Schema de base de donnees")
class SchemaIT extends SocleIntegration {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UtilisateurRepository utilisateurs;

    /**
     * Toute clé étrangère d'une seule colonne est la première colonne d'un index (V1006), sauf
     * les auteurs des historiques, qu'aucune requête ne lit et qu'aucune suppression physique
     * ne parcourt : la migration le justifie. Une clé ajoutée sans index fait échouer ce test.
     */
    @Test
    @DisplayName("chaque clé étrangère a son index, hors auteurs des historiques")
    void clesEtrangeresIndexees() {
        List<String> sansIndex = jdbc.queryForList("""
                SELECT c.conrelid::regclass || '.' || a.attname
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
                WHERE c.contype = 'f' AND array_length(c.conkey, 1) = 1
                  AND NOT EXISTS (SELECT 1 FROM pg_index i
                                  WHERE i.indrelid = c.conrelid AND i.indkey[0] = c.conkey[1])
                ORDER BY 1""", String.class);

        assertThat(sansIndex).containsExactlyInAnyOrder(
                "historique_statut_intervention.auteur_id",
                "historique_modification_catalogue.auteur_id",
                "historique_statut_utilisateur.auteur_id",
                "evenement_securite_compte.auteur_id",
                "historique_modification_compte.auteur_id",
                "historique_modification_commande.auteur_id",
                "historique_piece_incluse.auteur_id");
    }

    @Test
    @DisplayName("les séquences remplacées sont déclarées inutilisées, avec ce qui les remplace")
    void sequencesInutiliseesCommentees() {
        String sql = "SELECT obj_description(?::regclass, 'pg_class')";
        assertThat(jdbc.queryForObject(sql, String.class, "seq_numero_rdv"))
                .startsWith("Inutilisée").contains("compteur_rdv");
        assertThat(jdbc.queryForObject(sql, String.class, "rdv_numero_seq"))
                .startsWith("Inutilisée").contains("compteur_rdv");
        assertThat(jdbc.queryForObject(sql, String.class, "seq_numero_intervention"))
                .startsWith("Inutilisée").contains("compteur_intervention");
        assertThat(jdbc.queryForObject(sql, String.class, "seq_numero_commande"))
                .startsWith("Inutilisée").contains("compteur_commande");
        assertThat(jdbc.queryForObject(sql, String.class, "seq_numero_facture"))
                .startsWith("Inutilisée").contains("compteur_facture");
        assertThat(jdbc.queryForObject(sql, String.class, "seq_numero_avoir"))
                .startsWith("Inutilisée").contains("compteur_avoir");
    }

    @Test
    @DisplayName("V90 : rendez-vous, interventions et commandes ont chacun leur compteur par année")
    void compteursAnnuelsDesDocuments() {
        for (String table : List.of("compteur_rdv", "compteur_intervention", "compteur_commande")) {
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.columns WHERE table_name = ? "
                            + "AND column_name IN ('exercice', 'dernier_numero')",
                    Integer.class, table))
                    .as(table).isEqualTo(2);
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO " + table + " (exercice, dernier_numero) VALUES (2040, 0)"))
                    .as(table).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_" + table + "_numero");
        }
    }

    @Test
    @DisplayName("installe l extension btree_gist requise par la contrainte d exclusion")
    void installeBtreeGist() {
        Integer nombre = jdbc.queryForObject(
                "SELECT count(*) FROM pg_extension WHERE extname = 'btree_gist'", Integer.class);
        assertThat(nombre).isEqualTo(1);
    }

    @Test
    @DisplayName("cree la ligne unique de parametres d atelier")
    void creeLesParametres() {
        Integer nombre = jdbc.queryForObject("SELECT count(*) FROM parametre_atelier", Integer.class);
        assertThat(nombre).isEqualTo(1);
    }

    @Test
    @DisplayName("V66 : la langue des documents d'une commande et d'une intervention est le français ou le néerlandais")
    void langueDesDocumentsBornee() {
        assertThat(jdbc.queryForList(
                "SELECT conname FROM pg_constraint WHERE conname IN "
                        + "('ck_commande_langue_document', 'ck_intervention_langue_document') ORDER BY conname",
                String.class))
                .containsExactly("ck_commande_langue_document", "ck_intervention_langue_document");
        assertThat(definition("ck_commande_langue_document")).contains("'fr'", "'nl'").doesNotContain("'en'");
        // La facture garde sa contrainte de V61 : une facture déjà émise en anglais ne se réécrit pas.
        assertThat(definition("ck_facture_langue_document")).contains("'en'");
    }

    @Test
    @DisplayName("V89_5 : le catalogue n'admet que les taux de 6, 12 et 21 %")
    void tauxDuCatalogueSansTauxNul() {
        assertThat(definition("ck_service_tva")).contains("ARRAY[6.00, 12.00, 21.00]");
        assertThat(definition("ck_piece_tva")).contains("ARRAY[6.00, 12.00, 21.00]");
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE service SET taux_tva = 0 WHERE id = (SELECT min(id) FROM service)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_service_tva");
    }

    private String definition(String contrainte) {
        return jdbc.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = ?", String.class, contrainte);
    }

    @Test
    @DisplayName("pose la contrainte d exclusion sur les rendez-vous")
    void poseLaContrainteDExclusion() {
        String type = jdbc.queryForObject(
                "SELECT contype FROM pg_constraint WHERE conname = 'ex_rdv_poste_intervalle'", String.class);
        assertThat(type).isEqualTo("x");
    }

    @Test
    @DisplayName("le seed insere au moins un poste d atelier actif")
    void leSeedPostesEstApplique() {
        // V17 insère 3 postes. Sans au moins un poste actif, la capacité de
        // l'atelier est nulle et le calcul de disponibilité renvoie 0 créneau
        // partout : la réservation devient impossible sans message d'erreur.
        // Ce test localise vite le manque quand le check de chaîne (DisponibiliteIT)
        // tombe rouge.
        Integer nombre = jdbc.queryForObject(
                "SELECT count(*) FROM poste_atelier WHERE actif = TRUE AND deleted_at IS NULL",
                Integer.class);
        assertThat(nombre)
                .as("Sans poste actif, la reservation ne peut proposer aucun creneau")
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("le seed catalogue insere au moins une prestation par categorie SERVICE")
    void leSeedCatalogueEstApplique() {
        // V16 insère le catalogue de demo (9 prestations sur 6 catégories SERVICE).
        // Sans ce test, la suppression accidentelle de V16 ou une régression de FK
        // resterait invisible jusqu'au premier essai de réservation.
        Integer nombreServices = jdbc.queryForObject(
                "SELECT count(*) FROM service WHERE actif = TRUE", Integer.class);
        assertThat(nombreServices)
                .as("Le seed doit inserer au moins 6 prestations actives (une par categorie SERVICE)")
                .isGreaterThanOrEqualTo(6);

        Integer categoriesCouvertes = jdbc.queryForObject(
                "SELECT count(DISTINCT s.categorie_id) FROM service s WHERE s.actif = TRUE", Integer.class);
        assertThat(categoriesCouvertes)
                .as("Chaque categorie SERVICE doit avoir au moins une prestation")
                .isGreaterThanOrEqualTo(6);
    }

    @Test
    @DisplayName("le compte admin de seed est suspendu sur une base migrée sans graine")
    void leCompteAdminDeSeedEstSuspendu() {
        // V10 insère l'admin et V37 lui pose le mot de passe publié au README. V45 le
        // suspend sur toute base, la graine de démonstration V902 le réactive sous demo.
        Utilisateur admin = utilisateurs.findByEmail("admin@autoservplus.be")
                .orElseThrow(() -> new AssertionError(
                        "Le seed V10 doit insérer un compte admin@autoservplus.be"));

        assertThat(admin.getStatut()).isEqualTo(StatutUtilisateur.SUSPENDU);
        // L'empreinte reste celle du mot de passe publié : c'est elle que V902 cherche,
        // et c'est elle que le README annonce pour la démonstration.
        assertThat(new BCryptPasswordEncoder(12)
                .matches("atelier-demonstration-2026", admin.getMotDePasseHache()))
                .as("Le hash BCrypt du seed doit correspondre au mot de passe documenté")
                .isTrue();

        List<String> journal = jdbc.queryForList(
                "SELECT statut_avant || '>' || statut_apres || '|' || (auteur_id IS NULL) "
                        + "|| '|' || (motif IS NOT NULL) "
                        + "FROM historique_statut_utilisateur WHERE utilisateur_id = ?",
                String.class, admin.getId());
        assertThat(journal)
                .as("une seule ligne, sans auteur, avec un motif")
                .containsExactly("ACTIF>SUSPENDU|true|true");
    }

    @Test
    @DisplayName("ne contient plus la table des creneaux generes")
    void supprimeLesCreneaux() {
        Integer nombre = jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_name = 'creneau_horaire'",
                Integer.class);
        assertThat(nombre).isZero();
    }

    // --- F23 : suppression de compte par anonymisation (V28) --------------------------

    @Test
    @DisplayName("anonymise_le existe et est NULLABLE : c'est un marqueur, pas un etat force")
    void marqueurDAnonymisation() {
        String nullable = jdbc.queryForObject(
                "SELECT is_nullable FROM information_schema.columns "
                        + "WHERE table_name = 'utilisateur' AND column_name = 'anonymise_le'",
                String.class);
        assertThat(nullable)
                .as("Un compte vivant n a pas de date d anonymisation")
                .isEqualTo("YES");
    }

    @Test
    @DisplayName("SUPPRIME etait deja admis par ck_utilisateur_statut : rien n a ete elargi")
    void statutSupprimeDejaAdmis() {
        // Vérification faite avant d'écrire V28 : le socle V1 portait déjà la valeur,
        // il n'y avait pas de valeur ANONYMISE à inventer.
        assertThat(jdbc.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                        + "WHERE conname = 'ck_utilisateur_statut'", String.class))
                .contains("SUPPRIME");
    }

    @Test
    @DisplayName("la liste des colonnes balayees couvre TOUT le schema : une table oubliee casse la build")
    void listeDesTracesExhaustive() {
        // C'est la garde anti-péremption de la liste énumérée. Elle remplace la
        // dérivation au runtime : celle-ci couvrait tout automatiquement mais ne
        // s'enoncait pas, alors qu'un effacement légal doit pouvoir dire exactement
        // ce qu'il écrase. Ici la liste est écrite noir sur blanc dans V28, et ce
        // test échoue le jour où une table arrive sans y être ajoutée : au moment où
        // l'on peut encore agir, pas au moment de l'effacement.
        List<String> oubliees = jdbc.queryForList("""
                SELECT c.table_name || '.' || c.column_name
                FROM information_schema.columns c
                WHERE c.table_schema = 'public'
                  AND c.column_name IN ('created_by', 'updated_by')
                  AND NOT EXISTS (
                      SELECT 1 FROM fn_tables_traces_audit() d
                      WHERE d.nom_table = c.table_name AND d.nom_colonne = c.column_name)
                ORDER BY 1
                """, String.class);

        assertThat(oubliees)
                .as("Colonnes d audit absentes de fn_tables_traces_audit() : "
                        + "les ajouter a V28, sinon l adresse du membre y survivrait")
                .isEmpty();
    }

    @Test
    @DisplayName("la liste ne declare aucune colonne fantome")
    void listeSansColonneFantome() {
        // L'inverse du test précédent : une entrée qui ne correspond à rien ferait
        // échouer le balayage à l'exécution, c'est-à-dire pendant une suppression de
        // compte : le pire moment pour découvrir une faute de frappe.
        List<String> fantomes = jdbc.queryForList("""
                SELECT d.nom_table || '.' || d.nom_colonne
                FROM fn_tables_traces_audit() d
                WHERE NOT EXISTS (
                    SELECT 1 FROM information_schema.columns c
                    WHERE c.table_schema = 'public'
                      AND c.table_name = d.nom_table AND c.column_name = d.nom_colonne)
                ORDER BY 1
                """, String.class);

        assertThat(fantomes).isEmpty();
    }

    @Test
    @Transactional
    @DisplayName("le balayage remplace l'adresse par le jeton, pas par NULL")
    void balayageDesTracesDAudit() {
        jdbc.update("INSERT INTO categorie (code, libelle, type, rayon, created_by, updated_by) "
                + "VALUES ('IT-ANON', 'Test', 'PIECE', 'PIECES_AUTO', 'cible@exemple.be', 'cible@exemple.be')");

        Integer modifiees = jdbc.queryForObject(
                "SELECT fn_anonymiser_traces_audit('cible@exemple.be', 'anonyme-0@supprime.invalid')",
                Integer.class);

        assertThat(modifiees).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM categorie WHERE created_by = 'cible@exemple.be' "
                        + "OR updated_by = 'cible@exemple.be'", Integer.class)).isZero();
        // Le jeton et non NULL : les colonnes sont nullables, mais savoir QUE la ligne
        // a été créée par un compte désormais anonymisé reste de la traçabilité.
        assertThat(jdbc.queryForObject(
                "SELECT created_by FROM categorie WHERE code = 'IT-ANON'", String.class))
                .isEqualTo("anonyme-0@supprime.invalid");
    }

    @Test
    @Transactional
    @DisplayName("sur une facture, le balayage passe mais le trigger protege toujours le comptable")
    void balayageCompatibleAvecLImmuabilite() {
        // La réponse à « vous disiez ne jamais toucher une facture » : on ne touche
        // que des metadonnées techniques d'audit. Le contenu comptable, lui, reste
        // aussi verrouillé qu'avant : les deux assertions le prouvent côte à côte.
        Long membreId = jdbc.queryForObject(
                "SELECT id FROM utilisateur WHERE email = 'admin@autoservplus.be'", Long.class);
        Long commandeId = jdbc.queryForObject("""
                INSERT INTO commande (numero, membre_id, statut, montant_htva, montant_tva, montant_tvac)
                VALUES ('CMD-IT-ANON', ?, 'PAYEE', 10.00, 2.10, 12.10) RETURNING id
                """, Long.class, membreId);
        Long factureId = jdbc.queryForObject("""
                INSERT INTO facture (numero, exercice, sequence_annuelle, commande_id, membre_id,
                                     montant_htva, montant_tva, montant_tvac, created_by, updated_by,
                                     client_prenom, client_nom, client_pays, langue_document)
                VALUES ('2026-9001', 2026, 9001, ?, ?, 10.00, 2.10, 12.10,
                        'cible@exemple.be', 'cible@exemple.be', 'Chef', 'Garage', 'Belgique', 'fr')
                RETURNING id
                """, Long.class, commandeId, membreId);

        jdbc.queryForObject(
                "SELECT fn_anonymiser_traces_audit('cible@exemple.be', 'anonyme-0@supprime.invalid')",
                Integer.class);

        // La trace d'audit a bien été anonymisée...
        assertThat(jdbc.queryForObject(
                "SELECT created_by FROM facture WHERE id = ?", String.class, factureId))
                .isEqualTo("anonyme-0@supprime.invalid");
        // ... et le montant, lui, reste intouchable.
        assertThat(jdbc.queryForObject(
                "SELECT montant_tvac FROM facture WHERE id = ?",
                BigDecimal.class, factureId)).isEqualByComparingTo("12.10");
        // Le trigger lève un RAISE EXCEPTION plpgsql (SQLSTATE P0001), que Spring ne
        // classe pas en violation d'intégrité comme un CHECK : c'est le message qui
        // fait foi, et il vient bien de fn_facture_immuable.
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE facture SET montant_tvac = 99.99 WHERE id = ?", factureId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("immuable");
    }

    @Test
    @DisplayName("le balayage ne fait rien sur une adresse absente ou identique au jeton")
    void balayageSansEffet() {
        assertThat(jdbc.queryForObject(
                "SELECT fn_anonymiser_traces_audit('inconnu@exemple.be', 'jeton')", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                "SELECT fn_anonymiser_traces_audit('meme', 'meme')", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                "SELECT fn_anonymiser_traces_audit(NULL, 'jeton')", Integer.class))
                .isZero();
    }

    // --- F30 : rétractation et note de crédit (V27) -----------------------------------

    @Test
    @DisplayName("la note de credit est immuable en base, comme la facture (tg_avoir_immuable)")
    void avoirImmuable() {
        // Le socle protégeait la facture et laissait l'avoir nu. Une note de crédit
        // est pourtant un document comptable au même titre : sa correction ne passe
        // pas davantage par un UPDATE.
        Integer triggers = jdbc.queryForObject(
                "SELECT count(*) FROM pg_trigger WHERE tgname = 'tg_avoir_immuable'", Integer.class);
        assertThat(triggers).isEqualTo(1);
    }

    @Test
    @DisplayName("une facture porte au plus un avoir (uq_avoir_facture, perimetre V1)")
    void unSeulAvoirParFacture() {
        // L'unicité dit aussi le périmètre : l'annulation est TOTALE en V1.
        // L'annulation partielle par ligne (V2) devra lever cet index.
        Boolean unique = jdbc.queryForObject(
                "SELECT indisunique FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid "
                        + "WHERE c.relname = 'uq_avoir_facture'", Boolean.class);
        assertThat(unique).isTrue();
        // L'index simple du socle a bien été remplacé, pas doublé.
        Integer ancien = jdbc.queryForObject(
                "SELECT count(*) FROM pg_class WHERE relname = 'ix_avoir_facture'", Integer.class);
        assertThat(ancien).isZero();
    }

    @Test
    @DisplayName("le compteur d'avoirs existe et la sequence V9 est marquee inutilisee")
    void compteurAvoirs() {
        // Une séquence PostgreSQL laisse des trous au rollback : disqualifiant pour
        // un document rectificatif comme pour la facture (AR n°1, art. 5 et 12).
        Integer table = jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_name = 'compteur_avoir'",
                Integer.class);
        assertThat(table).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT obj_description('seq_numero_avoir'::regclass, 'pg_class')", String.class))
                .startsWith("Inutilisée").contains("compteur_avoir");
    }

    @Test
    @Transactional
    @DisplayName("une seule demande d'annulation EN_ATTENTE par commande")
    void uneSeuleDemandeEnAttenteParCommande() {
        Long commandeId = commandeDeTest("CMD-SCHEMA-IT-1");

        jdbc.update("INSERT INTO demande_annulation (commande_id, statut) VALUES (?, 'EN_ATTENTE')",
                commandeId);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO demande_annulation (commande_id, statut) VALUES (?, 'EN_ATTENTE')",
                commandeId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_demande_annulation_en_attente");
    }

    @Test
    @Transactional
    @DisplayName("une demande tranchee porte toujours son decideur et sa date")
    void decisionTracee() {
        Long commandeId = commandeDeTest("CMD-SCHEMA-IT-2");

        // L'état « validée par personne » doit être inexprimable, pas surveille.
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO demande_annulation (commande_id, statut) VALUES (?, 'REFUSEE')",
                commandeId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_demande_annulation_decision");
    }

    @Test
    @Transactional
    @DisplayName("une demande validee porte toujours son avoir, une autre n'en porte jamais")
    void avoirReserveALaValidation() {
        Long commandeId = commandeDeTest("CMD-SCHEMA-IT-3");
        Long adminId = jdbc.queryForObject(
                "SELECT id FROM utilisateur WHERE email = 'admin@autoservplus.be'", Long.class);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO demande_annulation (commande_id, statut, decide_par, decide_le) "
                        + "VALUES (?, 'VALIDEE', ?, now())", commandeId, adminId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_demande_annulation_avoir");
    }

    /** Commande PAYEE minimale, de quoi accrocher une demande d'annulation. */
    private Long commandeDeTest(String numero) {
        return jdbc.queryForObject(
                "INSERT INTO commande (numero, membre_id, statut, montant_htva, montant_tva, montant_tvac) "
                        + "SELECT ?, id, 'PAYEE', 10.00, 2.10, 12.10 FROM utilisateur "
                        + "WHERE email = 'admin@autoservplus.be' RETURNING id",
                Long.class, numero);
    }

    // --- RM-15 : le devis initial est structurellement obligatoire (V20 + V21) --------

    @Test
    @DisplayName("aucune intervention ne reste sans devis initial apres les migrations")
    void aucunDevisInitialNull() {
        Integer sansDevis = jdbc.queryForObject(
                "SELECT count(*) FROM intervention WHERE montant_devis_htva IS NULL", Integer.class);
        assertThat(sansDevis)
                .as("Le backfill V20 puis le NOT NULL de V21 doivent ne laisser aucun NULL")
                .isZero();
    }

    @Test
    @DisplayName("montant_devis_htva est NOT NULL : l invariant RM-15 est porte par la base")
    void devisInitialObligatoire() {
        String nullable = jdbc.queryForObject(
                "SELECT is_nullable FROM information_schema.columns "
                        + "WHERE table_name = 'intervention' AND column_name = 'montant_devis_htva'",
                String.class);
        assertThat(nullable)
                .as("Sans NOT NULL, une intervention pourrait exister sans base de comparaison")
                .isEqualTo("NO");
    }

    /**
     * Vérifie que la colonne porte bien du HORS TVA. Le montant inséré est la somme
     * {@code prix_unitaire_htva * quantite} des lignes. Le test échouerait si une
     * évolution y rangeait un TVAC, puisque le total TVAC (121 % au taux belge normal)
     * s'écarte nécessairement de cette somme.
     */
    @Test
    @Transactional
    @DisplayName("le devis initial stocke est bien du HTVA, pas du TVAC")
    void devisInitialEstDuHorsTva() {
        Long vehiculeId = jdbc.queryForObject(
                "INSERT INTO vehicule (membre_id, plaque, marque, modele, motorisation) "
                        + "SELECT id, 'IT-SCH-1', 'VW', 'Golf', 'DIESEL' FROM utilisateur "
                        + "WHERE email = 'admin@autoservplus.be' RETURNING id", Long.class);
        Long interventionId = jdbc.queryForObject(
                "INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva) "
                        + "VALUES ('INT-SCHEMA-IT', ?, 'PLANIFIEE', 138.00) RETURNING id",
                Long.class, vehiculeId);
        Long serviceId = jdbc.queryForObject("SELECT id FROM service LIMIT 1", Long.class);
        jdbc.update("INSERT INTO ligne_intervention "
                        + "(intervention_id, service_id, libelle_fige, quantite, prix_unitaire_htva, taux_tva, unite) "
                        + "VALUES (?, ?, 'Vidange', 1, 49.00, 21.00, 'FORFAIT'), "
                        + "(?, ?, 'Plaquettes', 1, 89.00, 21.00, 'FORFAIT')",
                interventionId, serviceId, interventionId, serviceId);

        BigDecimal devis = jdbc.queryForObject(
                "SELECT montant_devis_htva FROM intervention WHERE id = ?",
                BigDecimal.class, interventionId);
        BigDecimal sommeHt = jdbc.queryForObject(
                "SELECT SUM(prix_unitaire_htva * quantite) FROM ligne_intervention WHERE intervention_id = ?",
                BigDecimal.class, interventionId);
        BigDecimal sommeTvac = jdbc.queryForObject(
                "SELECT SUM(prix_unitaire_htva * quantite * (1 + taux_tva / 100)) "
                        + "FROM ligne_intervention WHERE intervention_id = ?",
                BigDecimal.class, interventionId);

        assertThat(devis).isEqualByComparingTo(sommeHt);
        assertThat(devis)
                .as("Un devis egal au TVAC decalerait le seuil RM-15 de 21 %%")
                .isNotEqualByComparingTo(sommeTvac);
    }

    @Test
    @Transactional
    @DisplayName("une intervention sans devis initial est rejetee par la base")
    void interventionSansDevisRejetee() {
        Long vehiculeId = jdbc.queryForObject(
                "INSERT INTO vehicule (membre_id, plaque, marque, modele, motorisation) "
                        + "SELECT id, 'IT-SCH-2', 'VW', 'Polo', 'ESSENCE' FROM utilisateur "
                        + "WHERE email = 'admin@autoservplus.be' RETURNING id", Long.class);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO intervention (numero, vehicule_id, statut) "
                        + "VALUES ('INT-SANS-DEVIS', ?, 'PLANIFIEE')", vehiculeId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("montant_devis_htva");
    }

    /**
     * V22 a remplacé le couple validée/refusée par le seul {@code accord_membre}
     * nullable du dictionnaire. L'état « acceptée ET refusée » n'a plus besoin d'être
     * interdit : il est devenu inexprimable. Ce qui reste à verrouiller est l'autre
     * incohérence, celle que deux booléens ne savaient pas dire : une ligne du devis
     * initial qui porterait un accord alors qu'on ne lui en a jamais demandé.
     */
    @Test
    @Transactional
    @DisplayName("une ligne du devis initial ne peut porter d accord (ck_ligne_interv_accord)")
    void accordSurLigneDuDevisInitialRejete() {
        Long vehiculeId = jdbc.queryForObject(
                "INSERT INTO vehicule (membre_id, plaque, marque, modele, motorisation) "
                        + "SELECT id, 'IT-SCH-3', 'VW', 'Up', 'ESSENCE' FROM utilisateur "
                        + "WHERE email = 'admin@autoservplus.be' RETURNING id", Long.class);
        Long interventionId = jdbc.queryForObject(
                "INSERT INTO intervention (numero, vehicule_id, statut, montant_devis_htva) "
                        + "VALUES ('INT-SCHEMA-IT-2', ?, 'PLANIFIEE', 0) RETURNING id",
                Long.class, vehiculeId);
        Long serviceId = jdbc.queryForObject("SELECT id FROM service LIMIT 1", Long.class);

        // Les quatre combinaisons legitimes de l'encodage passent. Elles s'insèrent
        // AVANT la violation : une contrainte violée avorte la transaction PostgreSQL,
        // et tout ordre suivant y serait rejeté en 25P02 sans rien prouver.
        jdbc.update("INSERT INTO ligne_intervention (intervention_id, service_id, libelle_fige, "
                        + "quantite, prix_unitaire_htva, taux_tva, ajoutee_en_cours, accord_membre, unite) "
                        + "VALUES (?, ?, 'Devis initial', 1, 10.00, 21.00, false, NULL, 'FORFAIT')",
                interventionId, serviceId);
        for (String accord : new String[] {"NULL", "true", "false"}) {
            jdbc.update("INSERT INTO ligne_intervention (intervention_id, service_id, libelle_fige, "
                            + "quantite, prix_unitaire_htva, taux_tva, ajoutee_en_cours, accord_membre, unite) "
                            + "VALUES (?, ?, 'Ajout', 1, 10.00, 21.00, true, " + accord + ", 'FORFAIT')",
                    interventionId, serviceId);
        }

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO ligne_intervention (intervention_id, service_id, libelle_fige, "
                        + "quantite, prix_unitaire_htva, taux_tva, ajoutee_en_cours, accord_membre, unite) "
                        + "VALUES (?, ?, 'Incoherente', 1, 10.00, 21.00, false, true, 'FORFAIT')",
                interventionId, serviceId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_ligne_interv_accord");
    }

    // Les trois tests suivants opèrent sur jour_semaine = 7 (dimanche), jamais peuplé
    // par le seed V10. @Transactional garantit que les INSERT sont rollback en fin de
    // test, ce qui évite d'avoir à nettoyer manuellement et préserve l'isolation.

    @Test
    @Transactional
    @DisplayName("rejette deux plages d ouverture chevauchantes le meme jour")
    void rejetteChevauchementPlageOuverture() {
        jdbc.update("INSERT INTO plage_ouverture (jour_semaine, heure_debut, heure_fin) VALUES (7, '08:00', '12:00')");

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO plage_ouverture (jour_semaine, heure_debut, heure_fin) VALUES (7, '09:00', '11:00')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ex_plage_ouverture_chevauchement");
    }

    @Test
    @Transactional
    @DisplayName("accepte deux plages adjacentes le meme jour grace a la borne demi-ouverte")
    void accepteAdjacencesPlageOuverture() {
        jdbc.update("INSERT INTO plage_ouverture (jour_semaine, heure_debut, heure_fin) VALUES (7, '12:00', '13:00')");
        jdbc.update("INSERT INTO plage_ouverture (jour_semaine, heure_debut, heure_fin) VALUES (7, '13:00', '17:00')");

        Integer nombre = jdbc.queryForObject(
                "SELECT count(*) FROM plage_ouverture WHERE jour_semaine = 7", Integer.class);
        assertThat(nombre).isEqualTo(2);
    }

    @Test
    @Transactional
    @DisplayName("ignore les plages soft-deletees dans la contrainte d exclusion")
    void ignoreSoftDeleteePlageOuverture() {
        jdbc.update("INSERT INTO plage_ouverture (jour_semaine, heure_debut, heure_fin, deleted_at) " +
                "VALUES (7, '08:00', '12:00', now())");
        // Une plage active peut occuper l'intervalle libéré par la suppression logique.
        jdbc.update("INSERT INTO plage_ouverture (jour_semaine, heure_debut, heure_fin) VALUES (7, '09:00', '11:00')");

        Integer actives = jdbc.queryForObject(
                "SELECT count(*) FROM plage_ouverture WHERE jour_semaine = 7 AND deleted_at IS NULL",
                Integer.class);
        assertThat(actives).isEqualTo(1);
    }

    // Un refus par méthode : après une erreur, PostgreSQL annule la transaction du test.
    @Test
    @Transactional
    @DisplayName("un rang de vitrine commence à 1")
    void rangDeVitrineNul() {
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE service SET ordre_vitrine = 0 WHERE id = (SELECT min(id) FROM service)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_service_ordre_vitrine");
    }

    @Test
    @Transactional
    @DisplayName("une catégorie de produits exige un rayon")
    void categorieDeProduitsSansRayon() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO categorie (code, libelle, type) VALUES ('IT-SANS-RAYON', 'Test', 'PIECE')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_categorie_rayon");
    }

    @Test
    @Transactional
    @DisplayName("une catégorie de prestations refuse un rayon")
    void categorieDePrestationsAvecRayon() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO categorie (code, libelle, type, rayon) "
                + "VALUES ('IT-SRV-RAYON', 'Test', 'SERVICE', 'ACCESSOIRES')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_categorie_rayon");
    }

    @Test
    @DisplayName("les catégories de produits de référence sont rangées aux pièces auto")
    void rayonDesCategoriesDeReference() {
        assertThat(jdbc.queryForList("SELECT DISTINCT rayon FROM categorie WHERE type = 'PIECE' "
                + "AND code IN ('P_FILTRES', 'P_FREINAGE', 'P_PNEUS', 'P_BATTERIE', 'P_HUILE')", String.class))
                .containsExactly("PIECES_AUTO");
    }

    private long devisDeTest() {
        return jdbc.queryForObject("INSERT INTO devis (numero, membre_id, date_emission, valable_jusqu_au, "
                + "langue_document, client_prenom, client_nom, vehicule_plaque, vehicule_marque, vehicule_modele, "
                + "montant_htva, montant_tva, montant_tvac) SELECT 'DEV-IT-0001', id, now(), current_date, 'fr', "
                + "'Marie', 'Dupont', '1-ABC-123', 'VW', 'Golf', 10.00, 2.10, 12.10 FROM utilisateur "
                + "WHERE email = 'admin@autoservplus.be' RETURNING id", Long.class);
    }

    private static final String LIGNE_DEVIS = "INSERT INTO ligne_devis (devis_id, rang, nature, libelle, quantite, "
            + "prix_unitaire_htva, taux_tva, pieces_client) VALUES (?, ?, ?, 'Article', 1, 10.00, 21.00, ?)";

    @Test
    @Transactional
    @DisplayName("une ligne de devis exige sa nature")
    void ligneDeDevisSansNature() {
        long devis = devisDeTest();
        assertThatThrownBy(() -> jdbc.update(LIGNE_DEVIS, devis, 0, null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("nature");
    }

    @Test
    @Transactional
    @DisplayName("le choix des pièces est refusé sur une ligne de devis qui porte une pièce")
    void choixDesPiecesSurUneLigneDePiece() {
        long devis = devisDeTest();
        assertThatThrownBy(() -> jdbc.update(LIGNE_DEVIS, devis, 1, "PIECE", false))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_ligne_devis_pieces_client");
    }

    @Test
    @Transactional
    @DisplayName("une ligne de prestation porte un choix, une ligne de pièce n'en porte aucun")
    void lignesDeDevisAdmises() {
        long devis = devisDeTest();
        jdbc.update(LIGNE_DEVIS, devis, 2, "PRESTATION", true);
        jdbc.update(LIGNE_DEVIS, devis, 3, "PIECE", null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ligne_devis WHERE devis_id = ?", Integer.class, devis))
                .isEqualTo(2);
    }

    private static final String LIGNE_PANIER_VEHICULE = "INSERT INTO ligne_panier (panier_id, service_id, vehicule_id, "
            + "libelle_fige, quantite, prix_unitaire_htva, taux_tva) VALUES (?, ?, ?, 'Vidange', 1, 49.00, 21.00) "
            + "RETURNING id";

    /** Panier supprimé logiquement : hors de l'index d'unicité du panier actif du membre. */
    private long[] panierServiceEtVehicule() {
        long membre = jdbc.queryForObject("SELECT id FROM utilisateur WHERE email = 'admin@autoservplus.be'", Long.class);
        long panier = jdbc.queryForObject("INSERT INTO panier (membre_id, deleted_at) VALUES (?, now()) RETURNING id",
                Long.class, membre);
        long service = jdbc.queryForObject("SELECT min(id) FROM service", Long.class);
        long vehicule = jdbc.queryForObject("INSERT INTO vehicule (membre_id, plaque, marque, modele, motorisation) "
                + "VALUES (?, 'SCH-V84', 'VW', 'Golf', 'DIESEL') RETURNING id", Long.class, membre);
        return new long[]{panier, service, vehicule};
    }

    @Test
    @Transactional
    @DisplayName("une prestation vise un véhicule une seule fois dans un panier (V84)")
    void prestationUneFoisParVehicule() {
        long[] ids = panierServiceEtVehicule();
        jdbc.queryForObject(LIGNE_PANIER_VEHICULE, Long.class, ids[0], ids[1], ids[2]);
        assertThatThrownBy(() -> jdbc.queryForObject(LIGNE_PANIER_VEHICULE, Long.class, ids[0], ids[1], ids[2]))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_ligne_panier_prestation_vehicule");
    }

    @Test
    @Transactional
    @DisplayName("un véhicule supprimé physiquement libère la ligne qui le visait (V84)")
    void vehiculeSupprimeLibereLaLigne() {
        long[] ids = panierServiceEtVehicule();
        long ligne = jdbc.queryForObject(LIGNE_PANIER_VEHICULE, Long.class, ids[0], ids[1], ids[2]);
        jdbc.update("DELETE FROM vehicule WHERE id = ?", ids[2]);
        assertThat(jdbc.queryForObject("SELECT vehicule_id FROM ligne_panier WHERE id = ?", Long.class, ligne))
                .isNull();
    }

    /** Le jeton de création n'a plus de valeur par défaut depuis V86, l'auteur suit la date de révocation. */
    private static final String CLEF_API = "INSERT INTO clef_api (libelle, clef_hachee, prefixe, portee_ecriture, "
            + "portee_suppression, actif, revoquee_le, revoquee_par, jeton_creation) "
            + "SELECT 'Stock', ?, 'asp_AbCd1234', ?, ?, ?, r.le, CASE WHEN r.le IS NOT NULL THEN 'gerant@exemple.be' END, "
            + "gen_random_uuid() FROM (SELECT CAST(? AS timestamptz) AS le) r";

    @Test
    @Transactional
    @DisplayName("une clé d'API porte au moins une portée (V85)")
    void clefApiSansPortee() {
        jdbc.update(CLEF_API, "1".repeat(64), true, false, true, null);
        assertThatThrownBy(() -> jdbc.update(CLEF_API, "2".repeat(64), false, false, true, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_clef_api_portee");
    }

    private static final Timestamp REVOQUEE_LE = Timestamp.from(Instant.parse("2026-12-02T10:00:00Z"));

    @Test
    @Transactional
    @DisplayName("une clé d'API révoquée n'est plus active (V85)")
    void clefApiRevoqueeInactive() {
        jdbc.update(CLEF_API, "3".repeat(64), true, true, false, REVOQUEE_LE);
        assertThatThrownBy(() -> jdbc.update(CLEF_API, "4".repeat(64), true, false, true, REVOQUEE_LE))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_clef_api_revocation");
    }

    @Test
    @Transactional
    @DisplayName("une clé d'API inactive porte sa date de révocation (V85)")
    void clefApiInactiveRevoquee() {
        assertThatThrownBy(() -> jdbc.update(CLEF_API, "5".repeat(64), true, false, false, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_clef_api_revocation");
    }

    @Test
    @Transactional
    @DisplayName("une révocation porte son auteur (V86)")
    void clefApiRevocationSansAuteur() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO clef_api (libelle, clef_hachee, prefixe, portee_ecriture, "
                + "actif, revoquee_le, jeton_creation) VALUES ('Stock', ?, 'asp_AbCd1234', TRUE, FALSE, now(), "
                + "gen_random_uuid())", "6".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_clef_api_revoquee_par");
    }

    @Test
    @Transactional
    @DisplayName("un jeton de création ne donne qu'une clé (V86)")
    void clefApiJetonUnique() {
        String insertion = "INSERT INTO clef_api (libelle, clef_hachee, prefixe, portee_ecriture, jeton_creation) "
                + "VALUES ('Stock', ?, 'asp_AbCd1234', TRUE, CAST(? AS uuid))";
        String jeton = "0d5f1c1e-6f0e-4a57-9d0b-1f1f6a4f8a01";
        jdbc.update(insertion, "7".repeat(64), jeton);
        assertThatThrownBy(() -> jdbc.update(insertion, "8".repeat(64), jeton))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_clef_api_jeton_creation");
    }

    @Test
    @Transactional
    @DisplayName("une clé d'API créée ne change plus (V86)")
    void clefApiImmuable() {
        jdbc.update(CLEF_API, "9".repeat(64), true, false, true, null);
        assertThatThrownBy(() -> jdbc.update("UPDATE clef_api SET portee_suppression = TRUE WHERE clef_hachee = ?",
                "9".repeat(64)))
                .hasMessageContaining("immuable");
    }

    @Test
    @Transactional
    @DisplayName("une clé d'API ne se supprime pas (V86)")
    void clefApiSansSuppression() {
        jdbc.update(CLEF_API, "a".repeat(64), true, false, true, null);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM clef_api WHERE clef_hachee = ?", "a".repeat(64)))
                .hasMessageContaining("elle se révoque");
    }

    @Test
    @Transactional
    @DisplayName("une clé d'idempotence ne sert qu'une fois par clé d'API (V87)")
    void idempotenceUneFoisParClef() {
        jdbc.update(CLEF_API, "b".repeat(64), true, false, true, null);
        String insertion = "INSERT INTO idempotence_api (clef_reference, cle, empreinte_requete, reference_ressource) "
                + "SELECT reference, CAST(? AS uuid), ?, gen_random_uuid() FROM clef_api WHERE clef_hachee = ?";
        String cle = "5b0c8a52-3a0e-4f52-8a55-0c4b7f3f9a10";
        jdbc.update(insertion, cle, "c".repeat(64), "b".repeat(64));
        assertThatThrownBy(() -> jdbc.update(insertion, cle, "d".repeat(64), "b".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_idempotence_api");
    }

    @Test
    @Transactional
    @DisplayName("une annulation par le garage naît validée et motivée (V88)")
    void annulationParLeGarageMotivee() {
        // La contrainte de la ligne est contrôlée avant la clé étrangère : aucune commande à semer.
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO demande_annulation (commande_id, origine, statut) VALUES (0, 'GARAGE', 'EN_ATTENTE')"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_demande_annulation_garage");
    }

    @Test
    @Transactional
    @DisplayName("l'origine d'une annulation est le membre ou le garage (V88)")
    void origineDUneAnnulation() {
        // Ligne valide pour les autres contraintes, que PostgreSQL contrôle par ordre de nom.
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO demande_annulation (commande_id, origine, statut, motif_decision, decide_par, "
                        + "decide_le, avoir_id) VALUES (0, 'ATELIER', 'VALIDEE', 'Motif', 0, now(), 0)"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_demande_annulation_origine");
    }

    @Test
    @DisplayName("la page de paiement d'une tentative est facultative et sans longueur imposée (V89)")
    void pageDePaiementDeLaTentative() {
        // Facultative : les tentatives d'avant V89 n'en ont pas. Sans longueur : celle de
        // l'adresse appartient au prestataire.
        assertThat(jdbc.queryForMap(
                "SELECT data_type, is_nullable, character_maximum_length FROM information_schema.columns "
                        + "WHERE table_name = 'paiement' AND column_name = 'url_paiement'"))
                .containsEntry("data_type", "text")
                .containsEntry("is_nullable", "YES")
                .containsEntry("character_maximum_length", null);
    }

    private static final String FIGER_LE_VEHICULE =
            "UPDATE ligne_panier SET vehicule_plaque = ?, vehicule_chassis = ? WHERE id = ?";

    @Test
    @Transactional
    @DisplayName("une ligne encore au panier ne porte pas de véhicule figé (V89_1)")
    void vehiculeFigeReserveALaCommande() {
        long[] ids = panierServiceEtVehicule();
        long ligne = jdbc.queryForObject(LIGNE_PANIER_VEHICULE, Long.class, ids[0], ids[1], ids[2]);

        assertThatThrownBy(() -> jdbc.update(FIGER_LE_VEHICULE, "SCH-V84", null, ligne))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_ligne_vehicule_fige");
    }

    @Test
    @Transactional
    @DisplayName("le châssis figé ne va pas sans la plaque (V89_1)")
    void chassisFigeSansPlaque() {
        long[] ids = panierServiceEtVehicule();
        long ligne = jdbc.queryForObject(LIGNE_PANIER_VEHICULE, Long.class, ids[0], ids[1], ids[2]);

        assertThatThrownBy(() -> jdbc.update(FIGER_LE_VEHICULE, null, "WVWZZZ1KZAW000001", ligne))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_ligne_vehicule_fige");
    }

    @Test
    @DisplayName("plaque et châssis figés de la ligne : facultatifs, aux longueurs de ceux du véhicule (V89_1)")
    void colonnesDuVehiculeFige() {
        assertThat(jdbc.queryForList(
                "SELECT column_name, is_nullable, character_maximum_length FROM information_schema.columns "
                        + "WHERE table_name = 'ligne_panier' "
                        + "AND column_name IN ('vehicule_plaque', 'vehicule_chassis') ORDER BY column_name"))
                .extracting(c -> c.get("column_name") + " " + c.get("is_nullable") + " "
                        + c.get("character_maximum_length"))
                .containsExactly("vehicule_chassis YES 20", "vehicule_plaque YES 15");
    }

    @Test
    @DisplayName("le véhicule de la facture d'atelier est figé avec elle, et réservé à elle (V89_2)")
    void vehiculeDeLaFacture() {
        assertThat(jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'facture' "
                        + "AND column_name LIKE 'vehicule%' AND is_nullable = 'YES' ORDER BY column_name", String.class))
                .containsExactly("vehicule_chassis", "vehicule_kilometrage", "vehicule_plaque");
        assertThat(jdbc.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_facture_vehicule'",
                String.class))
                .contains("intervention_id IS NOT NULL");
        // Le déclencheur d'immuabilité surveille les trois colonnes : une facture émise ne
        // change pas de véhicule.
        assertThat(jdbc.queryForObject(
                "SELECT prosrc FROM pg_proc WHERE proname = 'fn_facture_immuable'", String.class))
                .contains("vehicule_plaque", "vehicule_chassis", "vehicule_kilometrage");
    }

    @Test
    @DisplayName("la confirmation d'un relevé inférieur ne va pas sans relevé (V89_3)")
    void confirmationDuReleveInferieur() {
        assertThat(jdbc.queryForMap(
                "SELECT is_nullable, character_maximum_length FROM information_schema.columns "
                        + "WHERE table_name = 'intervention' AND column_name = 'releve_inferieur_confirme_par'"))
                .containsEntry("is_nullable", "YES")
                .containsEntry("character_maximum_length", 120);
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'ck_intervention_releve_confirme'", String.class))
                .contains("kilometrage_releve IS NOT NULL");
    }

    @Test
    @DisplayName("la plaque et le châssis figés à la clôture vont ensemble, sur un dossier clos seulement (V89_4)")
    void vehiculeFigeSurLeDossierClos() {
        assertThat(jdbc.queryForList(
                "SELECT column_name || ' ' || is_nullable || ' ' || character_maximum_length "
                        + "FROM information_schema.columns WHERE table_name = 'intervention' "
                        + "AND column_name IN ('plaque_cloture', 'chassis_cloture') ORDER BY column_name", String.class))
                .containsExactly("chassis_cloture YES 20", "plaque_cloture YES 15");
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'ck_intervention_vehicule_cloture'", String.class))
                .contains("chassis_cloture IS NOT NULL", "TERMINEE");
    }

    @Test
    @DisplayName("la notification garde son objet par type et référence, jamais par adresse, et trois valeurs au plus (V89_6)")
    void objetEtValeursDeLaNotification() {
        assertThat(jdbc.queryForList(
                "SELECT column_name || ' ' || data_type || ' ' || is_nullable "
                        + "FROM information_schema.columns WHERE table_name = 'notification' "
                        + "AND column_name IN ('cible_type', 'cible_reference', 'valeur_2', 'valeur_3') ORDER BY column_name",
                String.class))
                .containsExactly("cible_reference uuid YES", "cible_type character varying YES",
                        "valeur_2 text YES", "valeur_3 text YES");
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'ck_notification_cible'", String.class))
                .contains("COMMANDE", "RENDEZ_VOUS", "INTERVENTION", "FIL", "cible_reference IS NOT NULL");
    }

    @Test
    @DisplayName("le créneau choisi se garde sur une ligne de prestation de commande, jamais au panier ni sur une pièce (V89_7)")
    void creneauChoisiSurLaLigneDeCommande() {
        assertThat(jdbc.queryForObject("SELECT data_type || ' ' || is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'ligne_panier' AND column_name = 'creneau_choisi'", String.class))
                .isEqualTo("timestamp with time zone YES");
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'ck_ligne_creneau_choisi'", String.class))
                .contains("service_id IS NOT NULL", "commande_id IS NOT NULL");
    }

    @Test
    @DisplayName("fil rattaché à un rendez-vous ou à un dossier, jamais aux deux, date prévue d'un rendez-vous honoré, châssis remplacé (V89_8)")
    void filDuRendezVousEtTracesDeCloture() {
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'ck_conversation_un_seul_rattachement'", String.class))
                .contains("rdv_id IS NULL", "intervention_id IS NULL");
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'ck_rdv_date_prevue'", String.class))
                .contains("debut_prevu IS NULL", "HONORE");
        assertThat(jdbc.queryForObject("SELECT character_maximum_length FROM information_schema.columns "
                + "WHERE table_name = 'intervention' AND column_name = 'chassis_remplace'", Integer.class))
                .isEqualTo(20);
    }
}
