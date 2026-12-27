package be.autoservplus.demonstration;

import be.autoservplus.vente.domain.DelaiRetractation;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Règles du jeu de démonstration qui se lisent en SQL seul, sur une base où la graine vient
 * d'être jouée. Partagées par {@code GraineDemonstrationIT}, qui joue la graine à l'heure du
 * build par l'application elle-même, et par {@code GraineAHeureDecaleeIT}, qui la joue à des
 * heures choisies sous une horloge de base décalée.
 *
 * <p>Le moment de référence est toujours {@code now()} de la base, jamais l'horloge de la
 * JVM : sous une horloge décalée, seule la base est à l'heure du déploiement simulé.</p>
 */
final class ReglesDeLaGraine {

    /**
     * Colonnes qui disent un moment à venir par nature : début et fin d'un rendez-vous, d'une
     * fermeture ou d'un créneau retenu, échéance d'un jeton, d'un verrou ou de la réponse du garage
     * à une demande, créneau choisi à la commande, entrée en vigueur d'une version de document
     * annoncée à l'avance.
     */
    private static final Set<String> HORODATAGES_A_VENIR = Set.of("debut", "fin", "debut_prevu", "fin_prevue",
            "creneau_choisi", "date_expiration", "verrouille_jusqu_a", "jeton_expiration",
            "jeton_reinitialisation_expiration", "jeton_definition_expiration", "jeton_changement_expiration",
            "echeance_reponse", "date_effet");

    /** Chaque compteur annuel et le document qu'il numérote. */
    private static final Map<String, DocumentNumerote> COMPTEURS = Collections.unmodifiableSortedMap(new TreeMap<>(Map.of(
            "compteur_avoir", DocumentNumerote.parNumero("avoir"),
            "compteur_commande", DocumentNumerote.parNumero("commande"),
            "compteur_devis", DocumentNumerote.parNumero("devis"),
            "compteur_facture", new DocumentNumerote("facture", "exercice", "sequence_annuelle"),
            "compteur_fil", DocumentNumerote.parNumero("conversation"),
            "compteur_intervention", DocumentNumerote.parNumero("intervention"),
            "compteur_rdv", DocumentNumerote.parNumero("rdv"))));

    private final JdbcTemplate jdbc;

