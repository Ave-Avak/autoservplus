-- Ventes en ligne de démonstration : 140 commandes sur quinze mois, avec leurs paiements,
-- factures, consentements, dates de remise, rétractations et interventions.
--
-- Pourquoi : une seule commande ne montrait ni le suivi des ventes du back-office, ni un
-- paiement échoué puis repris, ni une rétractation. Chaque commande suit
-- CommandeService.passer : panier converti en commande, lignes rattachées à la commande
-- avec leurs prix figés, totaux du panier ventilés par taux, preuve d'acceptation des CGV
-- en vigueur rattachée à la commande, et pour un panier de prestations la décision sur la
-- renonciation au droit de rétractation (VI.53). Un panier ne mêle jamais pièces et
-- prestations (PanierDeNatureMixteException) : une commande sur six porte une prestation.
--
-- Méthode : la commande de rang k est passée 3 k jours avant le lancement, entre 9 h et
-- 21 h, par un membre de V921 dont l'adresse est complète, ni suspendu à cette date, et
-- jamais par un compte anonymisé, dont les notifications de vente seraient effacées. Statuts : les deux plus récentes attendent leur paiement, une sur treize est
-- annulée (délai dépassé, abandon, échec définitif ou annulation par le membre), les
-- autres sont payées, une sur sept après une première tentative échouée. La facture de
-- commande est émise au paiement (FacturationPaiementListener), sans échéance.
--
-- Après le paiement : le garage saisit la date de remise d'une commande de pièces, entre
-- un et quatre jours plus tard, et la corrige une fois sur neuf (historique de la
-- commande). Trente commandes de pièces reçoivent une demande de rétractation dans le
-- délai de quatorze jours : validée (note de crédit RETRACTATION_F30, commande et paiement
-- remboursés), refusée avec son motif, ou encore en attente pour les trois plus récentes.
-- Une commande de prestations payée ouvre son intervention (Intervention.pourCommande) :
-- lignes de la commande, sans ajout, donc sans facture d'atelier (lignesAFacturer).
--
-- Numéros : commandes par compteur_commande, factures à la suite de compteur_facture
-- (V990 remet les deux suites dans l'ordre des dates), notes de crédit par compteur_avoir,
-- interventions par compteur_intervention.

DO $$
DECLARE
    v_zone    CONSTANT text := 'Europe/Brussels';
    v_marque  CONSTANT text := 'demo-v927';
    c_services CONSTANT text[] := ARRAY['VIDANGE_STD', 'REVISION_ANNUELLE', 'PLAQUETTES_AV', 'DIAG_ELEC',
        'PREPARATION_CT', 'RECHARGE_CLIM', 'CHANGEMENT_ROUES'];
    c_annulations CONSTANT text[] := ARRAY['TIMEOUT_PAIEMENT', 'ABANDON_PAIEMENT', 'ECHEC_DEFINITIF',
        'ANNULATION_MEMBRE'];
    c_methodes CONSTANT text[] := ARRAY['bancontact', 'creditcard', 'bancontact', 'kbc', 'belfius', 'bancontact'];
    c_motifs_membre CONSTANT text[] := ARRAY[
        'La pièce ne correspond pas à mon modèle.',
        'Commandée en double par erreur.',
        'J''ai trouvé la pièce chez un autre fournisseur.',
        'Je n''en ai plus besoin, le véhicule a été vendu.'];
    c_refus CONSTANT text[] := ARRAY[
        'Pièce montée sur le véhicule : le bien n''est plus dans son état d''origine.',
        'Emballage scellé ouvert, article d''hygiène non retournable.',
        'Demande reçue après l''expiration du délai de quatorze jours.'];

    v_admin    bigint;
    v_t        timestamptz;
    v_membre   RECORD;
    v_services boolean;
    v_langue   text;
    v_cmd      bigint;
    v_statut   text;
    v_paye     timestamptz;
    v_ip       text;
    v_veh      bigint;
    v_inter    bigint;
    v_devis    numeric;
    o          RECORD;
BEGIN
    SELECT id INTO STRICT v_admin FROM utilisateur WHERE email = 'admin@bielle-bleue.test';

    CREATE TEMP TABLE graine_v927 (k int, commande bigint, membre bigint, services boolean, statut text,
                                   passee timestamptz, payee timestamptz, langue text) ON COMMIT DROP;

    FOR k IN 1..140 LOOP
        v_t := (date_trunc('day', (now() - make_interval(hours => k * 72)) AT TIME ZONE v_zone)
                + make_interval(hours => 9, mins => (k * 53) % 720)) AT TIME ZONE v_zone;

        SELECT u.* INTO v_membre
          FROM (SELECT u.id, u.langue, row_number() OVER (ORDER BY u.created_at) AS ordre, count(*) OVER () AS total
                  FROM utilisateur u
                 WHERE u.created_by = 'demo-v921' AND u.email_verifie_le IS NOT NULL
                   AND u.anonymise_le IS NULL
                   AND EXISTS (SELECT 1 FROM historique_modification_compte h
                                WHERE h.utilisateur_id = u.id AND h.champ = 'RUE' AND h.horodatage < v_t - interval '1 day')
                   AND EXISTS (SELECT 1 FROM panier p WHERE p.membre_id = u.id AND p.created_at < v_t)
                   AND EXISTS (SELECT 1 FROM vehicule v WHERE v.membre_id = u.id AND v.created_at < v_t
                                  AND coalesce(v.deleted_at, 'infinity') > v_t + interval '20 days')
                   AND NOT EXISTS (
                       SELECT 1 FROM historique_statut_utilisateur s
                        WHERE s.utilisateur_id = u.id AND s.statut_apres = 'SUSPENDU'
                          AND s.horodatage <= v_t + interval '20 days'
                          AND coalesce((SELECT min(a.horodatage) FROM historique_statut_utilisateur a
                                         WHERE a.utilisateur_id = u.id AND a.statut_avant = 'SUSPENDU'
                                           AND a.horodatage > s.horodatage), 'infinity') > v_t)) u
         WHERE u.ordre = 1 + (k * 29) % u.total;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'commande % sans membre éligible le %', k, v_t;
        END IF;

        v_services := k % 6 = 0;
        v_langue := CASE WHEN v_membre.langue = 'nl' THEN 'nl' ELSE 'fr' END;
        v_statut := CASE WHEN k <= 2 THEN 'EN_ATTENTE_PAIEMENT' WHEN k % 13 = 0 THEN 'ANNULEE' ELSE 'PAYEE' END;
        v_ip := '198.51.100.' || (1 + (k * 7) % 254);

        INSERT INTO commande (reference, numero, membre_id, statut, montant_htva, montant_tva, montant_tvac,
                              date_commande, date_paiement, motif_annulation, date_annulation, rupture_a_honorer,
                              renonciation_vi53, langue_document, created_at, updated_at, created_by, updated_by)
        VALUES (md5(v_marque || '-commande-' || k)::uuid, 'CMD-EN-COURS-' || k, v_membre.id, v_statut, 0, 0, 0, v_t,
                NULL,
                CASE WHEN v_statut = 'ANNULEE' THEN c_annulations[1 + (k / 13) % 4] END,
                CASE WHEN v_statut = 'ANNULEE' THEN v_t + interval '1 hour' END,
                FALSE, v_services AND k % 12 = 0, v_langue, v_t, v_t, v_marque, v_marque)
        RETURNING id INTO v_cmd;

        IF v_services THEN
            INSERT INTO ligne_panier (commande_id, service_id, libelle_fige, quantite, prix_unitaire_htva, taux_tva,
                                      pieces_client, created_at, updated_at, created_by, updated_by)
            SELECT v_cmd, s.id, CASE WHEN v_langue = 'nl' THEN coalesce(s.libelle_nl, s.libelle) ELSE s.libelle END, 1,
                   CASE WHEN s.prix_pose_seule_htva IS NOT NULL AND k % 4 = 0 THEN s.prix_pose_seule_htva
                        ELSE s.prix_htva END,
                   s.taux_tva, CASE WHEN s.prix_pose_seule_htva IS NOT NULL THEN k % 4 = 0 END,
                   v_t - interval '20 minutes', v_t, v_marque, v_marque
              FROM service s WHERE s.code = c_services[1 + (k / 6) % 7];
        ELSE
            INSERT INTO ligne_panier (commande_id, piece_id, libelle_fige, quantite, prix_unitaire_htva, taux_tva,
                                      created_at, updated_at, created_by, updated_by)
            SELECT v_cmd, p.id, CASE WHEN v_langue = 'nl' THEN coalesce(p.libelle_nl, p.libelle) ELSE p.libelle END,
                   1 + (k + j) % 2, p.prix_htva, p.taux_tva,
                   v_t - make_interval(mins => 10 * j), v_t, v_marque, v_marque
              FROM generate_series(1, 1 + k % 4) AS j
              CROSS JOIN LATERAL (
                  SELECT p.* FROM piece p
                   WHERE p.actif AND p.deleted_at IS NULL AND p.quantite_stock >= 2
                     AND NOT EXISTS (SELECT 1 FROM ligne_panier l WHERE l.commande_id = v_cmd AND l.piece_id = p.id)
                   ORDER BY (p.id * 13 + k * 7 + j * 31) % 97, p.id
                   LIMIT 1) p;
        END IF;

        UPDATE commande c
           SET montant_htva = t.htva, montant_tva = t.tva, montant_tvac = t.tvac
          FROM (SELECT sum(base) AS htva, sum(tvac - base) AS tva, sum(tvac) AS tvac
                  FROM (SELECT taux_tva, sum(tvac) AS tvac, round(sum(tvac) / (1 + round(taux_tva / 100, 4)), 2) AS base
                          FROM (SELECT taux_tva,
                                       round(round(prix_unitaire_htva * (1 + round(taux_tva / 100, 4)), 2) * quantite, 2)
                                           AS tvac
                                  FROM ligne_panier WHERE commande_id = v_cmd) l
                         GROUP BY taux_tva) tr) t
         WHERE c.id = v_cmd;

        -- Consentements de la commande, versions en vigueur au jour de la commande.
        INSERT INTO consentement (utilisateur_id, type_document, version_acceptee, accorde, date_consentement,
                                  adresse_ip, commande_id, created_at, updated_at, created_by, updated_by)
        SELECT v_membre.id, t.type_consentement, v.version, t.accorde, v_t, v_ip, v_cmd, v_t, v_t, v_marque, v_marque
          FROM (VALUES ('CGV', 'CGV', TRUE),
                       ('RENONCIATION_RETRACTATION', 'RENONCIATION_RETRACTATION', k % 12 = 0)) AS t(type_consentement, type_version, accorde)
          CROSS JOIN LATERAL (SELECT version FROM version_document
                               WHERE type_document = t.type_version AND langue = 'fr' AND date_effet <= v_t
                               ORDER BY date_effet DESC, version DESC LIMIT 1) v
         WHERE t.type_consentement = 'CGV' OR v_services;

        -- Paiements.
        v_paye := NULL;
        IF v_statut = 'EN_ATTENTE_PAIEMENT' THEN
            INSERT INTO paiement (reference, commande_id, reference_mollie, cle_idempotence, montant, devise, statut,
                                  date_initiation, created_at, updated_at, created_by, updated_by)
            SELECT md5(v_marque || '-paiement-' || k || '-1')::uuid, v_cmd,
                   CASE WHEN k = 1 THEN 'demo_tr_v927_' || k || '_1' END, md5(v_marque || '-idem-' || k || '-1'),
                   montant_tvac, 'EUR', CASE WHEN k = 1 THEN 'EN_COURS' ELSE 'INITIE' END,
                   v_t + interval '2 minutes', v_t + interval '2 minutes', v_t + interval '2 minutes', v_marque, v_marque
              FROM commande WHERE id = v_cmd;
        ELSIF v_statut = 'ANNULEE' THEN
            INSERT INTO paiement (reference, commande_id, reference_mollie, cle_idempotence, montant, devise, methode,
                                  statut, date_initiation, date_finalisation, created_at, updated_at,
                                  created_by, updated_by)
            SELECT md5(v_marque || '-paiement-' || k || '-1')::uuid, v_cmd, 'demo_tr_v927_' || k || '_1',
                   md5(v_marque || '-idem-' || k || '-1'), montant_tvac, 'EUR',
                   CASE WHEN (k / 13) % 4 = 2 THEN c_methodes[1 + k % 6] END,
                   CASE WHEN (k / 13) % 4 = 2 THEN 'ECHOUE' ELSE 'EXPIRE' END,
                   v_t + interval '2 minutes', v_t + interval '50 minutes',
                   v_t + interval '2 minutes', v_t + interval '50 minutes', v_marque, v_marque
              FROM commande WHERE id = v_cmd;
        ELSE
            IF k % 7 = 0 THEN
                INSERT INTO paiement (reference, commande_id, reference_mollie, cle_idempotence, montant, devise,
                                      methode, statut, date_initiation, date_finalisation, created_at, updated_at,
                                      created_by, updated_by)
                SELECT md5(v_marque || '-paiement-' || k || '-1')::uuid, v_cmd, 'demo_tr_v927_' || k || '_1',
                       md5(v_marque || '-idem-' || k || '-1'), montant_tvac, 'EUR', 'creditcard', 'ECHOUE',
                       v_t + interval '2 minutes', v_t + interval '6 minutes',
                       v_t + interval '2 minutes', v_t + interval '6 minutes', v_marque, v_marque
                  FROM commande WHERE id = v_cmd;
            END IF;
            v_paye := v_t + CASE WHEN k % 7 = 0 THEN interval '15 minutes' ELSE interval '5 minutes' END;
            INSERT INTO paiement (reference, commande_id, reference_mollie, cle_idempotence, montant, devise, methode,
                                  statut, date_initiation, date_finalisation, created_at, updated_at,
                                  created_by, updated_by)
            SELECT md5(v_marque || '-paiement-' || k || '-2')::uuid, v_cmd, 'demo_tr_v927_' || k || '_2',
                   md5(v_marque || '-idem-' || k || '-2'), montant_tvac, 'EUR', c_methodes[1 + k % 6], 'REUSSI',
                   v_paye - interval '3 minutes', v_paye, v_paye - interval '3 minutes', v_paye, v_marque, v_marque
              FROM commande WHERE id = v_cmd;
            UPDATE commande SET date_paiement = v_paye, updated_at = v_paye WHERE id = v_cmd;
        END IF;

        INSERT INTO graine_v927 VALUES (k, v_cmd, v_membre.id, v_services, v_statut, v_t, v_paye, v_langue);
    END LOOP;

    -- Numéros de commande, dans l'ordre des commandes.
    UPDATE commande c
       SET numero = n.numero
      FROM (SELECT x.commande, 'CMD-' || x.exercice || '-' || lpad((coalesce(cc.dernier_numero, 0)
                       + row_number() OVER (PARTITION BY x.exercice ORDER BY x.passee, x.k))::text, 4, '0') AS numero
              FROM (SELECT g.*, EXTRACT(YEAR FROM g.passee AT TIME ZONE v_zone)::smallint AS exercice FROM graine_v927 g) x
              LEFT JOIN compteur_commande cc ON cc.exercice = x.exercice) n
     WHERE c.id = n.commande;
    INSERT INTO compteur_commande (exercice, dernier_numero)
    SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM commande GROUP BY 1
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_commande.dernier_numero, excluded.dernier_numero);

    -- Factures de commande, émises au paiement, montants de la commande.
    INSERT INTO facture (reference, numero, exercice, sequence_annuelle, commande_id, membre_id, montant_htva,
                         montant_tva, montant_tvac, taux_tva_applique, date_emission, client_prenom, client_nom,
                         client_rue, client_numero_rue, client_code_postal, client_localite, client_pays,
                         langue_document, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-facture-' || x.k)::uuid,
           x.exercice || '-' || lpad((coalesce(cf.dernier_numero, 0)
               + row_number() OVER (PARTITION BY x.exercice ORDER BY x.payee, x.k))::text, 4, '0'),
           x.exercice,
           coalesce(cf.dernier_numero, 0) + row_number() OVER (PARTITION BY x.exercice ORDER BY x.payee, x.k),
           x.commande, x.membre, c.montant_htva, c.montant_tva, c.montant_tvac,
           (SELECT min(taux_tva) FROM ligne_panier l WHERE l.commande_id = x.commande),
           x.payee, u.prenom, u.nom, u.rue, u.numero_rue, u.code_postal, u.localite, u.pays, x.langue,
           x.payee, x.payee, v_marque, v_marque
      FROM (SELECT g.*, EXTRACT(YEAR FROM g.payee AT TIME ZONE v_zone)::smallint AS exercice
              FROM graine_v927 g WHERE g.payee IS NOT NULL) x
      JOIN commande c ON c.id = x.commande
      JOIN utilisateur u ON u.id = x.membre
      LEFT JOIN compteur_facture cf ON cf.exercice = x.exercice
     ORDER BY x.payee, x.k;
    INSERT INTO compteur_facture (exercice, dernier_numero, updated_at, updated_by)
    SELECT exercice, max(sequence_annuelle), now(), v_marque FROM facture GROUP BY exercice
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_facture.dernier_numero, excluded.dernier_numero),
            updated_at = excluded.updated_at, updated_by = excluded.updated_by;

    -- Dates de remise des commandes de pièces payées, saisies par le garage.
    FOR o IN SELECT g.*, ((g.payee AT TIME ZONE v_zone)::date + 1 + g.k % 4) AS remise
               FROM graine_v927 g
              WHERE g.payee IS NOT NULL AND NOT g.services
                AND (g.payee AT TIME ZONE v_zone)::date + 1 + g.k % 4 < (now() AT TIME ZONE v_zone)::date
              ORDER BY g.k
    LOOP
        IF o.k % 9 = 0 THEN
            INSERT INTO historique_modification_commande (commande_id, champ, valeur_avant, valeur_apres, horodatage,
                                                          auteur_id, created_at, updated_at, created_by, updated_by)
            VALUES (o.commande, 'DATE_REMISE', NULL, (o.remise - 1)::text,
                    (o.remise + time '16:00') AT TIME ZONE v_zone, v_admin,
                    (o.remise + time '16:00') AT TIME ZONE v_zone, (o.remise + time '16:00') AT TIME ZONE v_zone,
                    v_marque, v_marque),
                   (o.commande, 'DATE_REMISE', (o.remise - 1)::text, o.remise::text,
                    (o.remise + time '16:30') AT TIME ZONE v_zone, v_admin,
                    (o.remise + time '16:30') AT TIME ZONE v_zone, (o.remise + time '16:30') AT TIME ZONE v_zone,
                    v_marque, v_marque);
        ELSE
            INSERT INTO historique_modification_commande (commande_id, champ, valeur_avant, valeur_apres, horodatage,
                                                          auteur_id, created_at, updated_at, created_by, updated_by)
            VALUES (o.commande, 'DATE_REMISE', NULL, o.remise::text, (o.remise + time '16:00') AT TIME ZONE v_zone,
                    v_admin, (o.remise + time '16:00') AT TIME ZONE v_zone,
                    (o.remise + time '16:00') AT TIME ZONE v_zone, v_marque, v_marque);
        END IF;
        UPDATE commande SET date_remise = o.remise, updated_at = (o.remise + time '16:30') AT TIME ZONE v_zone
         WHERE id = o.commande;
    END LOOP;

    -- Rétractations : trente commandes de pièces remises, de la plus récente à la plus
    -- ancienne. La note de crédit d'une demande validée naît avant la demande, qui la cite
    -- (ck_demande_annulation_avoir), et reçoit son numéro dans l'ordre des dates :
    -- tg_avoir_immuable interdit de le changer ensuite.
    CREATE TEMP TABLE graine_v927_demande ON COMMIT DROP AS
    SELECT x.*,
           CASE WHEN x.d <= 3 THEN 'EN_ATTENTE' WHEN x.d % 2 = 0 THEN 'VALIDEE' ELSE 'REFUSEE' END AS statut_demande,
           least((x.date_remise + 2 + x.d % 9 + time '11:00') AT TIME ZONE v_zone, now() - interval '3 hours')
               AS demandee
      FROM (SELECT g.k, g.commande, c.date_remise, f.id AS facture, f.montant_htva, f.montant_tva, f.montant_tvac,
                   row_number() OVER (ORDER BY g.k)::int AS d
              FROM graine_v927 g
              JOIN commande c ON c.id = g.commande
              JOIN facture f ON f.commande_id = g.commande
             WHERE c.date_remise IS NOT NULL AND g.k % 3 = 1
             ORDER BY g.k
             LIMIT 30) x;

    INSERT INTO avoir (reference, numero, facture_id, montant_htva, montant_tva, montant_tvac, motif,
                       date_emission, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-avoir-' || x.k)::uuid,
           'AV-' || x.exercice || '-' || lpad((coalesce(ca.dernier_numero, 0)
               + row_number() OVER (PARTITION BY x.exercice ORDER BY x.emission, x.k))::text, 4, '0'),
           x.facture, x.montant_htva, x.montant_tva, x.montant_tvac, 'RETRACTATION_F30',
           x.emission, x.emission, x.emission, v_marque, v_marque
      FROM (SELECT dm.*, dm.demandee + interval '2 days' AS emission,
                   EXTRACT(YEAR FROM (dm.demandee + interval '2 days') AT TIME ZONE v_zone)::smallint AS exercice
              FROM graine_v927_demande dm WHERE dm.statut_demande = 'VALIDEE') x
      LEFT JOIN compteur_avoir ca ON ca.exercice = x.exercice
     ORDER BY x.emission, x.k;
    INSERT INTO compteur_avoir (exercice, dernier_numero, updated_at, updated_by)
    SELECT substring(numero FROM 4 FOR 4)::smallint, max(substring(numero FROM 9)::int), now(), v_marque
      FROM avoir GROUP BY 1
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_avoir.dernier_numero, excluded.dernier_numero),
            updated_at = excluded.updated_at, updated_by = excluded.updated_by;

    INSERT INTO demande_annulation (reference, commande_id, statut, motif_membre, motif_decision, decide_par,
                                    decide_le, avoir_id, date_demande, version, created_at, updated_at,
                                    created_by, updated_by)
    SELECT md5(v_marque || '-demande-' || dm.k)::uuid, dm.commande, dm.statut_demande,
           c_motifs_membre[1 + dm.d % 4],
           CASE WHEN dm.statut_demande = 'REFUSEE' THEN c_refus[1 + dm.d % 3] END,
           CASE WHEN dm.statut_demande <> 'EN_ATTENTE' THEN v_admin END,
           CASE WHEN dm.statut_demande <> 'EN_ATTENTE' THEN dm.demandee + interval '2 days' END,
           a.id, dm.demandee, CASE WHEN dm.statut_demande <> 'EN_ATTENTE' THEN 1 ELSE 0 END,
           dm.demandee,
           CASE WHEN dm.statut_demande <> 'EN_ATTENTE' THEN dm.demandee + interval '2 days' ELSE dm.demandee END,
           v_marque, v_marque
      FROM graine_v927_demande dm
      LEFT JOIN avoir a ON a.reference = md5(v_marque || '-avoir-' || dm.k)::uuid
     ORDER BY dm.demandee;

    UPDATE commande c SET statut = 'REMBOURSEE', updated_at = dm.demandee + interval '2 days'
      FROM graine_v927_demande dm WHERE dm.statut_demande = 'VALIDEE' AND c.id = dm.commande;
    UPDATE paiement p
       SET statut = 'REMBOURSE', reference_remboursement = 'demo_re_v927_' || dm.k,
           version = p.version + 1, updated_at = dm.demandee + interval '2 days'
      FROM graine_v927_demande dm
     WHERE dm.statut_demande = 'VALIDEE' AND p.commande_id = dm.commande AND p.statut = 'REUSSI';

    -- Interventions nées d'une commande de prestations payée : planifiées pour les deux plus
    -- récentes, terminées trois jours après le paiement pour les autres.
    FOR o IN SELECT * FROM graine_v927 WHERE services AND payee IS NOT NULL ORDER BY payee LOOP
        SELECT id INTO STRICT v_veh FROM vehicule
         WHERE membre_id = o.membre AND created_at < o.payee AND coalesce(deleted_at, 'infinity') > o.payee
         ORDER BY id LIMIT 1;
        INSERT INTO intervention (reference, numero, commande_id, vehicule_id, statut, montant_devis_htva, debut_reel,
                                  fin_reelle, version, langue_document, created_at, updated_at, created_by, updated_by)
        VALUES (md5(v_marque || '-intervention-' || o.k)::uuid, 'INT-EN-COURS-C' || o.k, o.commande, v_veh,
                CASE WHEN o.k <= 12 THEN 'PLANIFIEE' ELSE 'TERMINEE' END, 0,
                CASE WHEN o.k > 12 THEN o.payee + interval '3 days' END,
                CASE WHEN o.k > 12 THEN o.payee + interval '3 days 1 hour' END,
                CASE WHEN o.k <= 12 THEN 0 ELSE 2 END, o.langue,
                o.payee + interval '1 day', CASE WHEN o.k <= 12 THEN o.payee + interval '1 day'
                                                 ELSE o.payee + interval '3 days 1 hour' END,
                v_marque, v_marque)
        RETURNING id INTO v_inter;

        INSERT INTO ligne_intervention (intervention_id, service_id, libelle_fige, quantite, prix_unitaire_htva, taux_tva,
                                        ajoutee_en_cours, unite, pieces_client, created_at, updated_at,
                                        created_by, updated_by)
        SELECT v_inter, l.service_id, l.libelle_fige, l.quantite, l.prix_unitaire_htva, l.taux_tva, FALSE, s.unite,
               l.pieces_client, o.payee + interval '1 day', o.payee + interval '1 day', v_marque, v_marque
          FROM ligne_panier l JOIN service s ON s.id = l.service_id
         WHERE l.commande_id = o.commande;
        SELECT sum(round(prix_unitaire_htva * quantite, 2)) INTO v_devis FROM ligne_intervention WHERE intervention_id = v_inter;
        UPDATE intervention SET montant_devis_htva = v_devis WHERE id = v_inter;

        INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage, auteur_id,
                                                    created_at, updated_at, created_by, updated_by)
        SELECT v_inter, e.avant, e.apres, e.t, v_admin, e.t, e.t, v_marque, v_marque
          FROM (VALUES (NULL, 'PLANIFIEE', o.payee + interval '1 day', TRUE),
                       ('PLANIFIEE', 'EN_COURS', o.payee + interval '3 days', o.k > 12),
                       ('EN_COURS', 'TERMINEE', o.payee + interval '3 days 1 hour', o.k > 12)) AS e(avant, apres, t, retenu)
         WHERE e.retenu
         ORDER BY e.t;

        INSERT INTO piece_incluse (ligne_intervention_id, piece_id, quantite, created_at, updated_at, created_by, updated_by)
        SELECT l.id, cp.piece_id, cp.quantite * l.quantite::int, l.created_at, l.created_at, v_marque, v_marque
          FROM ligne_intervention l JOIN composition_prestation cp ON cp.service_id = l.service_id
         WHERE l.intervention_id = v_inter AND l.unite = 'FORFAIT' AND l.pieces_client IS NOT TRUE
         ORDER BY l.id, cp.piece_id;
        INSERT INTO historique_piece_incluse (intervention_id, ligne_intervention_id, piece_id, evenement, quantite_avant,
                                              quantite_apres, horodatage, auteur_id, created_at, updated_at,
                                              created_by, updated_by)
        SELECT v_inter, l.id, pi.piece_id, 'COPIE', NULL, pi.quantite, l.created_at, v_admin, l.created_at, l.created_at,
               v_marque, v_marque
          FROM piece_incluse pi JOIN ligne_intervention l ON l.id = pi.ligne_intervention_id
         WHERE l.intervention_id = v_inter
         ORDER BY pi.id;
    END LOOP;

    UPDATE intervention i
       SET numero = n.numero
      FROM (SELECT x.id, 'INT-' || x.exercice || '-' || lpad((coalesce(ci.dernier_numero, 0)
                       + row_number() OVER (PARTITION BY x.exercice ORDER BY x.created_at, x.id))::text, 4, '0') AS numero
              FROM (SELECT id, created_at, EXTRACT(YEAR FROM created_at AT TIME ZONE v_zone)::smallint AS exercice
                      FROM intervention WHERE created_by = v_marque) x
              LEFT JOIN compteur_intervention ci ON ci.exercice = x.exercice) n
     WHERE i.id = n.id;
    INSERT INTO compteur_intervention (exercice, dernier_numero)
    SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM intervention WHERE numero ~ '^INT-[0-9]{4}-[0-9]+$' GROUP BY 1
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_intervention.dernier_numero, excluded.dernier_numero);
END $$;
