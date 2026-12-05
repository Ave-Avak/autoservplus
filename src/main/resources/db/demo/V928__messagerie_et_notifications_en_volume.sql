-- Messagerie et notifications de démonstration.
--
-- Pourquoi : un fil et quatre notifications ne montraient ni la boîte du back-office, ni
-- les fils clos, ni la liste des notifications d'un membre qui a vécu quinze mois.
--
-- Fils : 110 fils ouverts par des membres de V921, un tous les 3,5 jours, la moitié sur
-- une intervention terminée du membre (sujet du dossier), l'autre sur une question
-- générale. Deux à cinq messages alternés, du membre puis du garage, écrits dans la langue
-- du membre. Les fils de plus de deux mois sont clos deux fois sur trois, le dernier
-- message des quinze fils les plus récents attend sa lecture. Un compte anonymisé n'a
-- aucun fil : la suppression du compte les efface (Q-H-21). Numéros FIL-AAAA-NNNN posés par
-- tg_conversation_numero_graine (V898), dans l'ordre de création.
--
-- Notifications : celles que NotificationEvenementListener écrit pour les événements de la
-- graine, au membre concerné, avec le numéro du document en corps et le titre français en
-- trace (NotificationService). Rendez-vous confirmé, refusé ou expiré, travaux terminés,
-- accord demandé sur un dépassement, commande payée, note de crédit émise, rétractation
-- refusée, message du garage. Lues dans l'heure ou les deux jours, sauf celles des dix
-- derniers jours une fois sur deux. Aucune pour un compte anonymisé.

DO $$
DECLARE
    v_zone   CONSTANT text := 'Europe/Brussels';
    v_marque CONSTANT text := 'demo-v928';
    -- Fils sur un dossier : sujet, puis messages du membre et du garage en alternance.
    c_dossier_fr CONSTANT text[] := ARRAY[
        'Bonjour, un léger bruit est revenu au freinage depuis l''intervention. Est-ce normal ?',
        'Bonjour, les plaquettes neuves demandent quelques dizaines de kilomètres de rodage. Si le bruit persiste la semaine prochaine, passez au garage, le contrôle est offert.',
        'Merci, je repasse lundi si ça continue.',
        'Très bien, à lundi le cas échéant.',
        'Le bruit a disparu, merci pour l''explication.'];
    c_dossier_nl CONSTANT text[] := ARRAY[
        'Goedendag, sinds de interventie hoor ik weer een licht geluid bij het remmen. Is dat normaal?',
        'Goedendag, nieuwe remblokken moeten enkele tientallen kilometers inrijden. Blijft het geluid volgende week, kom dan langs, de controle is gratis.',
        'Bedankt, ik kom maandag langs als het blijft.',
        'Prima, tot maandag indien nodig.',
        'Het geluid is weg, bedankt voor de uitleg.'];
    c_general_fr CONSTANT text[] := ARRAY[
        'Bonjour, faites-vous aussi le contrôle avant le passage au contrôle technique ?',
        'Bonjour, oui : la préparation au contrôle technique se réserve en ligne, comptez trente minutes.',
        'Parfait, et faut-il apporter le certificat d''immatriculation ?',
        'Oui, avec le certificat de conformité si vous l''avez. Nous vérifions les points du contrôle avant de vous rendre la voiture.',
        'Merci, je réserve pour la semaine prochaine.'];
    c_general_nl CONSTANT text[] := ARRAY[
        'Goedendag, doen jullie ook een controle vóór de autokeuring?',
        'Goedendag, ja: de voorbereiding op de keuring kan online geboekt worden, reken op dertig minuten.',
        'Perfect, moet ik het inschrijvingsbewijs meebrengen?',
        'Ja, en het gelijkvormigheidsattest als u het heeft. We controleren de keuringspunten voor we de wagen teruggeven.',
        'Bedankt, ik boek voor volgende week.'];

    v_admin   bigint;
    v_t       timestamptz;
    v_membre  RECORD;
    v_inter   bigint;
    v_dossier text;
    v_fil     bigint;
    v_nb      int;
    v_pas     interval;
    v_corps   text;
