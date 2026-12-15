-- Numéros de la graine remis dans l'ordre des dates, dernière migration de db/demo (Q-V-2).
--
-- Pourquoi : V900 et V915 ont numéroté leurs documents avant que l'historique de quinze mois
-- n'existe, avec l'année du lancement et les premiers numéros de la suite. La facture
-- 2026-0001 de V900, datée de douze jours avant le lancement, précédait ainsi les factures
-- de janvier : une suite légale montrée dans le désordre. Chaque suite (rendez-vous,
-- interventions, commandes, fils, factures) est renumérotée par année au garage, dans
-- l'ordre où l'application aurait attribué les numéros : réservation, création, commande,
-- ouverture du fil, émission de la facture. Devis et notes de crédit, numérotés par la
-- graine en volume dans l'ordre de leurs dates, n'en ont pas besoin.
--
-- Factures : tg_facture_immuable interdit de changer le numéro d'une facture émise. Il
-- est désactivé le temps des deux instructions de renumérotation, puis réactivé. Ce
-- contournement ne vit que dans db/demo, chargé sous le seul profil demo, sur des factures
-- fictives qu'aucun client n'a reçues : sous prod, aucune migration ne désactive le
-- déclencheur et l'application n'a aucun chemin qui le fasse. chemin_pdf est remis à nul,
-- pour que le PDF se recompose sous le nouveau numéro. Sur une base où un PDF avait déjà
-- été archivé, le fichier reste sur le disque sous l'ancien numéro, sans ligne qui le cite.
--
-- Les numéros cités ailleurs suivent : corps des notifications, sujet des fils. Les
-- compteurs sont recalés sur le plus grand numéro de chaque année.
--
-- Dates de création : les comptes de V900, V910 et V915 portaient la date du lancement,
-- alors que leurs rendez-vous et interventions remontent jusqu'à vingt-trois semaines. Un
-- membre est daté de trente jours avant sa première trace, un administrateur d'un mois
-- avant la révision des tarifs de V930, un véhicule du lendemain de l'inscription de son
-- propriétaire.

DO $$
DECLARE
    v_zone CONSTANT text := 'Europe/Brussels';
