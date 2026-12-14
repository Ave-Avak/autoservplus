package be.autoservplus.rgpd.service;

import be.autoservplus.avis.domain.Avis;
import be.autoservplus.devis.repository.DevisRepository;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.CodeSecoursRepository;
import be.autoservplus.identite.repository.EvenementSecuriteCompteRepository;
import be.autoservplus.identite.repository.HistoriqueStatutUtilisateurRepository;
import be.autoservplus.identite.repository.ModificationCompteRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.identite.service.HistoriqueModificationsCompte;
import be.autoservplus.reservation.repository.AbonnementAgendaRepository;
import be.autoservplus.rgpd.repository.AbonnementAgendaExportRepository;
import be.autoservplus.rgpd.repository.AvisExportRepository;
import be.autoservplus.rgpd.repository.CommandeExportRepository;
import be.autoservplus.rgpd.repository.ConsentementExportRepository;
import be.autoservplus.rgpd.repository.ConversationExportRepository;
import be.autoservplus.rgpd.repository.DevisExportRepository;
import be.autoservplus.rgpd.repository.DonneesDuMembreSuppressionRepository;
import be.autoservplus.rgpd.repository.EchangesSuppressionRepository;
import be.autoservplus.rgpd.repository.FactureExportRepository;
import be.autoservplus.rgpd.repository.InterventionExportRepository;
import be.autoservplus.rgpd.repository.NotificationExportRepository;
import be.autoservplus.rgpd.repository.PhotoExportRepository;
import be.autoservplus.rgpd.repository.RdvExportRepository;
import be.autoservplus.rgpd.repository.VehiculeAnonymisationRepository;
import be.autoservplus.rgpd.repository.VehiculeExportRepository;
import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.repository.PanierRepository;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Chaque table qui tient une donnée du membre est couverte par l'export (F22) et par la
 * suppression du compte (F23). La liste des tables vient de {@code pg_constraint} : toute table
 * qui référence {@code utilisateur}, ou l'un des objets du membre ({@code vehicule},
 * {@code commande}, {@code rdv}, {@code intervention}, {@code conversation}). Une table qu'une
 * migration ajoute sans entrer dans {@link #COUVERTURE} fait échouer le test.
 *
 * <p>Pour chaque table, la couverture se déclare des deux côtés. À l'export : la requête ou la
 * méthode qui la lit, ou la raison de son exclusion. À la suppression : la requête ou la méthode
 * qui l'efface ou l'anonymise, ou la raison de sa conservation. Une preuve est vérifiée : la
 * classe nommée est bien utilisée par le service (champ de {@code ExportDonneesService} ou de
 * {@code SuppressionCompteService}, ou entité anonymisée par lui), et le fragment de requête ou
 * la méthode existe. Les colonnes d'audit de chaque table sont en plus vérifiées dans la liste
 * que balaie la suppression ({@code fn_tables_traces_audit}).</p>
 */
@SpringBootTest
@DisplayName("Tables du membre : export et suppression du compte (intégration)")
class TablesDuMembreIT extends SocleIntegration {

    /** Ce que la suppression du compte fait d'une table. */
    enum Traitement { EFFACEE, ANONYMISEE, CONSERVEE }

    /** Classe utilisée par le service, et fragment de requête ou nom de méthode qui atteint la table. */
    record Preuve(Class<?> classe, String fragment) {
    }

    /** Lue par l'export, ou exclue avec sa raison. */
    record Export(Preuve preuve, String exclusion) {
        static Export lue(Class<?> classe, String fragment) {
            return new Export(new Preuve(classe, fragment), null);
        }

        static Export exclue(String raison) {
            return new Export(null, raison);
        }
    }

    /** Traitement à la suppression, avec sa preuve, ou sa raison pour une table conservée. */
    record Suppression(Traitement traitement, Preuve preuve, String raison) {
        static Suppression par(Traitement traitement, Class<?> classe, String fragment) {
            return new Suppression(traitement, new Preuve(classe, fragment), null);
        }

        static Suppression par(Traitement traitement, Class<?> classe, String fragment, String raison) {
            return new Suppression(traitement, new Preuve(classe, fragment), raison);
        }

        static Suppression conservee(String raison) {
            return new Suppression(Traitement.CONSERVEE, null, raison);
        }
    }

    record Couverture(Export export, Suppression suppression) {
    }

    private static final Set<String> RACINES =
            Set.of("utilisateur", "vehicule", "commande", "rdv", "intervention", "conversation");

    private static final Map<String, Couverture> COUVERTURE = new TreeMap<>(Map.ofEntries(
            Map.entry("utilisateur", new Couverture(
                    Export.lue(UtilisateurRepository.class, "findByEmail"),
                    Suppression.par(Traitement.ANONYMISEE, Utilisateur.class, "anonymiser"))),
            Map.entry("vehicule", new Couverture(
                    Export.lue(VehiculeExportRepository.class, "from vehicule v"),
                    Suppression.par(Traitement.ANONYMISEE, VehiculeAnonymisationRepository.class,
                            "delete from vehicule where id = :id"))),
            Map.entry("abonnement_agenda", new Couverture(
                    Export.lue(AbonnementAgendaExportRepository.class, "from abonnementagenda a"),
                    Suppression.par(Traitement.EFFACEE, AbonnementAgendaRepository.class,
                            "delete from abonnement_agenda"))),
            Map.entry("avis", new Couverture(
                    Export.lue(AvisExportRepository.class, "from avis a"),
                    Suppression.par(Traitement.ANONYMISEE, Avis.class, "anonymiserCommentaire"))),
            Map.entry("code_secours", new Couverture(
                    Export.exclue("Empreintes de secrets de connexion : les communiquer affaiblirait le compte "
                            + "(rgpd.export.exclusion.secrets)."),
                    Suppression.par(Traitement.ANONYMISEE, CodeSecoursRepository.class, "invaliderUtilisables"))),
            Map.entry("commande", new Couverture(
                    Export.lue(CommandeExportRepository.class, "from commande c"),
                    Suppression.conservee("Pièce du contrat et de la facture, conservée sept ans (Code de la TVA, "
                            + "art. 60) : le membre n'y est plus désigné que par son compte anonymisé."))),
            Map.entry("ligne_panier", new Couverture(
                    Export.lue(CommandeExportRepository.class, "from lignepanier l"),
                    Suppression.par(Traitement.EFFACEE, DonneesDuMembreSuppressionRepository.class,
                            "delete from ligne_panier where commande_id is null",
                            "Les lignes du panier sont effacées. Celles d'une commande restent avec elle, pièce "
                                    + "du contrat et de la facture."))),
            Map.entry("panier", new Couverture(
                    Export.lue(PanierRepository.class, "findByMembreEmail"),
                    Suppression.par(Traitement.EFFACEE, DonneesDuMembreSuppressionRepository.class,
                            "delete from ligne_panier where commande_id is null"))),
            Map.entry("consentement", new Couverture(
                    Export.lue(ConsentementExportRepository.class, "from consentement c"),
                    Suppression.par(Traitement.ANONYMISEE, DonneesDuMembreSuppressionRepository.class,
                            "update consentement set adresse_ip = null"))),
            Map.entry("conversation", new Couverture(
                    Export.lue(ConversationExportRepository.class, "from conversation c"),
                    Suppression.par(Traitement.EFFACEE, EchangesSuppressionRepository.class,
                            "delete from conversation"))),
            Map.entry("message", new Couverture(
                    Export.lue(ConversationExportRepository.class, "c.messages"),
                    Suppression.par(Traitement.EFFACEE, EchangesSuppressionRepository.class,
                            "delete from conversation"))),
            Map.entry("devis", new Couverture(
                    Export.lue(DevisExportRepository.class, "from devis d"),
                    Suppression.par(Traitement.EFFACEE, DevisRepository.class, "delete from devis"))),
            Map.entry("evenement_securite_compte", new Couverture(
                    Export.lue(EvenementSecuriteCompteRepository.class, "evenementsDe"),
                    Suppression.conservee("Type et heure d'un événement de sécurité, sans adresse IP ni texte : "
                            + "rattachés au compte anonymisé, ils ne désignent plus personne."))),
            Map.entry("facture", new Couverture(
                    Export.lue(FactureExportRepository.class, "from facture f"),
                    Suppression.conservee("Conservée sept ans avec le nom et l'adresse figés à l'émission "
                            + "(Code de la TVA, art. 60, AR n° 1, art. 5, § 1er)."))),
            Map.entry("historique_modification_catalogue", new Couverture(
                    Export.exclue("Journal du catalogue : seul un administrateur en est l'auteur, il ne porte "
                            + "aucune donnée d'un membre."),
                    Suppression.conservee("Aucune donnée d'un membre."))),
            Map.entry("historique_modification_compte", new Couverture(
                    Export.lue(ModificationCompteRepository.class, "historiqueDe"),
                    Suppression.par(Traitement.ANONYMISEE, HistoriqueModificationsCompte.class, "effacerValeurs"))),
            Map.entry("intervention", new Couverture(
                    Export.lue(InterventionExportRepository.class, "from intervention i"),
                    Suppression.par(Traitement.ANONYMISEE, VehiculeAnonymisationRepository.class,
                            "update intervention set note_interne = null"))),
            Map.entry("ligne_intervention", new Couverture(
                    Export.lue(InterventionExportRepository.class, "i.lignes"),
                    Suppression.conservee("Travaux et montants du dossier, pièce comptable de la facture "
                            + "d'atelier : sans texte sur la personne."))),
            Map.entry("notification", new Couverture(
                    Export.lue(NotificationExportRepository.class, "from notification n"),
                    Suppression.par(Traitement.EFFACEE, EchangesSuppressionRepository.class,
                            "delete from notification"))),
            Map.entry("photo", new Couverture(
                    Export.lue(PhotoExportRepository.class, "from photo p"),
                    Suppression.conservee("Photos du dossier d'atelier conservé : preuve de l'état du véhicule "
                            + "en cas de litige (RGPD, art. 17.3.e)."))),
            Map.entry("rdv", new Couverture(
                    Export.lue(RdvExportRepository.class, "from rdv r"),
                    Suppression.par(Traitement.ANONYMISEE, DonneesDuMembreSuppressionRepository.class,
                            "update rdv set commentaire = null"))),
            Map.entry("rdv_service", new Couverture(
                    Export.lue(RdvExportRepository.class, "r.lignes"),
                    Suppression.conservee("Prestations du rendez-vous conservé, sans texte sur la personne."))),
            Map.entry("demande_annulation", new Couverture(
                    Export.lue(CommandeExportRepository.class, "from demandeannulation d"),
                    Suppression.par(Traitement.ANONYMISEE, DonneesDuMembreSuppressionRepository.class,
                            "update demande_annulation set motif_membre = null"))),
            Map.entry("paiement", new Couverture(
                    Export.lue(CommandeExportRepository.class, "from paiement p"),
                    Suppression.conservee("Pièce de l'encaissement et du remboursement, conservée avec la commande "
                            + "et la facture (Code de la TVA, art. 60) : aucune donnée de carte, aucun texte sur "
                            + "la personne."))),
            Map.entry("retenue_creneau", new Couverture(
                    Export.lue(CommandeExportRepository.class, "from retenuecreneau r"),
                    Suppression.conservee("Créneau retenu pendant le paiement, lié à la commande conservée : le "
                            + "véhicule qu'il désigne est anonymisé, jamais supprimé."))),
            Map.entry("historique_modification_commande", new Couverture(
                    Export.lue(CommandeExportRepository.class, "from modificationcommande m"),
                    Suppression.conservee("Preuve de la date de remise des pièces, point de départ du délai de "
                            + "rétractation : une date et un auteur du garage."))),
            Map.entry("historique_piece_incluse", new Couverture(
                    Export.lue(InterventionExportRepository.class, "from historiquepieceincluse h"),
                    Suppression.conservee("Journal de l'atelier sur les pièces du dossier conservé, sans texte "
                            + "sur la personne."))),
            Map.entry("historique_statut_intervention", new Couverture(
                    Export.lue(InterventionExportRepository.class, "from historiquestatutintervention h"),
                    Suppression.conservee("Chronologie du dossier conservé : statuts, dates et un motif codé, sans "
                            + "texte sur la personne."))),
            Map.entry("historique_statut_utilisateur", new Couverture(
                    Export.lue(HistoriqueStatutUtilisateurRepository.class, "historiqueDe"),
                    Suppression.par(Traitement.ANONYMISEE, DonneesDuMembreSuppressionRepository.class,
                            "update historique_statut_utilisateur set motif = :marqueur"))),
            Map.entry("reservation_parking", new Couverture(
                    Export.exclue("Table du parking (V8) qu'aucun code de l'application n'écrit ni ne lit : "
                            + "elle ne contient aucune ligne."),
                    Suppression.conservee("Aucune ligne. Le véhicule qu'elle désignerait est compté et "
                            + "anonymisé, jamais supprimé (VehiculeAnonymisationRepository).")))));

    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("chaque table qui référence le membre ou ses objets est couverte par l'export et la suppression")
    void chaqueTableEstCouverte() {
        Map<String, String> tables = tablesDuMembre();
        Set<String> absentes = new TreeSet<>(tables.keySet());
        absentes.removeAll(COUVERTURE.keySet());
        List<String> manquantes = new ArrayList<>();
        absentes.forEach(table -> manquantes.add(table + " :" + tables.get(table)));

        assertThat(manquantes).as("tables reliées au membre absentes de la liste de couverture").isEmpty();
        assertThat(tables.keySet()).as("tables de la liste qui ne sont plus reliées au membre")
                .containsAll(COUVERTURE.keySet());
    }

    @Test
    @DisplayName("chaque preuve désigne une classe utilisée par le service et une requête ou méthode existante")
    void preuvesVerifiees() {
        COUVERTURE.forEach((table, couverture) -> {
            Export export = couverture.export();
            if (export.preuve() == null) {
                assertThat(export.exclusion()).as("raison de l'exclusion de " + table).isNotBlank();
            } else {
                verifier(table, export.preuve(), ExportDonneesService.class);
            }
            Suppression suppression = couverture.suppression();
            if (suppression.preuve() == null) {
                assertThat(suppression.traitement()).as(table).isEqualTo(Traitement.CONSERVEE);
                assertThat(suppression.raison()).as("raison de la conservation de " + table).isNotBlank();
            } else {
                verifier(table, suppression.preuve(), SuppressionCompteService.class);
            }
        });
    }

    @Test
    @DisplayName("les colonnes d'audit de chaque table du membre sont balayées à la suppression")
    void colonnesDAuditBalayees() {
        Set<String> balayees = new TreeSet<>(jdbc.queryForList(
                "SELECT nom_table || '.' || nom_colonne FROM fn_tables_traces_audit()", String.class));
        Set<String> tables = tablesDuMembre().keySet();
        List<String> oubliees = jdbc.queryForList("""
                        SELECT table_name || '.' || column_name FROM information_schema.columns
                        WHERE table_schema = current_schema() AND column_name IN ('created_by', 'updated_by')
                        ORDER BY 1""", String.class).stream()
                .filter(colonne -> tables.contains(colonne.substring(0, colonne.indexOf('.'))))
                .filter(colonne -> !balayees.contains(colonne))
                .toList();
        assertThat(oubliees).as("colonnes d'audit des tables du membre absentes de fn_tables_traces_audit")
                .isEmpty();
    }

    /** Tables qui référencent le membre ou l'un de ses objets, avec leurs clés et règles ON DELETE. */
    private Map<String, String> tablesDuMembre() {
        List<Map<String, Object>> lignes = jdbc.queryForList("""
                SELECT c.conrelid::regclass::text AS tab, a.attname AS col, c.confrelid::regclass::text AS cible,
                       c.confdeltype::text AS regle
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
                WHERE c.contype = 'f' AND c.confrelid::regclass::text IN (?, ?, ?, ?, ?, ?)
                ORDER BY 1, 2""", RACINES.toArray());
        Map<String, String> tables = new TreeMap<>();
        lignes.forEach(ligne -> tables.merge((String) ligne.get("tab"),
                " " + ligne.get("col") + " vers " + ligne.get("cible") + " (ON DELETE " + ligne.get("regle") + ")",
                String::concat));
        tables.putIfAbsent("utilisateur", " table du compte");
        return tables;
    }

    private static void verifier(String table, Preuve preuve, Class<?> service) {
        Class<?> classe = preuve.classe();
        boolean entite = classe.isAnnotationPresent(Entity.class);
        boolean utilisee = Arrays.stream(service.getDeclaredFields()).map(Field::getType).anyMatch(classe::equals);
        assertThat(entite || utilisee).as(table + " : " + classe.getSimpleName() + " utilisée par "
                + service.getSimpleName()).isTrue();
        String fragment = preuve.fragment().toLowerCase(Locale.ROOT);
        boolean atteinte = Arrays.stream(classe.getMethods()).anyMatch(methode ->
                methode.getName().equalsIgnoreCase(preuve.fragment()) || requete(methode).contains(fragment));
        assertThat(atteinte).as(table + " : « " + preuve.fragment() + " » dans " + classe.getSimpleName()).isTrue();
    }

    private static String requete(Method methode) {
        Query query = methode.getAnnotation(Query.class);
        return query == null ? "" : query.value().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