BEGIN
    SELECT id INTO STRICT v_admin FROM utilisateur WHERE email = 'admin@bielle-bleue.test';

    CREATE TEMP TABLE graine_v928 (k int, t timestamptz, membre bigint, langue text, inter bigint, numero_inter text)
        ON COMMIT DROP;

    FOR k IN 1..110 LOOP
        v_t := (date_trunc('day', (now() - make_interval(hours => k * 84)) AT TIME ZONE v_zone)
                + make_interval(hours => 8, mins => (k * 41) % 660)) AT TIME ZONE v_zone;

        SELECT u.* INTO v_membre
          FROM (SELECT u.id, u.langue, row_number() OVER (ORDER BY u.created_at) AS ordre, count(*) OVER () AS total
                  FROM utilisateur u
                 WHERE u.created_by = 'demo-v921' AND u.email_verifie_le IS NOT NULL AND u.anonymise_le IS NULL
                   AND u.created_at < v_t - interval '3 days'
                   AND (k % 2 = 1 OR EXISTS (
                        SELECT 1 FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
                         WHERE v.membre_id = u.id AND i.statut = 'TERMINEE' AND i.fin_reelle < v_t
                           AND i.fin_reelle > v_t - interval '30 days'))
                   AND NOT EXISTS (
                       SELECT 1 FROM historique_statut_utilisateur s
                        WHERE s.utilisateur_id = u.id AND s.statut_apres = 'SUSPENDU' AND s.horodatage <= v_t + interval '2 days'
                          AND coalesce((SELECT min(a.horodatage) FROM historique_statut_utilisateur a
                                         WHERE a.utilisateur_id = u.id AND a.statut_avant = 'SUSPENDU'
                                           AND a.horodatage > s.horodatage), 'infinity') > v_t)) u
         WHERE u.ordre = 1 + (k * 23) % u.total;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'fil % sans membre éligible le %', k, v_t;
        END IF;

        v_inter := NULL;
        v_dossier := NULL;
        IF k % 2 = 0 THEN
            SELECT i.id, i.numero INTO v_inter, v_dossier
              FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
             WHERE v.membre_id = v_membre.id AND i.statut = 'TERMINEE' AND i.fin_reelle < v_t
               AND i.fin_reelle > v_t - interval '30 days'
             ORDER BY i.fin_reelle DESC LIMIT 1;
        END IF;
        INSERT INTO graine_v928 VALUES (k, v_t, v_membre.id, v_membre.langue, v_inter, v_dossier);
    END LOOP;

    FOR v_membre IN SELECT * FROM graine_v928 ORDER BY t, k LOOP
        INSERT INTO conversation (reference, membre_id, intervention_id, sujet, cloturee,
                                  created_at, updated_at, created_by, updated_by)
        VALUES (md5(v_marque || '-fil-' || v_membre.k)::uuid, v_membre.membre, v_membre.inter,
                CASE WHEN v_membre.inter IS NOT NULL
                     THEN CASE WHEN v_membre.langue = 'nl' THEN 'Vraag over interventie ' ELSE 'Question sur l''intervention ' END
                          || v_membre.numero_inter
                     ELSE CASE WHEN v_membre.langue = 'nl' THEN 'Voorbereiding op de autokeuring'
                               ELSE 'Préparation au contrôle technique' END END,
                v_membre.k > 20 AND v_membre.k % 3 <> 0 AND v_membre.t < now() - interval '2 months',
                v_membre.t, v_membre.t, v_marque, v_marque)
        RETURNING id INTO v_fil;

        v_nb  := 2 + v_membre.k % 4;
        v_pas := make_interval(mins => 30 + (v_membre.k * 17) % 300);
        FOR j IN 1..v_nb LOOP
            v_corps := CASE WHEN v_membre.inter IS NOT NULL
                            THEN CASE WHEN v_membre.langue = 'nl' THEN c_dossier_nl[j] ELSE c_dossier_fr[j] END
                            ELSE CASE WHEN v_membre.langue = 'nl' THEN c_general_nl[j] ELSE c_general_fr[j] END END;
            INSERT INTO message (conversation_id, expediteur_id, role_expediteur, corps, lu, lu_le, date_envoi,
                                 created_at, updated_at, created_by, updated_by)
            VALUES (v_fil, CASE WHEN j % 2 = 1 THEN v_membre.membre ELSE v_admin END,
                    CASE WHEN j % 2 = 1 THEN 'MEMBRE' ELSE 'ADMINISTRATEUR' END, v_corps,
                    NOT (j = v_nb AND v_membre.k <= 15),
                    CASE WHEN NOT (j = v_nb AND v_membre.k <= 15) THEN v_membre.t + v_pas * j + interval '20 minutes' END,
                    v_membre.t + v_pas * (j - 1),
                    v_membre.t + v_pas * (j - 1), v_membre.t + v_pas * (j - 1), v_marque, v_marque);
        END LOOP;
        UPDATE conversation SET updated_at = v_membre.t + v_pas * (v_nb - 1) WHERE id = v_fil;
    END LOOP;

    -- Notifications des événements de la graine.
    CREATE TEMP TABLE graine_v928_notif (membre bigint, type text, argument text, envoi timestamptz) ON COMMIT DROP;
    INSERT INTO graine_v928_notif
    SELECT r.membre_id, 'RDV_CONFIRME', r.numero, r.created_at + make_interval(hours => (2 + r.id % 5)::int)
      FROM rdv r WHERE r.created_by = 'demo-v923' AND r.statut IN ('CONFIRME', 'HONORE', 'ABSENT', 'ANNULE')
    UNION ALL
    SELECT r.membre_id, 'RDV_REFUSE', r.numero, r.updated_at FROM rdv r WHERE r.created_by = 'demo-v923' AND r.statut = 'REFUSE'
    UNION ALL
    SELECT r.membre_id, 'RDV_EXPIRE', r.numero, r.echeance_reponse FROM rdv r WHERE r.created_by = 'demo-v923' AND r.statut = 'EXPIRE'
    UNION ALL
    SELECT v.membre_id, 'INTERVENTION_TERMINEE', i.numero, i.fin_reelle
      FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
     WHERE i.created_by IN ('demo-v924', 'demo-v927') AND i.statut = 'TERMINEE'
    UNION ALL
    SELECT v.membre_id, 'DEPASSEMENT_A_VALIDER', i.numero, h.horodatage
      FROM historique_statut_intervention h JOIN intervention i ON i.id = h.intervention_id
      JOIN vehicule v ON v.id = i.vehicule_id
     WHERE h.created_by = 'demo-v924' AND h.statut_apres = 'ATTENTE_VALIDATION_MEMBRE'
    UNION ALL
    SELECT c.membre_id, 'COMMANDE_PAYEE', c.numero, c.date_paiement
      FROM commande c WHERE c.created_by = 'demo-v927' AND c.date_paiement IS NOT NULL
    UNION ALL
    SELECT f.membre_id, 'AVOIR_EMIS', a.numero, a.date_emission
      FROM avoir a JOIN facture f ON f.id = a.facture_id WHERE a.created_by IN ('demo-v925', 'demo-v927')
    UNION ALL
    SELECT c.membre_id, 'RETRACTATION_REFUSEE', c.numero, d.decide_le
      FROM demande_annulation d JOIN commande c ON c.id = d.commande_id WHERE d.statut = 'REFUSEE'
    UNION ALL
    SELECT f.membre_id, 'MESSAGE_RECU', f.numero, m.date_envoi
      FROM message m JOIN conversation f ON f.id = m.conversation_id
     WHERE m.created_by = v_marque AND m.role_expediteur = 'ADMINISTRATEUR';

    INSERT INTO notification (membre_id, type, titre, corps, statut, canal, date_envoi, date_lecture,
                              created_at, updated_at, created_by, updated_by)
    SELECT n.membre, n.type,
           CASE n.type WHEN 'RDV_CONFIRME' THEN 'Rendez-vous confirmé' WHEN 'RDV_REFUSE' THEN 'Rendez-vous refusé'
                       WHEN 'RDV_EXPIRE' THEN 'Demande de rendez-vous expirée'
                       WHEN 'INTERVENTION_TERMINEE' THEN 'Travaux terminés'
                       WHEN 'DEPASSEMENT_A_VALIDER' THEN 'Votre accord est demandé'
                       WHEN 'COMMANDE_PAYEE' THEN 'Commande payée' WHEN 'AVOIR_EMIS' THEN 'Note de crédit émise'
                       WHEN 'RETRACTATION_REFUSEE' THEN 'Demande d''annulation refusée'
                       ELSE 'Nouveau message' END,
           n.argument,
           CASE WHEN n.envoi > now() - interval '10 days' AND n.rang % 2 = 0 THEN 'NON_LUE' ELSE 'LUE' END,
           'APPLICATION', n.envoi,
           CASE WHEN n.envoi > now() - interval '10 days' AND n.rang % 2 = 0 THEN NULL
                ELSE least(n.envoi + make_interval(hours => 1 + n.rang % 47), now()) END,
           n.envoi, n.envoi, v_marque, v_marque
      FROM (SELECT x.*, row_number() OVER (ORDER BY x.envoi, x.type, x.argument)::int AS rang
              FROM graine_v928_notif x
              JOIN utilisateur u ON u.id = x.membre
             WHERE u.anonymise_le IS NULL AND x.envoi < now()) n
     ORDER BY n.envoi, n.type, n.argument;
END $$;
