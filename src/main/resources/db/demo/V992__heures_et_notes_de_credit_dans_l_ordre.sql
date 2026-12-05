-- =====================================================================================
-- Jeu de données de démonstration (seed data) : gestes du garage dans ses heures
-- d'ouverture, notes de crédit dans l'ordre de leurs dates.
--
-- Pourquoi : le jeu de données datait chaque événement d'une règle sur le rang, sans
-- regarder l'heure. Le garage confirmait des rendez-vous, répondait aux messages et émettait
-- des notes de crédit la nuit ou le dimanche, et les lignes de V900 gardaient l'heure du
-- déploiement (une commande payée à quatre heures du matin quand le déploiement se fait la
-- nuit). V990 affirmait aussi que les notes de crédit, « numérotées dans l'ordre de leurs
-- dates », n'avaient pas besoin d'être renumérotées : c'est faux. Celles d'atelier (V925)
-- et celles des rétractations (V927) forment deux séries numérotées l'une après l'autre,
-- et AV-2026-0012 précède AV-2026-0011. V990 reste telle quelle, cette migration corrige.
--
-- Règle des heures, que GraineDemonstrationIT vérifie :
--   - un geste du garage (confirmation ou refus d'un rendez-vous, clôture d'un dossier,
--     décision sur une rétractation, note de crédit, message du garage) et la notification
--     qui l'annonce tombent dans les heures d'ouverture de plage_ouverture. Un geste daté
--     hors de ces heures passe à la première heure d'ouverture qui suit, quelques minutes
--     après l'ouverture, ou à la dernière qui précède s'il dépassait le jour du déploiement
--     ou le début du rendez-vous qu'il confirme.
--   - un geste du client (paiement en ligne, message du client) et ce qui le suit sans
--     délai (notification de commande payée, facture de la commande) tombent entre 7 h et
--     22 h, tous les jours : payer ou écrire le soir ou le dimanche est plausible, la nuit
--     non. L'échéance d'une demande de rendez-vous suit la même règle.
--   - dans un fil, chaque message garde sa place : un message déplacé repousse les suivants.
--
-- Dossiers nés d'une commande : V927 ouvre au nom du garage, depuis la commande payée, un
-- dossier sans rendez-vous (InterventionService.creerDepuisCommande, seconde origine d'un
-- dossier, à côté du rendez-vous fixé). Deux restaient planifiés depuis le paiement, cinq et
-- trois semaines avant le déploiement : ils sont exécutés quelques jours après l'ouverture,
-- comme les vingt autres. Aucune commande payée n'attend plus.
--
-- Notes de crédit : renumérotées par exercice dans l'ordre de leurs dates, comme les
-- factures dans V990, une fois les dates corrigées. Le déclencheur tg_avoir_immuable est
-- suspendu le temps de deux instructions, sous le seul profil demo, sur des notes de crédit
-- fictives qu'aucun client n'a reçues. chemin_pdf est remis à nul pour que le PDF se
-- recompose sous le nouveau numéro. Les notifications qui citent un numéro suivent.
--
-- Sous le seul profil demo, sur une base vierge (docs/deploiement.md).
-- =====================================================================================

CREATE FUNCTION pg_temp.v992_ouvert(t timestamptz) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS (SELECT 1 FROM plage_ouverture p
                    WHERE p.actif AND p.deleted_at IS NULL
                      AND p.jour_semaine = EXTRACT(ISODOW FROM t AT TIME ZONE 'Europe/Brussels')
                      AND (t AT TIME ZONE 'Europe/Brussels')::time >= p.heure_debut
                      AND (t AT TIME ZONE 'Europe/Brussels')::time < p.heure_fin)
$$;

-- Première heure d'ouverture à partir de t, plus quelques minutes tirées du rang.
CREATE FUNCTION pg_temp.v992_ouverture_suivante(t timestamptz, minutes int) RETURNS timestamptz
LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_jour date := (t AT TIME ZONE 'Europe/Brussels')::date;
    p      record;
    c      timestamptz;