    ReglesDeLaGraine(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Chaque fichier de db/migration et de db/demo est inscrit à l'historique de Flyway, sans échec. */
    void toutesLesMigrationsSontAppliquees() throws IOException {
        Set<String> fichiers = new TreeSet<>();
        fichiers.addAll(versionsDu("db/migration"));
        fichiers.addAll(versionsDu("db/demo"));

        Set<String> appliquees = new TreeSet<>(jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL", String.class));

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE NOT success", Long.class)).isZero();
        assertThat(appliquees).isEqualTo(fichiers);
    }

    /** Chaque table porte le nombre de lignes attendu, et aucune table n'est oubliée. */
    void lignesParTable() {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                ORDER BY table_name
                """, String.class);
        Map<String, Long> lues = new LinkedHashMap<>();
        tables.forEach(table -> lues.put(table,
                jdbc.queryForObject("SELECT count(*) FROM \"" + table + "\"", Long.class)));

        // Les notifications de V928 suivent des événements que V923 pose à heure fixe d'un jour
        // relatif au déploiement (08:00, 13:00) : selon l'heure où la graine est jouée, un
        // événement de la journée est passé ou à venir, et sa notification déposée ou non. Leur
        // nombre varie d'une ou deux selon l'heure, et se compare à cette marge près. Les autres
        // tables ne dépendent pas de l'heure.
        long notifications = lues.remove("notification");
        Map<String, Long> attendues = new LinkedHashMap<>(lignesAttendues());
        long notificationsAttendues = attendues.remove("notification");
        assertThat(lues).isEqualTo(attendues);
        assertThat(notifications).isBetween(notificationsAttendues - 2, notificationsAttendues + 2);
    }

    /** Factures, notes de crédit et commandes : une suite continue par exercice, dans l'ordre des dates. */
    void numerosDansLOrdreDesDates() {
        // Une facture émise après une autre ne porte jamais un numéro plus petit dans son exercice.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT date_emission, lag(date_emission) OVER
                    (PARTITION BY exercice ORDER BY sequence_annuelle) AS precedente FROM facture) f
                WHERE f.precedente > f.date_emission""", Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT exercice, count(*) AS n, min(sequence_annuelle) AS premier,
                       max(sequence_annuelle) AS dernier FROM facture GROUP BY exercice) s
                WHERE s.premier <> 1 OR s.dernier <> s.n""", Long.class)).as("factures sans trou").isZero();
        // Même règle pour les notes de crédit, numérotées AV-AAAA-NNNN.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT date_emission, lag(date_emission) OVER
                    (PARTITION BY substring(numero FROM 4 FOR 4) ORDER BY substring(numero FROM 9)::int) AS precedente
                    FROM avoir) a
                WHERE a.precedente > a.date_emission""", Long.class)).as("notes de crédit dans l'ordre").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT count(*) AS n, min(substring(numero FROM 9)::int) AS premier,
                       max(substring(numero FROM 9)::int) AS dernier FROM avoir GROUP BY substring(numero FROM 4 FOR 4)) s
                WHERE s.premier <> 1 OR s.dernier <> s.n""", Long.class)).as("notes de crédit sans trou").isZero();
        // Et pour les commandes, CMD-AAAA-NNNN, que V998 peut faire reculer.
        assertThat(jdbc.queryForList("""
                SELECT c.numero FROM (SELECT numero, date_commande, lag(date_commande) OVER
                    (PARTITION BY substring(numero FROM 5 FOR 4) ORDER BY substring(numero FROM 10)::int) AS precedente
                    FROM commande) c
                WHERE c.precedente > c.date_commande""", String.class)).as("commandes dans l'ordre").isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT count(*) AS n, min(substring(numero FROM 10)::int) AS premier,
                       max(substring(numero FROM 10)::int) AS dernier FROM commande GROUP BY substring(numero FROM 5 FOR 4)) s
                WHERE s.premier <> 1 OR s.dernier <> s.n""", Long.class)).as("commandes sans trou").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n WHERE n.type = 'AVOIR_EMIS'
                AND NOT EXISTS (SELECT 1 FROM avoir a WHERE a.numero = n.corps)""", Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n WHERE n.type = 'RETRACTATION_ACCEPTEE'
                AND NOT EXISTS (SELECT 1 FROM avoir a WHERE a.numero = n.valeur_2)""", Long.class)).isZero();
        // Les notifications citent les numéros renumérotés.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n WHERE n.type IN ('COMMANDE_PAYEE', 'RETRACTATION_ACCEPTEE')
                AND NOT EXISTS (SELECT 1 FROM commande c WHERE c.numero = n.corps)""", Long.class)).isZero();
    }

    /** Gestes du garage dans ses heures d'ouverture, gestes du client entre 7 h et 22 h. */
    void heuresDesGestes() {
        // Le garage confirme, répond, clôt et émet dans ses heures. Le client paie et écrit
        // aussi le soir et le dimanche, jamais la nuit : la notification d'un paiement et
        // l'échéance d'une demande suivent la même règle.
        assertThat(jdbc.queryForList("""
                SELECT type || ' ' || corps FROM notification
                WHERE type NOT IN ('COMMANDE_PAYEE', 'COMMANDE_EXPIREE', 'RDV_EXPIRE', 'CRENEAU_CHOISI_PRIS',
                               'CRENEAU_PRIS_AVEC_RETRACTATION')
                  AND NOT """ + ouvert("date_envoi"),
                String.class)).as("notifications d'un geste du garage hors des heures d'ouverture").isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT type || ' ' || corps FROM notification
                WHERE type IN ('COMMANDE_PAYEE', 'COMMANDE_EXPIREE', 'RDV_EXPIRE', 'CRENEAU_CHOISI_PRIS',
                               'CRENEAU_PRIS_AVEC_RETRACTATION')
                  AND NOT """ + heureDuClient("date_envoi"),
                String.class)).as("notifications d'un geste du client la nuit").isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM message WHERE role_expediteur = 'ADMINISTRATEUR' AND NOT """ + ouvert("date_envoi"),
                Long.class)).as("messages du garage hors des heures d'ouverture").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM message WHERE role_expediteur = 'MEMBRE' AND NOT """ + heureDuClient("date_envoi"),
                Long.class)).as("messages du client la nuit").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM paiement WHERE NOT (""" + heureDuClient("created_at") + ") OR NOT ("
                + heureDuClient("coalesce(date_finalisation, created_at)") + ")",
                Long.class)).as("paiements la nuit").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (SELECT conversation_id, date_envoi, lag(date_envoi) OVER
                    (PARTITION BY conversation_id ORDER BY date_envoi, id) AS precedent FROM message) m
                WHERE m.precedent = m.date_envoi""", Long.class)).as("deux messages d'un fil à la même minute").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN rdv r ON r.numero = n.corps
                WHERE n.type IN ('RDV_CONFIRME', 'RDV_REFUSE') AND n.date_envoi < r.created_at""", Long.class))
                .as("rendez-vous confirmé avant d'être demandé").isZero();
        // Historique des dossiers (V994) : ouverture, changements d'état et clôture par le garage
        // dans ses heures d'ouverture, accord ou refus du client entre 7 h et 22 h.
        assertThat(jdbc.queryForList("""
                SELECT i.numero || ' ' || x.statut_apres FROM historique_statut_intervention x
                JOIN intervention i ON i.id = x.intervention_id JOIN utilisateur u ON u.id = x.auteur_id
                WHERE u.type_utilisateur = 'ADMINISTRATEUR' AND NOT """ + ouvert("x.horodatage"), String.class))
                .as("gestes du garage hors des heures d'ouverture dans l'historique des dossiers").isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM historique_statut_intervention x JOIN utilisateur u ON u.id = x.auteur_id
                WHERE u.type_utilisateur = 'MEMBRE' AND NOT """ + heureDuClient("x.horodatage"), Long.class))
                .as("accords du client la nuit").isZero();
        assertThat(jdbc.queryForList(
                "SELECT i.numero FROM intervention i WHERE NOT " + ouvert("i.created_at"), String.class))
                .as("dossiers ouverts hors des heures d'ouverture").isEmpty();
        // Une fermeture se pose au back-office, pendant les heures du garage (V998, V999).
        assertThat(jdbc.queryForList("SELECT i.motif || ' ' || i.created_at FROM indisponibilite i "
                + "WHERE i.deleted_at IS NULL AND NOT " + ouvert("i.created_at"), String.class))
                .as("fermetures posées hors des heures d'ouverture").isEmpty();
    }

    /** Aucun horodatage dans le futur, toutes tables confondues, hors début, fin et échéances. */
    void aucunHorodatageDansLeFutur() {
        // Un déploiement un dimanche a montré une fermeture créée le lundi suivant (V923). Toute
        // colonne horodatée du schéma est lue, une colonne ajoutée plus tard comprise.
        List<Map<String, Object>> colonnes = jdbc.queryForList("""
                SELECT table_name, column_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND data_type LIKE 'timestamp%'
                  AND table_name <> 'flyway_schema_history'
                ORDER BY table_name, column_name""");
        List<String> futurs = new ArrayList<>();
        for (Map<String, Object> c : colonnes) {
            String table = (String) c.get("table_name");
            String colonne = (String) c.get("column_name");
            if (HORODATAGES_A_VENIR.contains(colonne)) {
                continue;
            }
            Long n = jdbc.queryForObject("SELECT count(*) FROM \"%s\" WHERE \"%s\" > now()".formatted(table, colonne),
                    Long.class);
            if (n != null && n > 0) {
                futurs.add(table + "." + colonne + " (" + n + ")");
            }
        }
        assertThat(colonnes).as("colonnes horodatées lues").hasSizeGreaterThan(100);
        assertThat(futurs).as("horodatages dans le futur").isEmpty();
    }

    /**
     * Champs d'audit à la date métier, un dossier ouvert par véhicule, et le créneau choisi fermé
     * par le garage pendant le paiement (V994 à V998).
     */
    void auditEtCreneauPerdu() {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM historique_statut_intervention WHERE created_at <> horodatage", Long.class))
                .as("lignes d'historique créées à un autre instant que celui qu'elles décrivent").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM intervention i WHERE i.created_at <> (SELECT min(x.horodatage)
                    FROM historique_statut_intervention x WHERE x.intervention_id = i.id)""", Long.class))
                .as("dossiers créés à un autre instant que leur ouverture").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification WHERE created_at <> date_envoi""", Long.class)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT v.plaque FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
                WHERE i.statut NOT IN ('TERMINEE', 'ANNULEE') AND NOT (i.commande_id IS NOT NULL AND i.rdv_id IS NULL)
                GROUP BY v.plaque HAVING count(*) > 1""", String.class))
                .as("véhicules avec deux dossiers ouverts").isEmpty();
        // Créneau choisi fermé par le garage pendant le paiement (V996, à la place du cas de
        // V994 que la limite haute de 95 minutes rend impossible) : paiement reçu dans le délai,
        // retenue rendue au paiement faute de pouvoir poser le rendez-vous, fermeture posée entre
        // la commande et le paiement, aucun autre client sur ce créneau. La prestation reste à
        // planifier, la cliente est prévenue. Rien n'est entamé et le délai court : la
        // notification propose aussi la rétractation jusqu'à son dernier jour (V995).
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM commande c
                JOIN retenue_creneau r ON r.commande_id = c.id AND r.motif_liberation = 'ECHOUEE'
                                      AND r.liberee_le = c.date_paiement
                JOIN ligne_panier l ON l.commande_id = c.id AND l.creneau_choisi = r.debut
                WHERE c.statut = 'PAYEE' AND c.date_paiement <= c.date_commande + interval '30 minutes'
                  AND NOT EXISTS (SELECT 1 FROM rdv_service rs WHERE rs.ligne_panier_id = l.id)
                  AND NOT EXISTS (SELECT 1 FROM intervention i WHERE i.commande_id = c.id)
                  AND EXISTS (SELECT 1 FROM indisponibilite i WHERE i.poste_id IS NULL AND i.deleted_at IS NULL
                              AND i.debut <= r.debut AND i.fin >= r.fin
                              AND i.created_at > c.date_commande AND i.created_at < c.date_paiement)
                  AND NOT EXISTS (SELECT 1 FROM rdv x WHERE x.deleted_at IS NULL AND x.debut < r.fin
                                  AND x.fin > r.debut AND x.statut IN ('EN_ATTENTE', 'CONFIRME'))
                  AND EXISTS (SELECT 1 FROM notification n WHERE n.type = 'CRENEAU_PRIS_AVEC_RETRACTATION'
                              AND n.corps = c.numero)
                """, Long.class)).isEqualTo(1);
        Map<String, Object> creneauPerdu = jdbc.queryForMap("""
                SELECT n.valeur_3, c.date_commande FROM notification n JOIN commande c ON c.numero = n.corps
                WHERE n.type = 'CRENEAU_PRIS_AVEC_RETRACTATION'""");
        LocalDate commandee = ((Timestamp) creneauPerdu.get("date_commande")).toInstant()
                .atZone(ZoneId.of("Europe/Brussels")).toLocalDate();
        assertThat(creneauPerdu.get("valeur_3")).isEqualTo(DelaiRetractation.dernierJour(commandee).toString());
    }

    /** L'activité de la graine court jusqu'au jour du déploiement : factures, notes de crédit, nouveaux clients. */
    void activiteJusquAuDeploiement() {
        // Le tableau de bord lit les trente derniers jours. Une graine dont l'historique s'arrête
        // deux semaines avant le déploiement montre une courbe à plat le jour de la démonstration.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM facture WHERE date_emission > now()""", Long.class))
                .as("aucune facture émise après le déploiement").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT now() - max(date_emission) <= interval '3 days' FROM facture""", Boolean.class))
                .as("dernière facture émise au plus trois jours avant le déploiement").isTrue();
        assertThat(jdbc.queryForList("""
                SELECT s FROM generate_series(0, 3) AS s
                WHERE NOT EXISTS (SELECT 1 FROM facture f
                                  WHERE f.date_emission >= now() - make_interval(days => 7 * (s + 1))
                                    AND f.date_emission < now() - make_interval(days => 7 * s))""", Integer.class))
                .as("chacune des quatre semaines qui précèdent le déploiement porte du chiffre d'affaires").isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM avoir WHERE date_emission >= now() - interval '30 days'
                AND date_emission <= now()""", Long.class))
                .as("au moins une note de crédit dans les trente derniers jours").isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM utilisateur WHERE type_utilisateur = 'MEMBRE'
                AND coalesce(email_verifie_le, created_at) >= now() - interval '30 days'""", Long.class))
                .as("au moins un nouveau client dans les trente derniers jours").isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM commande WHERE date_paiement < created_at""", Long.class))
                .as("aucune commande payée avant d'être passée").isZero();
        // Atelier du jour : trois à cinq dossiers ouverts, dont un en attente de pièce. Les
        // dossiers nés d'une commande et sans rendez-vous attendent d'être planifiés, ailleurs.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM intervention WHERE statut NOT IN ('TERMINEE', 'ANNULEE')
                AND NOT (commande_id IS NOT NULL AND rdv_id IS NULL)""", Long.class))
                .as("dossiers ouverts à l'atelier").isBetween(3L, 5L);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM intervention WHERE statut = 'SUSPENDUE'""", Long.class))
                .as("au moins un dossier en attente de pièce").isPositive();
        // Une facture d'atelier se règle le jour de son émission et l'application n'a pas de
        // relance : aucune n'est laissée impayée.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM facture f WHERE f.intervention_id IS NOT NULL
                AND NOT EXISTS (SELECT 1 FROM encaissement e WHERE e.facture_id = f.id AND e.annule_le IS NULL)
                AND NOT EXISTS (SELECT 1 FROM avoir a WHERE a.facture_id = f.id)""", Long.class))
                .as("factures d'atelier impayées").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM intervention i JOIN rdv r ON r.id = i.rdv_id
                WHERE i.statut = 'TERMINEE' AND i.fin_reelle < r.fin - interval '10 minutes'""", Long.class))
                .as("dossier clôturé avant la fin de son rendez-vous").isZero();
        // Une commande payée n'attend son rendez-vous ou son dossier que quelques jours.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM commande c JOIN ligne_panier l ON l.commande_id = c.id AND l.service_id IS NOT NULL
                WHERE c.statut = 'PAYEE' AND c.date_paiement < now() - interval '7 days'
                  AND NOT EXISTS (SELECT 1 FROM rdv_service rs JOIN rdv r ON r.id = rs.rdv_id
                                  WHERE rs.ligne_panier_id = l.id AND r.statut IN ('EN_ATTENTE', 'CONFIRME', 'HONORE'))
                  AND NOT EXISTS (SELECT 1 FROM intervention i WHERE i.commande_id = c.id AND i.statut <> 'PLANIFIEE')""",
                Long.class)).as("commande payée qui attend depuis plus d'une semaine").isZero();
    }

    /** Les notifications mènent à leur objet, sauf le message de V900 dont le fil ne se retrouve pas. */
    void notificationsAvecLeurObjet() {
        assertThat(jdbc.queryForList("SELECT type FROM notification WHERE cible_type IS NULL", String.class))
                .containsExactly("MESSAGE_RECU");
        // Un texte par événement : une rétractation acceptée ne se lit pas « note de crédit émise ».
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification n JOIN avoir a ON a.numero = n.corps
                JOIN demande_annulation d ON d.avoir_id = a.id WHERE n.type = 'AVOIR_EMIS'""", Long.class)).isZero();
    }

    /** Un rendez-vous absent ou honoré est dans le passé, quel que soit le moment du déploiement. */
    void rendezVousPassesDansLePasse() {
        // L'absence se constate après le créneau : la graine ne montre pas un client absent
        // à un rendez-vous qui n'a pas encore eu lieu (V917).
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv WHERE statut IN ('ABSENT', 'HONORE') "
                + "AND fin > now()", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv WHERE statut = 'ABSENT'", Integer.class))
                .as("la graine garde son rendez-vous absent").isPositive();
        // Et un rendez-vous encore à honorer est à venir (règle 7 des écrans).
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rdv WHERE statut IN ('EN_ATTENTE', 'CONFIRME') "
                + "AND debut < now() AND deleted_at IS NULL", Integer.class)).as("rendez-vous à venir déjà passé").isZero();
    }

    /** Comptes en volume : statuts, journaux dans la vie du compte, preuves sur la version en vigueur. */
    void comptesEnVolume() {
        assertThat(jdbc.queryForList("SELECT statut, count(*) FROM utilisateur WHERE created_by = ? GROUP BY statut",
                ComptesDeLaGraine.MARQUE).stream()
                .collect(Collectors.toMap(l -> (String) l.get("statut"), l -> (Long) l.get("count"))))
                .isEqualTo(ComptesDeLaGraine.statuts());

        // Inscriptions étalées sur quinze mois, la dernière au moins deux mois avant le lancement.
        Map<String, Object> bornes = jdbc.queryForMap("""
                SELECT min(created_at) < now() - interval '14 months' AS ancienne,
                       max(created_at) < now() - interval '2 months' AS recente
                FROM utilisateur WHERE created_by = ?""", ComptesDeLaGraine.MARQUE);
        assertThat(bornes).containsEntry("ancienne", true).containsEntry("recente", true);

        // Chaque preuve porte la version en vigueur à sa date : aucune version du même
        // document n'a pris effet entre la version acceptée et l'acceptation.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM consentement c
                JOIN version_document v ON v.version = c.version_acceptee AND v.langue = 'fr'
                WHERE c.utilisateur_id IN (SELECT id FROM utilisateur WHERE created_by = ?)
                  AND (v.date_effet > c.date_consentement
                       OR EXISTS (SELECT 1 FROM version_document w
                                  WHERE w.type_document = v.type_document AND w.langue = 'fr'
                                    AND w.date_effet > v.date_effet AND w.date_effet <= c.date_consentement))
                """, Long.class, ComptesDeLaGraine.MARQUE)).as("preuve sur une version qui n'était pas en vigueur").isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM consentement c
                LEFT JOIN version_document v ON v.version = c.version_acceptee AND v.langue = 'fr'
                WHERE v.id IS NULL""", Long.class)).as("preuve sans texte").isZero();

        // Aucune ligne de journal avant l'inscription ni après l'anonymisation.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM utilisateur u
                JOIN (SELECT utilisateur_id, horodatage FROM historique_statut_utilisateur
                      UNION ALL SELECT utilisateur_id, horodatage FROM historique_modification_compte
                      UNION ALL SELECT utilisateur_id, horodatage FROM evenement_securite_compte
                      UNION ALL SELECT utilisateur_id, date_consentement FROM consentement) j
                  ON j.utilisateur_id = u.id
                WHERE u.created_by = ? AND (j.horodatage < u.created_at OR j.horodatage > coalesce(u.anonymise_le, now()))
                """, Long.class, ComptesDeLaGraine.MARQUE)).isZero();

        // Un compte suspendu ne se connecte pas : aucun événement entre une suspension et la
        // réactivation qui la suit, ni après la suspension en cours.
        assertThat(jdbc.queryForObject("""
                WITH suspensions AS (
                    SELECT s.utilisateur_id, s.horodatage AS debut,
                           coalesce((SELECT min(a.horodatage) FROM historique_statut_utilisateur a
                                     WHERE a.utilisateur_id = s.utilisateur_id AND a.statut_avant = 'SUSPENDU'
                                       AND a.horodatage > s.horodatage), 'infinity') AS fin
                    FROM historique_statut_utilisateur s WHERE s.statut_apres = 'SUSPENDU')
                SELECT count(*) FROM evenement_securite_compte e
                JOIN suspensions s ON s.utilisateur_id = e.utilisateur_id
                WHERE e.horodatage BETWEEN s.debut AND s.fin
                """, Long.class)).isZero();

        // La dernière valeur écrite de chaque champ est celle que porte le compte. Un compte
        // anonymisé ne garde aucune valeur, seulement le marqueur à la place du motif.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM utilisateur u
                JOIN LATERAL (SELECT DISTINCT ON (h.champ) h.champ, h.valeur_apres
                              FROM historique_modification_compte h WHERE h.utilisateur_id = u.id
                              ORDER BY h.champ, h.horodatage DESC, h.id DESC) d ON TRUE
                WHERE u.created_by = ? AND u.anonymise_le IS NULL
                  AND d.valeur_apres IS DISTINCT FROM CASE d.champ
                        WHEN 'TELEPHONE' THEN u.telephone WHEN 'RUE' THEN u.rue
                        WHEN 'NUMERO_RUE' THEN u.numero_rue WHEN 'CODE_POSTAL' THEN u.code_postal
                        WHEN 'LOCALITE' THEN u.localite WHEN 'LANGUE' THEN u.langue
                        WHEN 'EMAIL' THEN u.email WHEN 'NOM' THEN u.nom END
                """, Long.class, ComptesDeLaGraine.MARQUE)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM historique_modification_compte h JOIN utilisateur u ON u.id = h.utilisateur_id
                WHERE u.anonymise_le IS NOT NULL
                  AND (h.valeur_avant IS NOT NULL OR h.valeur_apres IS NOT NULL OR h.motif <> 'ANONYMISE')
                """, Long.class)).isZero();
    }

    /**
     * Lignes attendues dans chaque table une fois la graine jouée. Toute table du schéma
     * doit y figurer : une table ajoutée sans être comptée fait échouer le test, pour
     * qu'un lot qui touche le schéma ou la graine décide de ce que la démonstration y
     * porte. Les lots de la graine mettent ces valeurs à jour.
     */
    Map<String, Long> lignesAttendues() {
        Map<String, Long> lignes = new LinkedHashMap<>();
        // Un abonnement à l'agenda naît d'un geste du membre et livre une adresse montrée
        // une seule fois : semé, il ne servirait à personne.
        lignes.put("abonnement_agenda", 0L);
        lignes.put("avis", 13L);
        lignes.put("avoir", 0L);
        lignes.put("categorie", 24L);
        lignes.put("clef_api", 0L);
        lignes.put("code_secours", 0L);
        lignes.put("commande", 1L);
        lignes.put("compteur_avoir", 0L);
        lignes.put("compteur_commande", 1L);
        lignes.put("compteur_devis", 0L);
        lignes.put("compteur_facture", 1L);
        lignes.put("compteur_fil", 1L);
        lignes.put("compteur_intervention", 1L);
        lignes.put("compteur_rdv", 1L);
        lignes.put("composition_prestation", 32L);
        lignes.put("consentement", 3L + ComptesDeLaGraine.consentements());
        lignes.put("conversation", 1L);
        lignes.put("demande_annulation", 0L);
        lignes.put("devis", 0L);
        lignes.put("encaissement", 0L);
        lignes.put("evenement_securite_compte", ComptesDeLaGraine.evenementsDeSecurite());
        lignes.put("facture", 1L);
        lignes.put("historique_modification_catalogue", 0L);
        // Une ligne par création de l'API sous clé d'idempotence : la graine n'en fait aucune.
        lignes.put("idempotence_api", 0L);
        lignes.put("historique_modification_commande", 0L);
        lignes.put("historique_modification_compte", ComptesDeLaGraine.modificationsDuCompte());
        lignes.put("historique_piece_incluse", 0L);
        lignes.put("historique_statut_intervention", 49L);
        lignes.put("historique_statut_utilisateur", 3L + ComptesDeLaGraine.historiqueDesStatuts());
        lignes.put("indisponibilite", 0L);
        lignes.put("intervention", 18L);
        lignes.put("ligne_devis", 0L);
        lignes.put("ligne_intervention", 20L);
        lignes.put("ligne_panier", 2L);
        lignes.put("message", 2L);
        lignes.put("notification", 4L);
        lignes.put("paiement", 1L);
        lignes.put("panier", 1L);
        lignes.put("parametre_atelier", 1L);
        lignes.put("photo", 50L);
        lignes.put("piece", 99L);
        lignes.put("piece_incluse", 0L);
        lignes.put("place_parking", 8L);
        lignes.put("plage_ouverture", 11L);
        lignes.put("poste_atelier", 3L);
        lignes.put("rdv", 6L);
        lignes.put("rdv_service", 2L);
        lignes.put("reservation_parking", 0L);
        // Une retenue naît du clic d'un client qui commande : seule celle du paiement arrivé sur
        // incident est posée, plus bas (V994).
        lignes.put("retenue_creneau", 0L);
        // Trente et une prestations, plus « Diagnostic d'une panne » (V1007).
        lignes.put("service", 32L);
        lignes.put("utilisateur", 15L + ComptesDeLaGraine.MEMBRES);
        lignes.put("vehicule", 14L);
        // Trois langues par version publiée, CGV-2026-06 (V1005) comprise.
        lignes.put("version_document", 33L);

        // Graine en volume, V922 à V931 : quinze mois d'activité, nombre de lignes fixe, chaque
        // valeur tirée du rang de la ligne. Ce qu'ajoute chaque table, compté sur la graine jouée
        // à blanc et indépendant du jour du déploiement.
        Map<String, Long> volume = new LinkedHashMap<>();
        volume.put("avis", 155L);
        volume.put("avoir", 27L);
        volume.put("commande", 140L);
        volume.put("consentement", 163L);
        volume.put("conversation", 110L);
        volume.put("demande_annulation", 30L);
        volume.put("devis", 110L);
        volume.put("encaissement", 350L);
        volume.put("facture", 466L);
        volume.put("historique_modification_catalogue", 121L);
        volume.put("historique_modification_commande", 113L);
        volume.put("historique_piece_incluse", 1029L);
        volume.put("historique_statut_intervention", 1421L);
        volume.put("indisponibilite", 16L); // dont la fermeture posée pendant un paiement (V996)
        volume.put("intervention", 366L);
        volume.put("ligne_devis", 221L);
        volume.put("ligne_intervention", 1126L);
        volume.put("ligne_panier", 339L);
        volume.put("message", 385L);
        volume.put("notification", 1114L);
        volume.put("paiement", 159L);
        volume.put("panier", 104L);
        volume.put("piece_incluse", 1029L);
        volume.put("rdv", 450L);
        volume.put("rdv_service", 599L);
        volume.put("vehicule", 113L);
        volume.forEach((table, ajout) -> lignes.merge(table, ajout, Long::sum));
        // V991 : activité jusqu'au jour du déploiement. Huit inscriptions avec véhicule et panier,
        // dix dossiers clôturés avec leur facture et leur encaissement, cinq factures réglées par
        // virement, deux notes de crédit et leurs notifications. V992 y ajoute la clôture des deux
        // dossiers nés d'une commande restés planifiés, avec leur notification.
        Map<String, Long> activiteRecente = new LinkedHashMap<>();
        activiteRecente.put("avoir", 2L);
        activiteRecente.put("consentement", 16L);
        activiteRecente.put("encaissement", 15L);
        activiteRecente.put("facture", 10L);
        activiteRecente.put("historique_statut_intervention", 16L + 4L);
        activiteRecente.put("notification", 12L + 2L);
        activiteRecente.put("panier", 8L);
        activiteRecente.put("utilisateur", 8L);
        activiteRecente.put("vehicule", 8L);
        activiteRecente.forEach((table, ajout) -> lignes.merge(table, ajout, Long::sum));
        // V994 : deux dossiers de Marie annulés, la vidange reportée sur son rendez-vous, et la
        // commande payée sur incident, avec sa retenue expirée, sa facture et ses deux notifications.
        Map<String, Long> incident = new LinkedHashMap<>();
        incident.put("commande", 1L);
        incident.put("consentement", 2L);
        incident.put("facture", 1L);
        incident.put("historique_statut_intervention", 2L);
        incident.put("ligne_panier", 1L);
        incident.put("notification", 2L);
        incident.put("paiement", 1L);
        incident.put("rdv_service", 1L);
        incident.put("retenue_creneau", 1L);
        incident.forEach((table, ajout) -> lignes.merge(table, ajout, Long::sum));
        // Un compteur naît à la première émission de son document dans l'année. Compter les
        // années de l'historique écartait la graine jouée en début d'année : quinze mois avant
        // le 2 janvier 2027 touchent trois années, et la graine n'émet de note de crédit et de devis
        // que sur deux d'entre elles. Années et derniers numéros : compteursSurLesDocuments.
        COMPTEURS.forEach((compteur, document) ->
                lignes.put(compteur, (long) derniersRangsParAnnee(document).size()));
        return Collections.unmodifiableMap(lignes);
    }

    /**
     * Chaque compteur annuel a une ligne pour chaque année où son document a été émis, et pour
     * aucune autre, et son dernier numéro est le plus grand rang émis cette année-là.
     *
     * <p>Pour que la règle ne passe pas à vide, chaque document couvre au moins une année, et
     * l'ensemble des documents au moins deux : l'historique de quinze mois en chevauche toujours
     * deux.</p>
     */
    void compteursSurLesDocuments() {
        Set<Integer> anneesEmises = new TreeSet<>();
        COMPTEURS.forEach((compteur, document) -> {
            Map<Integer, Integer> emis = derniersRangsParAnnee(document);
            Map<Integer, Integer> compte = new TreeMap<>();
            jdbc.query("SELECT exercice, dernier_numero FROM " + compteur,
                    (ligne, rang) -> compte.put(ligne.getInt(1), ligne.getInt(2)));
            assertThat(emis).as("années où %s a été émis", document.table()).isNotEmpty();
            assertThat(compte).as("%s : une ligne par année émise, au dernier numéro émis", compteur)
                    .isEqualTo(emis);
            anneesEmises.addAll(emis.keySet());
        });
        assertThat(anneesEmises).as("années couvertes par les documents de la graine").hasSizeGreaterThanOrEqualTo(2);
    }

    /** Plus grand rang émis, par année, dans la table du document. */
    private Map<Integer, Integer> derniersRangsParAnnee(DocumentNumerote document) {
        Map<Integer, Integer> derniers = new TreeMap<>();
        jdbc.query("SELECT " + document.annee() + ", max(" + document.rang() + ") FROM " + document.table()
                        + " WHERE " + document.annee() + " IS NOT NULL GROUP BY 1",
                (ligne, rang) -> derniers.put(ligne.getInt(1), ligne.getInt(2)));
        return derniers;
    }

    /** Table d'un document numéroté par année, et l'expression SQL de son année et de son rang. */
    private record DocumentNumerote(String table, String annee, String rang) {

        /** Numéro {@code PREFIXE-AAAA-NNNN}, celui de tous les documents sauf la facture. */
        static DocumentNumerote parNumero(String table) {
            return new DocumentNumerote(table, "split_part(numero, '-', 2)::int", "split_part(numero, '-', 3)::int");
        }
    }

    /**
     * Le moment {@code colonne} tombe dans une plage d'ouverture du garage, à Bruxelles. La
     * colonne se qualifie par son alias : {@code plage_ouverture} porte aussi un {@code created_at}.
     */
    private static String ouvert(String colonne) {
        return " " + """
                EXISTS (SELECT 1 FROM plage_ouverture p WHERE p.actif AND p.deleted_at IS NULL
                  AND p.jour_semaine = EXTRACT(ISODOW FROM %1$s AT TIME ZONE 'Europe/Brussels')
                  AND (%1$s AT TIME ZONE 'Europe/Brussels')::time >= p.heure_debut
                  AND (%1$s AT TIME ZONE 'Europe/Brussels')::time < p.heure_fin)""".formatted(colonne);
    }

    /** Le moment {@code colonne} tombe entre 7 h et 22 h, à Bruxelles. */
    private static String heureDuClient(String colonne) {
        return " (%1$s AT TIME ZONE 'Europe/Brussels')::time BETWEEN time '07:00' AND time '22:00'".formatted(colonne);
    }

    /**
     * Versions des fichiers d'un dossier, écrites comme Flyway les inscrit à l'historique :
     * V84_1 devient « 84.1 ». Les sous-versions servent aux migrations écrites avant Volume,
     * qui doivent rester sous V90 (ORDRE du plan de v1.1.0).
     */
    private static Set<String> versionsDu(String dossier) throws IOException {
        Set<String> versions = new TreeSet<>();
        Pattern nom = Pattern.compile("^V(\\d+(?:_\\d+)*)__.+\\.sql$");
        for (Resource fichier : new PathMatchingResourcePatternResolver()
                .getResources("classpath:" + dossier + "/V*.sql")) {
            Matcher version = nom.matcher(fichier.getFilename());
            assertThat(version.matches()).as("nom de migration %s", fichier.getFilename()).isTrue();
            versions.add(version.group(1).replace('_', '.'));
        }
        return versions;
    }
}
