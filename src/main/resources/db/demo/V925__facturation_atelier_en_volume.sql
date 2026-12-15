-- Factures d'atelier, encaissements au comptoir et notes de crédit d'atelier.
--
-- Pourquoi : la démonstration ne portait qu'une facture, celle d'une commande, et aucune
-- facture d'atelier (AUD-255) ni note de crédit. Chaque intervention terminée reçoit ici sa
-- facture de clôture, celles de V900 et V915 comprises, comme FactureService.
-- emettrePourIntervention : lignes facturables seules (lignes du rendez-vous et ajouts
-- acceptés, jamais un ajout refusé), montants ventilés par taux sur le total du document
-- comme CalculTva.ventiler, émise à la clôture, échéance le jour même au garage.
--
-- Calcul : TVAC de chaque ligne = TVAC unitaire arrondi au cent, fois la quantité, arrondi
-- au cent. Par taux, la base est le total TVAC divisé par 1 + taux, arrondie au cent, et
-- la TVA la différence. Toutes les lignes de la graine sont à 21 % : chaque facture porte
-- son taux unique (taux_tva_applique). GraineDemonstrationIT refait ce calcul en Java par
-- CalculTva.
--
-- Client : l'instantané de la facture reprend le nom et l'adresse du titulaire au jour de
-- l'émission. Une valeur changée après coup se relit dans historique_modification_compte
-- (valeur_avant de la première modification postérieure). Pour un compte anonymisé,
-- dont l'historique est vidé, le nom et l'adresse d'origine se refont à partir du rang,
-- par les mêmes tableaux que V921 : la facture, conservée dix ans, garde le client réel.
--
-- Numéros : une seule suite par exercice pour les factures d'atelier et de commande
-- (GenerateurNumeroFacture), tenue par compteur_facture. Les factures sont numérotées ici
-- dans l'ordre de leur émission, à la suite du compteur. La facture de V900, émise avant
-- et datée de la fin de l'historique, est remise dans l'ordre avec les autres par V990.
--
-- Encaissements : un par facture, au terminal, en espèces ou par virement, le jour de
-- l'émission ou, pour un virement, deux à six jours plus tard. Les vingt dernières factures
-- ne se règlent pas par virement, dont la date tomberait après le lancement : le nombre de
-- lignes ne dépend pas du jour où la graine est jouée. Un sur vingt est d'abord
-- saisi sous un mauvais moyen, annulé avec son motif, puis saisi juste (EncaissementService).
-- Les cinq dernières factures attendent leur règlement.
--
-- Notes de crédit d'atelier : une facture sur vingt-cinq, hors des vingt dernières et de
-- celles des comptes anonymisés, est
-- annulée en totalité trois à douze jours après son émission, avec sa précision
-- obligatoire (Avoir.annulantFactureAtelier), montants recopiés de la facture.

DO $$
DECLARE
    v_zone    CONSTANT text := 'Europe/Brussels';
    v_marque  CONSTANT text := 'demo-v925';
    v_admin_email text;

    -- Tableaux de V921, pour l'identité d'origine des comptes anonymisés.
    c_prenoms CONSTANT text[] := ARRAY['Camille', 'Lars', 'Inès', 'Bram', 'Chloé', 'Youssef', 'Emma',
        'Arthur', 'Fatima', 'Noah', 'Léa', 'Wout', 'Manon', 'Rayan', 'Charlotte', 'Jonas', 'Amira',
        'Louis', 'Zoé', 'Pieter'];
    c_noms CONSTANT text[] := ARRAY['Lambert', 'Maes', 'Jacobs', 'Willems', 'Goossens', 'Lejeune',
        'Leclercq', 'Simon', 'Laurent', 'Martin', 'Vermeulen', 'De Smet', 'Hermans', 'Bertrand',
        'El Idrissi', 'Renard', 'Michiels', 'Collard', 'Delvaux'];
    c_rues CONSTANT text[] := ARRAY['Rue de la Station', 'Avenue des Tilleuls', 'Chaussée de Mons',
        'Rue du Moulin', 'Kerkstraat', 'Stationsstraat', 'Rue des Écoles', 'Avenue de la Gare',
        'Rue Haute', 'Dorpsstraat', 'Rue des Fleurs', 'Avenue du Parc'];
    c_codes CONSTANT text[] := ARRAY['1000', '1030', '1040', '1050', '1060', '1070', '1080', '1090',
        '1140', '1150', '1180', '1190', '1200', '1700', '1930'];
    c_localites CONSTANT text[] := ARRAY['Bruxelles', 'Schaerbeek', 'Etterbeek', 'Ixelles',
        'Saint-Gilles', 'Anderlecht', 'Molenbeek-Saint-Jean', 'Jette', 'Evere', 'Woluwe-Saint-Pierre',
        'Uccle', 'Forest', 'Woluwe-Saint-Lambert', 'Dilbeek', 'Zaventem'];
    c_precisions CONSTANT text[] := ARRAY[
        'Intervention offerte après la réclamation du client sur le délai de remise du véhicule.',
        'Travail repris sous garantie, facture annulée en accord avec le client.',
        'Geste commercial : la pièce commandée est arrivée avec deux jours de retard.'];