BEGIN
    -- Dates de création des comptes et des véhicules d'avant le volume.
    UPDATE utilisateur u
       SET created_at = d.cree
      FROM (SELECT u.id,
                   CASE WHEN u.type_utilisateur = 'MEMBRE'
                        THEN least(u.created_at, coalesce(
                                 (SELECT min(t) FROM (
                                     SELECT r.created_at AS t FROM rdv r WHERE r.membre_id = u.id
                                     UNION ALL SELECT i.debut_reel FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
                                                WHERE v.membre_id = u.id
                                     UNION ALL SELECT c.date_consentement FROM consentement c WHERE c.utilisateur_id = u.id
                                     UNION ALL SELECT c.date_commande FROM commande c WHERE c.membre_id = u.id
                                     UNION ALL SELECT m.date_envoi FROM message m WHERE m.expediteur_id = u.id) x),
                                 u.created_at) - interval '30 days')
                        ELSE least(u.created_at,
                                   (SELECT min(h.horodatage) FROM historique_modification_catalogue h) - interval '1 month')
                   END AS cree
              FROM utilisateur u
             WHERE u.created_by IS NULL OR u.created_by NOT LIKE 'demo-v9%') d
     WHERE u.id = d.id AND d.cree < u.created_at;

    UPDATE vehicule v
       SET created_at = u.created_at + interval '1 day'
      FROM utilisateur u
     WHERE u.id = v.membre_id AND v.created_by = 'demo' AND v.created_at > u.created_at + interval '1 day';

    -- Correspondance des anciens et des nouveaux numéros.
    CREATE TEMP TABLE graine_v990 (type text, id bigint, ancien text, nouveau text) ON COMMIT DROP;

    INSERT INTO graine_v990
    SELECT 'RDV', id, numero, 'RDV-' || a || '-' || lpad(row_number() OVER (PARTITION BY a ORDER BY created_at, id)::text, 4, '0')
      FROM (SELECT id, numero, created_at, EXTRACT(YEAR FROM created_at AT TIME ZONE v_zone)::int AS a FROM rdv) x;
    INSERT INTO graine_v990
    SELECT 'INT', id, numero, 'INT-' || a || '-' || lpad(row_number() OVER (PARTITION BY a ORDER BY created_at, id)::text, 4, '0')
      FROM (SELECT id, numero, created_at, EXTRACT(YEAR FROM created_at AT TIME ZONE v_zone)::int AS a FROM intervention) x;
    INSERT INTO graine_v990
    SELECT 'CMD', id, numero, 'CMD-' || a || '-' || lpad(row_number() OVER (PARTITION BY a ORDER BY date_commande, id)::text, 4, '0')
      FROM (SELECT id, numero, date_commande, EXTRACT(YEAR FROM date_commande AT TIME ZONE v_zone)::int AS a FROM commande) x;
    INSERT INTO graine_v990
    SELECT 'FIL', id, numero, 'FIL-' || a || '-' || lpad(row_number() OVER (PARTITION BY a ORDER BY created_at, id)::text, 4, '0')
      FROM (SELECT id, numero, created_at, EXTRACT(YEAR FROM created_at AT TIME ZONE v_zone)::int AS a FROM conversation) x;
    INSERT INTO graine_v990
    SELECT 'FAC', id, numero, exercice || '-' || lpad(row_number() OVER (PARTITION BY exercice ORDER BY date_emission, id)::text, 4, '0')
      FROM facture;
    DELETE FROM graine_v990 WHERE ancien = nouveau;

    -- Deux passes : numéro provisoire, puis définitif, pour ne jamais croiser l'unicité.
    UPDATE rdv r SET numero = 'TMP-' || r.id FROM graine_v990 g WHERE g.type = 'RDV' AND g.id = r.id;
    UPDATE rdv r SET numero = g.nouveau FROM graine_v990 g WHERE g.type = 'RDV' AND g.id = r.id;
    UPDATE intervention i SET numero = 'TMP-' || i.id FROM graine_v990 g WHERE g.type = 'INT' AND g.id = i.id;
    UPDATE intervention i SET numero = g.nouveau FROM graine_v990 g WHERE g.type = 'INT' AND g.id = i.id;
    UPDATE commande c SET numero = 'TMP-' || c.id FROM graine_v990 g WHERE g.type = 'CMD' AND g.id = c.id;
    UPDATE commande c SET numero = g.nouveau FROM graine_v990 g WHERE g.type = 'CMD' AND g.id = c.id;
    UPDATE conversation c SET numero = 'TMP-' || c.id FROM graine_v990 g WHERE g.type = 'FIL' AND g.id = c.id;
    UPDATE conversation c SET numero = g.nouveau FROM graine_v990 g WHERE g.type = 'FIL' AND g.id = c.id;

    ALTER TABLE facture DISABLE TRIGGER tg_facture_immuable;
    UPDATE facture f SET numero = 'TMP-' || f.id, sequence_annuelle = 100000 + f.id
      FROM graine_v990 g WHERE g.type = 'FAC' AND g.id = f.id;
    UPDATE facture f SET numero = g.nouveau, sequence_annuelle = substring(g.nouveau FROM 6)::int, chemin_pdf = NULL
      FROM graine_v990 g WHERE g.type = 'FAC' AND g.id = f.id;
    ALTER TABLE facture ENABLE TRIGGER tg_facture_immuable;

    UPDATE notification n SET corps = g.nouveau FROM graine_v990 g WHERE n.corps = g.ancien AND g.type <> 'FAC';
    UPDATE conversation c SET sujet = replace(c.sujet, g.ancien, g.nouveau)
      FROM graine_v990 g WHERE g.type = 'INT' AND position(g.ancien IN c.sujet) > 0;

    -- Compteurs recalés sur le plus grand numéro de chaque année.
    DELETE FROM compteur_rdv;
    INSERT INTO compteur_rdv SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM rdv GROUP BY 1;
    DELETE FROM compteur_intervention;
    INSERT INTO compteur_intervention SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM intervention GROUP BY 1;
    DELETE FROM compteur_commande;
    INSERT INTO compteur_commande SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM commande GROUP BY 1;
    DELETE FROM compteur_fil;
    INSERT INTO compteur_fil SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM conversation GROUP BY 1;
    UPDATE compteur_facture c SET dernier_numero = m.dernier, updated_at = now(), updated_by = 'demo-v990'
      FROM (SELECT exercice, max(sequence_annuelle) AS dernier FROM facture GROUP BY exercice) m
     WHERE c.exercice = m.exercice;
END $$;