BEGIN
    IF pg_temp.v992_ouvert(t) THEN
        RETURN t;
    END IF;
    FOR k IN 0..14 LOOP
        FOR p IN SELECT heure_debut FROM plage_ouverture
                  WHERE actif AND deleted_at IS NULL AND jour_semaine = EXTRACT(ISODOW FROM v_jour + k)
                  ORDER BY heure_debut LOOP
            c := ((v_jour + k) + p.heure_debut) AT TIME ZONE 'Europe/Brussels';
            IF c > t THEN
                RETURN c + make_interval(mins => minutes);
            END IF;
        END LOOP;
    END LOOP;
    RAISE EXCEPTION 'aucune heure d''ouverture après %', t;
END $$;

-- Dernière heure d'ouverture jusqu'à t, quelques minutes avant la fermeture.
CREATE FUNCTION pg_temp.v992_ouverture_precedente(t timestamptz, minutes int) RETURNS timestamptz
LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_jour date := (t AT TIME ZONE 'Europe/Brussels')::date;
    p      record;
    c      timestamptz;
BEGIN
    IF pg_temp.v992_ouvert(t) THEN
        RETURN t;
    END IF;
    FOR k IN 0..14 LOOP
        FOR p IN SELECT heure_fin FROM plage_ouverture
                  WHERE actif AND deleted_at IS NULL AND jour_semaine = EXTRACT(ISODOW FROM v_jour - k)
                  ORDER BY heure_fin DESC LOOP
            c := ((v_jour - k) + p.heure_fin) AT TIME ZONE 'Europe/Brussels';
            IF c <= t THEN
                RETURN c - make_interval(mins => 1 + minutes);
            END IF;
        END LOOP;
    END LOOP;
    RAISE EXCEPTION 'aucune heure d''ouverture avant %', t;
END $$;

-- Geste du client : entre 7 h et 22 h, le lendemain matin s'il tombait la nuit.
CREATE FUNCTION pg_temp.v992_heure_du_client(t timestamptz, minutes int) RETURNS timestamptz
LANGUAGE sql STABLE AS $$
    SELECT CASE
               WHEN (t AT TIME ZONE 'Europe/Brussels')::time >= time '07:00'
                AND (t AT TIME ZONE 'Europe/Brussels')::time < time '22:00' THEN t
               WHEN (t AT TIME ZONE 'Europe/Brussels')::time < time '07:00'
                   THEN (((t AT TIME ZONE 'Europe/Brussels')::date + time '07:00') AT TIME ZONE 'Europe/Brussels')
                        + make_interval(mins => minutes)
               ELSE ((((t AT TIME ZONE 'Europe/Brussels')::date + 1) + time '07:00') AT TIME ZONE 'Europe/Brussels')
                    + make_interval(mins => minutes)
           END
$$;

DO $$
DECLARE
    v_marque     CONSTANT text := 'demo-v992';
    v_maintenant CONSTANT timestamptz := now();
    v_admin      bigint;
    m            record;
    v_fil        bigint;
    v_precedent  timestamptz;
    v_t          timestamptz;