BEGIN
    SELECT email INTO STRICT v_admin_email FROM utilisateur WHERE email = 'admin@bielle-bleue.test';

    CREATE TEMP TABLE graine_v925 ON COMMIT DROP AS
    WITH lignes AS (
        SELECT l.intervention_id, l.taux_tva,
               round(round(l.prix_unitaire_htva * (1 + round(l.taux_tva / 100, 4)), 2) * l.quantite, 2) AS tvac
          FROM ligne_intervention l
         WHERE NOT l.ajoutee_en_cours OR l.accord_membre
    ), tranches AS (
        SELECT intervention_id, taux_tva, sum(tvac) AS tvac,
               round(sum(tvac) / (1 + round(taux_tva / 100, 4)), 2) AS base
          FROM lignes GROUP BY intervention_id, taux_tva
    ), totaux AS (
        SELECT intervention_id, sum(base) AS htva, sum(tvac - base) AS tva, sum(tvac) AS tvac,
               CASE WHEN count(*) = 1 THEN min(taux_tva) END AS taux
          FROM tranches GROUP BY intervention_id
    ), rangs AS (
        SELECT u.id, row_number() OVER (ORDER BY u.created_at)::int AS rang
          FROM utilisateur u WHERE u.created_by = 'demo-v921'
    )
    SELECT row_number() OVER (ORDER BY i.fin_reelle, i.id)::int AS ordre,
           i.id AS intervention, v.membre_id AS membre, i.fin_reelle AS emission, i.langue_document AS langue,
           EXTRACT(YEAR FROM i.fin_reelle AT TIME ZONE v_zone)::smallint AS exercice,
           t.htva, t.tva, t.tvac, t.taux,
           u.anonymise_le IS NOT NULL AS anonyme, rg.rang
      FROM intervention i
      JOIN vehicule v ON v.id = i.vehicule_id
      JOIN utilisateur u ON u.id = v.membre_id
      JOIN totaux t ON t.intervention_id = i.id
      LEFT JOIN rangs rg ON rg.id = u.id
     WHERE i.statut = 'TERMINEE'
       AND NOT EXISTS (SELECT 1 FROM facture f WHERE f.intervention_id = i.id);

    INSERT INTO facture (reference, numero, exercice, sequence_annuelle, intervention_id, membre_id,
                         montant_htva, montant_tva, montant_tvac, taux_tva_applique, date_emission, date_echeance,
                         client_prenom, client_nom, client_rue, client_numero_rue, client_code_postal,
                         client_localite, client_pays, langue_document,
                         created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-facture-' || g.intervention)::uuid,
           g.exercice || '-' || lpad(n.sequence::text, 4, '0'), g.exercice, n.sequence,
           g.intervention, g.membre, g.htva, g.tva, g.tvac, g.taux, g.emission,
           (g.emission AT TIME ZONE v_zone)::date,
           CASE WHEN g.anonyme THEN c_prenoms[1 + g.rang % 20] ELSE u.prenom END,
           CASE WHEN g.anonyme THEN c_noms[1 + g.rang % 19] ELSE coalesce(a.nom, u.nom) END,
           CASE WHEN g.anonyme THEN CASE WHEN g.rang % 3 <> 0 THEN c_rues[1 + g.rang % 12] END
                ELSE CASE WHEN a.rue_avant THEN NULL ELSE u.rue END END,
           CASE WHEN g.anonyme THEN CASE WHEN g.rang % 3 <> 0 THEN ((g.rang * 7) % 120 + 1)::text END
                ELSE CASE WHEN a.rue_avant THEN NULL ELSE u.numero_rue END END,
           CASE WHEN g.anonyme THEN CASE WHEN g.rang % 3 <> 0 THEN c_codes[1 + g.rang % 15] END
                ELSE CASE WHEN a.rue_avant THEN NULL ELSE u.code_postal END END,
           CASE WHEN g.anonyme THEN CASE WHEN g.rang % 3 <> 0 THEN c_localites[1 + g.rang % 15] END
                ELSE CASE WHEN a.rue_avant THEN NULL ELSE u.localite END END,
           CASE WHEN g.anonyme THEN 'Belgique' ELSE u.pays END,
           g.langue, g.emission, g.emission, v_marque, v_marque
      FROM graine_v925 g
      JOIN utilisateur u ON u.id = g.membre
      JOIN (SELECT x.ordre, coalesce(c.dernier_numero, 0)
                   + row_number() OVER (PARTITION BY x.exercice ORDER BY x.ordre) AS sequence
              FROM graine_v925 x LEFT JOIN compteur_facture c ON c.exercice = x.exercice) n ON n.ordre = g.ordre
      LEFT JOIN LATERAL (
          SELECT (SELECT h.valeur_avant FROM historique_modification_compte h
                   WHERE h.utilisateur_id = u.id AND h.champ = 'NOM' AND h.horodatage > g.emission
                   ORDER BY h.horodatage LIMIT 1) AS nom,
                 EXISTS (SELECT 1 FROM historique_modification_compte h
                          WHERE h.utilisateur_id = u.id AND h.champ = 'RUE' AND h.horodatage > g.emission) AS rue_avant
      ) a ON TRUE
     ORDER BY g.ordre;

    INSERT INTO compteur_facture (exercice, dernier_numero, updated_at, updated_by)
    SELECT exercice, max(sequence_annuelle), now(), v_marque
      FROM facture GROUP BY exercice
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_facture.dernier_numero, excluded.dernier_numero),
            updated_at = excluded.updated_at, updated_by = excluded.updated_by;

    -- Encaissements au comptoir.
    CREATE TEMP TABLE graine_v925_reglement ON COMMIT DROP AS
    SELECT f.id AS facture, f.montant_tvac, f.date_emission, g.ordre,
           CASE WHEN g.ordre % 20 < 12 THEN 'TERMINAL' WHEN g.ordre % 20 < 17 THEN 'ESPECES'
                WHEN g.ordre > (SELECT max(ordre) FROM graine_v925) - 20 THEN 'TERMINAL'
                ELSE 'VIREMENT' END AS moyen
      FROM facture f JOIN graine_v925 g ON g.intervention = f.intervention_id
     WHERE g.ordre <= (SELECT max(ordre) FROM graine_v925) - 5;

    INSERT INTO encaissement (reference, facture_id, moyen, montant, date_encaissement, annule_le, annule_par,
                              motif_annulation, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-encaissement-annule-' || r.facture)::uuid, r.facture,
           CASE r.moyen WHEN 'TERMINAL' THEN 'ESPECES' ELSE 'TERMINAL' END, r.montant_tvac,
           (r.date_emission AT TIME ZONE v_zone)::date,
           r.date_emission + interval '15 minutes', v_admin_email,
           'Moyen saisi par erreur au comptoir, encaissement repris sous le bon moyen.',
           r.date_emission + interval '10 minutes', r.date_emission + interval '15 minutes', v_marque, v_marque
      FROM graine_v925_reglement r
     WHERE r.ordre % 20 = 7 AND r.moyen <> 'VIREMENT'
     ORDER BY r.ordre;

    INSERT INTO encaissement (reference, facture_id, moyen, montant, date_encaissement,
                              created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-encaissement-' || r.facture)::uuid, r.facture, r.moyen, r.montant_tvac,
           (r.date_emission AT TIME ZONE v_zone)::date + CASE WHEN r.moyen = 'VIREMENT' THEN 2 + r.ordre % 5 ELSE 0 END,
           r.date_emission + CASE WHEN r.moyen = 'VIREMENT' THEN make_interval(days => 2 + r.ordre % 5)
                                  ELSE interval '20 minutes' END,
           r.date_emission + CASE WHEN r.moyen = 'VIREMENT' THEN make_interval(days => 2 + r.ordre % 5)
                                  ELSE interval '20 minutes' END,
           v_marque, v_marque
      FROM graine_v925_reglement r
     ORDER BY r.ordre;

    -- Notes de crédit d'atelier.
    INSERT INTO avoir (reference, numero, facture_id, montant_htva, montant_tva, montant_tvac, motif, "precision",
                       date_emission, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-avoir-' || x.facture)::uuid,
           'AV-' || x.exercice || '-' || lpad((coalesce(c.dernier_numero, 0)
               + row_number() OVER (PARTITION BY x.exercice ORDER BY x.emission, x.facture))::text, 4, '0'),
           x.facture, x.montant_htva, x.montant_tva, x.montant_tvac, 'ANNULATION_ATELIER',
           c_precisions[1 + x.ordre % 3], x.emission, x.emission, x.emission, v_marque, v_marque
      FROM (SELECT f.id AS facture, f.montant_htva, f.montant_tva, f.montant_tvac, g.ordre,
                   f.date_emission + make_interval(days => 3 + g.ordre % 10) AS emission,
                   EXTRACT(YEAR FROM (f.date_emission + make_interval(days => 3 + g.ordre % 10)) AT TIME ZONE v_zone)::smallint
                       AS exercice
              FROM facture f JOIN graine_v925 g ON g.intervention = f.intervention_id
             WHERE NOT g.anonyme
               AND g.ordre <= (SELECT max(ordre) FROM graine_v925) - 20
               AND (SELECT count(*) FROM graine_v925 h WHERE NOT h.anonyme AND h.ordre <= g.ordre) % 25 = 11) x
      LEFT JOIN compteur_avoir c ON c.exercice = x.exercice
     ORDER BY x.emission, x.facture;

    INSERT INTO compteur_avoir (exercice, dernier_numero, updated_at, updated_by)
    SELECT substring(numero FROM 4 FOR 4)::smallint, max(substring(numero FROM 9)::int), now(), v_marque
      FROM avoir GROUP BY 1
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_avoir.dernier_numero, excluded.dernier_numero),
            updated_at = excluded.updated_at, updated_by = excluded.updated_by;
END $$;