BEGIN
    SELECT id INTO STRICT v_admin FROM utilisateur WHERE email = 'admin@bielle-bleue.test';

    -- 1. Commande de V900 payée la nuit : passée et payée la veille au soir, à la même
    --    minute. Paiement, lignes, facture et notification suivent du même décalage.
    CREATE TEMP TABLE v992_commande ON COMMIT DROP AS
    SELECT c.id, (((c.date_paiement AT TIME ZONE 'Europe/Brussels')::date - CASE
                       WHEN (c.date_paiement AT TIME ZONE 'Europe/Brussels')::time < time '07:00' THEN 1 ELSE 0 END
                   + time '20:00' + make_interval(mins => EXTRACT(MINUTE FROM c.date_paiement)::int))
                   AT TIME ZONE 'Europe/Brussels') - c.date_paiement AS decalage
      FROM commande c
     WHERE c.created_by = 'demo' AND c.date_paiement IS NOT NULL
       AND ((c.date_paiement AT TIME ZONE 'Europe/Brussels')::time < time '07:00'
            OR (c.date_paiement AT TIME ZONE 'Europe/Brussels')::time >= time '22:00');

    UPDATE commande c
       SET date_commande = c.date_commande + x.decalage, date_paiement = c.date_paiement + x.decalage,
           created_at = c.created_at + x.decalage, updated_at = c.updated_at + x.decalage, updated_by = v_marque
      FROM v992_commande x WHERE x.id = c.id;
    UPDATE paiement p
       SET date_initiation = p.date_initiation + x.decalage, date_finalisation = p.date_finalisation + x.decalage,
           created_at = p.created_at + x.decalage, updated_at = p.updated_at + x.decalage, updated_by = v_marque
      FROM v992_commande x WHERE x.id = p.commande_id;
    UPDATE ligne_panier l
       SET created_at = l.created_at + x.decalage, updated_at = l.updated_at + x.decalage, updated_by = v_marque
      FROM v992_commande x WHERE x.id = l.commande_id;
    ALTER TABLE facture DISABLE TRIGGER tg_facture_immuable;
    UPDATE facture f
       SET date_emission = f.date_emission + x.decalage,
           date_echeance = CASE WHEN f.date_echeance IS NOT NULL
                                THEN ((f.date_emission + x.decalage) AT TIME ZONE 'Europe/Brussels')::date END,
           created_at = f.created_at + x.decalage, updated_at = f.updated_at + x.decalage, updated_by = v_marque,
           chemin_pdf = NULL
      FROM v992_commande x WHERE x.id = f.commande_id;
    ALTER TABLE facture ENABLE TRIGGER tg_facture_immuable;
    UPDATE notification n
       SET date_envoi = n.date_envoi + x.decalage,
           date_lecture = least(n.date_lecture + x.decalage, v_maintenant),
           created_at = n.created_at + x.decalage, updated_at = n.updated_at + x.decalage, updated_by = v_marque
      FROM v992_commande x JOIN commande c ON c.id = x.id
     WHERE n.type = 'COMMANDE_PAYEE' AND n.corps = c.numero;

    -- 1 bis. Rendez-vous de V900 : demandés au déploiement, y compris ceux qui ont eu lieu
    --    des semaines plus tôt, et confirmés avant d'avoir été demandés. Chacun est demandé
    --    le soir, quatre à sept jours avant son début ou avant le déploiement. Leurs numéros,
    --    attribués dans l'ordre des demandes, sont repris dans cet ordre comme dans V990, et
    --    les notifications qui les citent suivent.
    CREATE TEMP TABLE v992_rdv ON COMMIT DROP AS
    SELECT r.id, r.created_at AS ancien,
           ((((least(r.debut, v_maintenant) AT TIME ZONE 'Europe/Brussels')::date - (4 + r.id % 4)::int)
              + time '19:00' + make_interval(mins => (r.id * 7 % 50)::int)) AT TIME ZONE 'Europe/Brussels') AS nouveau
      FROM rdv r
     WHERE r.created_by = 'demo' AND r.created_at > least(r.debut, v_maintenant) - interval '1 day';
    UPDATE rdv r
       SET created_at = x.nouveau,
           en_attente_depuis = CASE WHEN r.en_attente_depuis = x.ancien THEN x.nouveau ELSE r.en_attente_depuis END,
           date_annulation = CASE WHEN r.date_annulation IS NOT NULL
                                  THEN pg_temp.v992_heure_du_client(x.nouveau + (r.debut - x.nouveau) / 2, (r.id % 40)::int) END,
           updated_at = CASE WHEN r.updated_at = x.ancien THEN x.nouveau ELSE r.updated_at END,
           updated_by = v_marque
      FROM v992_rdv x WHERE x.id = r.id;
    UPDATE rdv_service s
       SET created_at = x.nouveau, updated_at = x.nouveau, updated_by = v_marque
      FROM v992_rdv x WHERE x.id = s.rdv_id AND s.created_at > x.nouveau;

    CREATE TEMP TABLE v992_numero_rdv ON COMMIT DROP AS
    SELECT id, numero AS ancien,
           'RDV-' || a || '-' || lpad(row_number() OVER (PARTITION BY a ORDER BY created_at, id)::text, 4, '0') AS nouveau
      FROM (SELECT id, numero, created_at, EXTRACT(YEAR FROM created_at AT TIME ZONE 'Europe/Brussels')::int AS a
              FROM rdv) x;
    DELETE FROM v992_numero_rdv WHERE ancien = nouveau;
    UPDATE rdv r SET numero = 'TMP-' || r.id FROM v992_numero_rdv x WHERE x.id = r.id;
    UPDATE rdv r SET numero = x.nouveau FROM v992_numero_rdv x WHERE x.id = r.id;
    UPDATE notification n SET corps = x.nouveau FROM v992_numero_rdv x WHERE n.type LIKE 'RDV\_%' AND n.corps = x.ancien;
    DELETE FROM compteur_rdv;
    INSERT INTO compteur_rdv SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM rdv GROUP BY 1;

    -- 2. Décisions sur les rétractations et notes de crédit émises hors des heures
    --    d'ouverture : à la première heure d'ouverture qui suit.
    CREATE TEMP TABLE v992_decision ON COMMIT DROP AS
    SELECT d.id AS demande, d.avoir_id AS avoir, d.decide_le AS ancien,
           pg_temp.v992_ouverture_suivante(d.decide_le, (d.id % 40)::int) AS nouveau
      FROM demande_annulation d
     WHERE d.decide_le IS NOT NULL AND NOT pg_temp.v992_ouvert(d.decide_le);
    UPDATE demande_annulation d
       SET decide_le = x.nouveau, updated_at = greatest(d.updated_at, x.nouveau), updated_by = v_marque
      FROM v992_decision x WHERE x.demande = d.id;

    CREATE TEMP TABLE v992_avoir ON COMMIT DROP AS
    SELECT a.id, a.date_emission AS ancien,
           coalesce((SELECT x.nouveau FROM v992_decision x WHERE x.avoir = a.id),
                    pg_temp.v992_ouverture_suivante(a.date_emission, (a.id % 40)::int)) AS nouveau
      FROM avoir a
     WHERE NOT pg_temp.v992_ouvert(a.date_emission);

    ALTER TABLE avoir DISABLE TRIGGER tg_avoir_immuable;
    UPDATE avoir a
       SET date_emission = x.nouveau, created_at = x.nouveau, updated_at = x.nouveau, updated_by = v_marque,
           chemin_pdf = NULL
      FROM v992_avoir x WHERE x.id = a.id;
    ALTER TABLE avoir ENABLE TRIGGER tg_avoir_immuable;

    UPDATE notification n
       SET date_envoi = x.nouveau, created_at = x.nouveau, updated_at = x.nouveau,
           date_lecture = CASE WHEN n.date_lecture IS NOT NULL
                               THEN least(greatest(n.date_lecture + (x.nouveau - x.ancien), x.nouveau + interval '10 minutes'),
                                          v_maintenant) END,
           updated_by = v_marque
      FROM v992_decision x JOIN demande_annulation d ON d.id = x.demande JOIN commande c ON c.id = d.commande_id
     WHERE n.type IN ('RETRACTATION_ACCEPTEE', 'RETRACTATION_REFUSEE') AND n.corps = c.numero AND n.date_envoi = x.ancien;
    UPDATE notification n
       SET date_envoi = x.nouveau, created_at = x.nouveau, updated_at = x.nouveau,
           date_lecture = CASE WHEN n.date_lecture IS NOT NULL
                               THEN least(greatest(n.date_lecture + (x.nouveau - x.ancien), x.nouveau + interval '10 minutes'),
                                          v_maintenant) END,
           updated_by = v_marque
      FROM v992_avoir x JOIN avoir a ON a.id = x.id
     WHERE n.type = 'AVOIR_EMIS' AND n.corps = a.numero;

    -- 3. Dossiers clos hors des heures d'ouverture, sans facture (dossiers nés d'une commande,
    --    dont la facture est celle de la commande) : clôture à la première heure d'ouverture.
    CREATE TEMP TABLE v992_cloture ON COMMIT DROP AS
    SELECT i.id, i.fin_reelle AS ancien, pg_temp.v992_ouverture_suivante(i.fin_reelle, (i.id % 40)::int) AS nouveau
      FROM intervention i
     WHERE i.statut = 'TERMINEE' AND NOT pg_temp.v992_ouvert(i.fin_reelle)
       AND NOT EXISTS (SELECT 1 FROM facture f WHERE f.intervention_id = i.id);
    UPDATE intervention i
       SET fin_reelle = x.nouveau, updated_at = greatest(i.updated_at, x.nouveau), updated_by = v_marque
      FROM v992_cloture x WHERE x.id = i.id;
    UPDATE historique_statut_intervention h
       SET horodatage = x.nouveau, created_at = x.nouveau, updated_at = x.nouveau, updated_by = v_marque
      FROM v992_cloture x WHERE h.intervention_id = x.id AND h.statut_apres = 'TERMINEE' AND h.horodatage = x.ancien;
    UPDATE notification n
       SET date_envoi = x.nouveau, created_at = x.nouveau, updated_at = x.nouveau,
           date_lecture = CASE WHEN n.date_lecture IS NOT NULL
                               THEN least(greatest(n.date_lecture + (x.nouveau - x.ancien), x.nouveau + interval '10 minutes'),
                                          v_maintenant) END,
           updated_by = v_marque
      FROM v992_cloture x JOIN intervention i ON i.id = x.id
     WHERE n.type = 'INTERVENTION_TERMINEE' AND n.corps = i.numero;

    -- 4. Dossiers nés d'une commande restés planifiés : démarrés à la première heure
    --    d'ouverture deux jours après leur ouverture, clos deux heures et demie plus tard.
    FOR m IN
        SELECT i.id, i.numero, i.reference, i.created_at, v.membre_id, v.plaque, v.numero_chassis, v.kilometrage
          FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
         WHERE i.commande_id IS NOT NULL AND i.rdv_id IS NULL AND i.statut = 'PLANIFIEE'
         ORDER BY i.created_at
    LOOP
        v_t := pg_temp.v992_ouverture_suivante(m.created_at + interval '2 days', 15);
        INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage, auteur_id,
                                                    created_at, updated_at, created_by, updated_by)
        VALUES (m.id, 'PLANIFIEE', 'EN_COURS', v_t, v_admin, v_t, v_t, v_marque, v_marque),
               (m.id, 'EN_COURS', 'TERMINEE', v_t + interval '150 minutes', v_admin,
                v_t + interval '150 minutes', v_t + interval '150 minutes', v_marque, v_marque);
        UPDATE intervention
           SET statut = 'TERMINEE', debut_reel = v_t, fin_reelle = v_t + interval '150 minutes',
               kilometrage_releve = coalesce(kilometrage_releve, m.kilometrage),
               plaque_cloture = m.plaque, chassis_cloture = m.numero_chassis,
               version = (SELECT count(*) - 1 FROM historique_statut_intervention h WHERE h.intervention_id = m.id),
               updated_at = v_t + interval '150 minutes', updated_by = v_marque
         WHERE id = m.id;
        INSERT INTO notification (membre_id, type, titre, corps, statut, canal, date_envoi, date_lecture,
                                  cible_type, cible_reference, created_at, updated_at, created_by, updated_by)
        VALUES (m.membre_id, 'INTERVENTION_TERMINEE', 'Travaux terminés', m.numero, 'LUE', 'APPLICATION',
                v_t + interval '150 minutes', least(v_t + interval '6 hours', v_maintenant), 'INTERVENTION', m.reference,
                v_t + interval '150 minutes', v_t + interval '150 minutes', v_marque, v_marque);
    END LOOP;

    -- 5. Messages, fil par fil et dans l'ordre : garage dans les heures d'ouverture, client
    --    entre 7 h et 22 h, deux minutes au moins après le message précédent.
    CREATE TEMP TABLE v992_message (id bigint, fil bigint, ancien timestamptz, nouveau timestamptz) ON COMMIT DROP;
    v_fil := NULL;
    FOR m IN SELECT id, conversation_id, role_expediteur, date_envoi FROM message ORDER BY conversation_id, date_envoi, id LOOP
        IF v_fil IS DISTINCT FROM m.conversation_id THEN
            v_fil := m.conversation_id;
            v_precedent := NULL;
        END IF;
        v_t := greatest(m.date_envoi, v_precedent + interval '2 minutes');
        v_t := CASE WHEN m.role_expediteur = 'ADMINISTRATEUR'
                    THEN pg_temp.v992_ouverture_suivante(v_t, (m.id % 40)::int)
                    ELSE pg_temp.v992_heure_du_client(v_t, (m.id % 40)::int) END;
        IF v_t >= v_maintenant THEN
            v_t := CASE WHEN m.role_expediteur = 'ADMINISTRATEUR'
                        THEN pg_temp.v992_ouverture_precedente(m.date_envoi, (m.id % 40)::int)
                        ELSE m.date_envoi - interval '6 hours' END;
            IF v_precedent IS NOT NULL AND v_t <= v_precedent THEN
                RAISE EXCEPTION 'message % : aucune heure possible entre % et le déploiement', m.id, v_precedent;
            END IF;
        END IF;
        IF v_t <> m.date_envoi THEN
            INSERT INTO v992_message VALUES (m.id, m.conversation_id, m.date_envoi, v_t);
        END IF;
        v_precedent := v_t;
    END LOOP;

    UPDATE message g
       SET date_envoi = x.nouveau, created_at = x.nouveau, updated_at = greatest(g.updated_at, x.nouveau),
           lu_le = CASE WHEN g.lu_le IS NOT NULL
                        THEN least(greatest(g.lu_le + (x.nouveau - x.ancien), x.nouveau + interval '5 minutes'), v_maintenant) END,
           updated_by = v_marque
      FROM v992_message x WHERE x.id = g.id;
    UPDATE notification n
       SET date_envoi = x.nouveau, created_at = x.nouveau, updated_at = x.nouveau,
           date_lecture = CASE WHEN n.date_lecture IS NOT NULL
                               THEN least(greatest(n.date_lecture + (x.nouveau - x.ancien), x.nouveau + interval '10 minutes'),
                                          v_maintenant) END,
           updated_by = v_marque
      FROM v992_message x JOIN conversation f ON f.id = x.fil
     WHERE n.type = 'MESSAGE_RECU' AND n.corps = f.numero AND n.date_envoi = x.ancien;
    UPDATE conversation f
       SET updated_at = (SELECT max(g.date_envoi) FROM message g WHERE g.conversation_id = f.id), updated_by = v_marque
     WHERE f.id IN (SELECT fil FROM v992_message);

    -- 6. Autres notifications d'un geste du garage hors des heures d'ouverture (confirmation
    --    et refus d'un rendez-vous) : à la première heure d'ouverture qui suit, ou à la
    --    dernière qui précède si la suivante dépasse le début du rendez-vous ou le déploiement.
    CREATE TEMP TABLE v992_notification ON COMMIT DROP AS
    SELECT n.id, n.date_envoi AS ancien,
           CASE WHEN pg_temp.v992_ouverture_suivante(n.date_envoi, (n.id % 40)::int) < least(r.debut, v_maintenant)
                THEN pg_temp.v992_ouverture_suivante(n.date_envoi, (n.id % 40)::int)
                ELSE pg_temp.v992_ouverture_precedente(n.date_envoi, (n.id % 40)::int) END AS nouveau,
           r.id AS rdv, r.created_at AS demande
      FROM notification n JOIN rdv r ON r.numero = n.corps
     WHERE n.type IN ('RDV_CONFIRME', 'RDV_REFUSE') AND NOT pg_temp.v992_ouvert(n.date_envoi);
    IF EXISTS (SELECT 1 FROM v992_notification WHERE nouveau < demande) THEN
        RAISE EXCEPTION 'réponse du garage avant la demande de rendez-vous : %',
            (SELECT string_agg(id::text, ', ') FROM v992_notification WHERE nouveau < demande);
    END IF;
    UPDATE notification n
       SET date_envoi = x.nouveau, created_at = x.nouveau, updated_at = x.nouveau,
           date_lecture = CASE WHEN n.date_lecture IS NOT NULL
                               THEN least(greatest(n.date_lecture + (x.nouveau - x.ancien), x.nouveau + interval '10 minutes'),
                                          v_maintenant) END,
           updated_by = v_marque
      FROM v992_notification x WHERE x.id = n.id;
    UPDATE rdv r
       SET updated_at = x.nouveau, updated_by = v_marque
      FROM v992_notification x JOIN notification n ON n.id = x.id
     WHERE r.id = x.rdv AND n.type = 'RDV_REFUSE' AND r.statut = 'REFUSE' AND r.updated_at = x.ancien;

    -- 7. Notes de crédit renumérotées par exercice dans l'ordre de leurs dates.
    CREATE TEMP TABLE v992_numero ON COMMIT DROP AS
    SELECT id, numero AS ancien,
           'AV-' || a || '-' || lpad(row_number() OVER (PARTITION BY a ORDER BY date_emission, id)::text, 4, '0') AS nouveau
      FROM (SELECT id, numero, date_emission, EXTRACT(YEAR FROM date_emission AT TIME ZONE 'Europe/Brussels')::int AS a
              FROM avoir) x;
    DELETE FROM v992_numero WHERE ancien = nouveau;

    ALTER TABLE avoir DISABLE TRIGGER tg_avoir_immuable;
    UPDATE avoir a SET numero = 'TMP-' || a.id FROM v992_numero x WHERE x.id = a.id;
    UPDATE avoir a SET numero = x.nouveau, chemin_pdf = NULL FROM v992_numero x WHERE x.id = a.id;
    ALTER TABLE avoir ENABLE TRIGGER tg_avoir_immuable;

    UPDATE notification n SET corps = x.nouveau, updated_by = v_marque
      FROM v992_numero x WHERE n.type = 'AVOIR_EMIS' AND n.corps = x.ancien;
    UPDATE notification n SET valeur_2 = x.nouveau, updated_by = v_marque
      FROM v992_numero x WHERE n.valeur_2 = x.ancien;

    DELETE FROM compteur_avoir;
    INSERT INTO compteur_avoir (exercice, dernier_numero, updated_at, updated_by)
    SELECT substring(numero FROM 4 FOR 4)::smallint, max(substring(numero FROM 9)::int), v_maintenant, v_marque
      FROM avoir GROUP BY 1;
END $$;

DROP FUNCTION pg_temp.v992_heure_du_client(timestamptz, int);
DROP FUNCTION pg_temp.v992_ouverture_precedente(timestamptz, int);
DROP FUNCTION pg_temp.v992_ouverture_suivante(timestamptz, int);
DROP FUNCTION pg_temp.v992_ouvert(timestamptz);
