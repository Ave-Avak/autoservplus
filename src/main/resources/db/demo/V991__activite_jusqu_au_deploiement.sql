-- =====================================================================================
-- Activité du jeu de données de démonstration (seed data) jusqu'au jour du déploiement.
--
-- Pourquoi : les dates de ce jeu de données sont relatives au déploiement, mais la fin de son
-- historique se vidait. V924 laisse ouverts les dossiers des douze derniers rendez-vous, soit
-- deux semaines d'atelier sans clôture ni facture. Les dernières notes de crédit de V925 et
-- V927 tombaient cinq semaines avant le déploiement, les dernières inscriptions de V921 dix.
-- Le tableau de bord du mois du déploiement montrait zéro facture et zéro nouveau client.
-- V921 à V990 sont jouées sur « recette » et ne se modifient plus : cette migration les
-- complète, comme V931, et vient après V990 pour que la renumérotation n'ait pas à la
-- reprendre.
--
-- Ce qu'elle fait, tout tiré du rang ou de l'ordre des dates, sans hasard :
--   1. La commande de V900, payée avant d'avoir été passée, est datée de son passage.
--   2. Huit clients s'inscrivent sur les trente derniers jours, chacun avec un véhicule et
--      un panier, comme InscriptionService et la déclaration d'un véhicule.
--   3. Les dossiers ouverts de V924 sont clôturés, sauf le plus récent : avec les quatre
--      dossiers de V900, l'atelier garde cinq dossiers ouverts, dont un en attente de pièce.
--      Chaque dossier reprend où il en était (pièce reçue, accord du client, démarrage),
--      puis se clôt après la fin de son rendez-vous, dans les heures d'ouverture, entre la
--      dernière facture existante et la veille du déploiement. Les quatre dossiers ouverts de
--      V900, datés à quelques heures du lancement, tombaient la nuit quand le déploiement se
--      fait la nuit : ils sont placés dans les heures d'ouverture des derniers jours ouvrables,
--      avec leur chronologie, leurs lignes et le fil de messages du dossier.
--   4. Chaque dossier clôturé reçoit sa facture, numérotée à la suite du compteur dans
--      l'ordre des dates, sans renuméroter l'existant : toutes sont datées après la
--      dernière facture de la base. Puis sa notification « travaux terminés ».
--   5. Encaissements : les nouvelles factures sont réglées au comptoir le jour de leur
--      émission, et les cinq factures que V925 laissait en attente le sont par virement.
--      Une facture d'atelier est à régler le jour de son émission (Facture.pourIntervention)
--      et l'application n'a pas de relance : une facture impayée serait en retard sans
--      servir à rien. Il n'en reste donc aucune.
--   6. Deux notes de crédit d'atelier sur des factures des quatre dernières semaines,
--      numérotées à la suite, avec leur notification.
--
-- Calcul des montants : le même que V925 (TVAC de chaque ligne arrondi au cent, base par
-- taux tirée du total TVAC). Il est recopié et non partagé : V925 est appliquée et ne peut
-- plus appeler une fonction, et une fonction créée ici ne servirait qu'à cette migration.
-- GraineDemonstrationIT refait ce calcul en Java par CalculTva pour toutes les factures.
--
-- Sous le seul profil demo.
-- =====================================================================================

DO $$
DECLARE
    v_zone       CONSTANT text := 'Europe/Brussels';
    v_marque     CONSTANT text := 'demo-v991';
    v_maintenant CONSTANT timestamptz := now();
    v_aujourdhui CONSTANT date := (now() AT TIME ZONE 'Europe/Brussels')::date;
    v_empreinte  CONSTANT text := '$2a$12$961JgZHdN4jNeOMupQP3Muk9JMKquj8RTs1e.xP8X8R8V5vjah3US';

    c_prenoms CONSTANT text[] := ARRAY['Hélène', 'Mathis', 'Yasmine', 'Robin', 'Sofie', 'Elias', 'Anaïs', 'Thibault'];
    c_noms    CONSTANT text[] := ARRAY['Fontaine', 'Coppens', 'Bakkali', 'De Backer', 'Verbeke', 'Dumont', 'Gilson',
                                       'Lemmens'];
    c_langues CONSTANT text[] := ARRAY['fr', 'nl', 'fr', 'en', 'nl', 'fr', 'fr', 'fr'];
    -- Jours avant le déploiement : une inscription tous les trois à quatre jours.
    c_jours   CONSTANT int[]  := ARRAY[28, 24, 20, 17, 13, 9, 6, 2];
    c_modeles CONSTANT text[][] := ARRAY[
        ['Volkswagen', 'Polo', 'ESSENCE', 'WVW'], ['Toyota', 'Yaris', 'HYBRIDE', 'VNK'],
        ['Peugeot', '208', 'ESSENCE', 'VF3'], ['Skoda', 'Octavia', 'DIESEL', 'TMB'],
        ['Kia', 'Ceed', 'ESSENCE', 'U5Y'], ['Renault', 'Captur', 'HYBRIDE', 'VF1'],
        ['Citroën', 'C3', 'ESSENCE', 'VF7'], ['BMW', 'Série 1', 'DIESEL', 'WBA']];
    c_precisions CONSTANT text[] := ARRAY[
        'Travail repris sous garantie, facture annulée en accord avec le client.',
        'Geste commercial : la pièce commandée est arrivée avec deux jours de retard.'];

    v_admin       bigint;
    v_admin_email text;
    v_id          bigint;
    v_cree        timestamptz;
    v_ip          text;
    v_vehicule    bigint;
    v_debut_tranche timestamptz;
    v_precedente  timestamptz;
    v_au_plus_tot timestamptz;
    v_cloture     timestamptz;
    v_reprise     timestamptz;
    d             RECORD;
BEGIN
    SELECT id, email INTO STRICT v_admin, v_admin_email FROM utilisateur WHERE email = 'admin@bielle-bleue.test';

    -- 1. Commande de V900 : créée au lancement, payée douze jours plus tôt.
    UPDATE paiement p
       SET created_at = c.date_commande + interval '1 minute', updated_at = c.date_paiement, updated_by = v_marque
      FROM commande c
     WHERE p.commande_id = c.id AND c.created_by = 'demo' AND p.created_at > c.date_paiement;
    UPDATE ligne_panier l
       SET created_at = c.date_commande - interval '15 minutes', updated_at = c.date_commande, updated_by = v_marque
      FROM commande c
     WHERE l.commande_id = c.id AND c.created_by = 'demo' AND l.created_at > c.date_commande;
    UPDATE commande
       SET created_at = date_commande, updated_at = date_paiement, updated_by = v_marque
     WHERE created_by = 'demo' AND date_paiement IS NOT NULL AND created_at > date_paiement;

    -- 2. Nouveaux clients. Pas d'adresse : l'inscription ne la demande pas, et aucun n'a
    --    encore été facturé ni n'a commandé.
    FOR r IN 1..8 LOOP
        v_cree := ((v_aujourdhui - c_jours[r]) + make_time(9 + (r * 5) % 11, (r * 17) % 60, 0)) AT TIME ZONE v_zone;
        v_ip   := '198.51.100.' || (20 + r);
        v_id   := nextval('utilisateur_id_seq');

        INSERT INTO utilisateur (id, reference, type_utilisateur, email, mot_de_passe_hache, nom, prenom, pays,
                                 langue, statut, email_verifie, email_verifie_le, derniere_connexion,
                                 created_at, updated_at, created_by, updated_by)
        VALUES (v_id, md5(v_marque || '-utilisateur-' || r)::uuid, 'MEMBRE',
                lower(translate(c_prenoms[r] || '.' || replace(c_noms[r], ' ', '-'), 'éÉèëïÏ', 'eEeeiI')) || '@demo.test',
                v_empreinte, c_noms[r], c_prenoms[r], 'Belgique', c_langues[r], 'ACTIF', TRUE,
                v_cree + make_interval(mins => 4 + r), v_cree + make_interval(mins => 30 + r),
                v_cree, v_cree + make_interval(mins => 4 + r), v_marque, v_marque);

        INSERT INTO consentement (utilisateur_id, type_document, version_acceptee, accorde,
                                  date_consentement, adresse_ip, created_at, updated_at, created_by, updated_by)
        SELECT v_id, 'CGV', v.version, TRUE, v_cree, v_ip, v_cree, v_cree, v_marque, v_marque
          FROM version_document v
         WHERE v.type_document = 'CGV' AND v.langue = 'fr' AND v.date_effet <= v_cree
         ORDER BY v.date_effet DESC, v.version DESC
         LIMIT 1;

        IF r % 2 = 1 THEN
            INSERT INTO consentement (utilisateur_id, type_document, version_acceptee, accorde,
                                      date_consentement, adresse_ip, created_at, updated_at, created_by, updated_by)
            SELECT v_id, t.type_document, v.version, t.accorde, v_cree + interval '2 minutes', v_ip,
                   v_cree + interval '2 minutes', v_cree + interval '2 minutes', v_marque, v_marque
              FROM (VALUES ('COOKIES_ANALYTIQUE', r % 4 = 1), ('COOKIES_MARKETING', FALSE)) AS t(type_document, accorde)
             CROSS JOIN LATERAL (
                 SELECT version FROM version_document
                  WHERE type_document = 'COOKIES' AND langue = 'fr' AND date_effet <= v_cree
                  ORDER BY date_effet DESC, version DESC
                  LIMIT 1) v;
        END IF;

        INSERT INTO vehicule (reference, membre_id, plaque, marque, modele, motorisation, annee, kilometrage,
                              numero_chassis, actif, created_at, updated_at, created_by, updated_by)
        VALUES (md5(v_marque || '-vehicule-' || r)::uuid, v_id, '2-VLP-' || lpad(r::text, 3, '0'),
                c_modeles[r][1], c_modeles[r][2], c_modeles[r][3], 2015 + (r * 3) % 10,
                (EXTRACT(YEAR FROM v_cree AT TIME ZONE v_zone)::int - (2015 + (r * 3) % 10) + 1) * (9000 + r * 613),
                c_modeles[r][4] || 'ZZZ9V' || lpad((9100 + r)::text, 9, '0'),
                TRUE, v_cree + interval '25 minutes', v_cree + interval '25 minutes', v_marque, v_marque)
        RETURNING id INTO v_vehicule;

        INSERT INTO panier (reference, membre_id, created_at, updated_at, created_by, updated_by)
        VALUES (md5(v_marque || '-panier-' || r)::uuid, v_id, v_cree + interval '40 minutes',
                v_cree + interval '40 minutes', v_marque, v_marque);
    END LOOP;

    -- 3. Dossiers ouverts de V900 : chacun garde sa chronologie, décalée pour commencer à une
    --    heure d'ouverture d'un des derniers jours ouvrables (du lundi au vendredi). En
    --    attente de pièce depuis trois jours, en attente du client et en cours depuis la
    --    veille, planifié la veille au soir.
    CREATE TEMP TABLE graine_v991_jour ON COMMIT DROP AS
    SELECT j.jour, row_number() OVER (ORDER BY j.jour DESC)::int AS rang
      FROM (SELECT g::date AS jour FROM generate_series(v_aujourdhui - 14, v_aujourdhui - 1, interval '1 day') g) j
     WHERE EXTRACT(ISODOW FROM j.jour) <= 5
       AND to_char(j.jour, 'MM-DD') NOT IN ('01-01', '05-01', '07-21', '08-15', '11-01', '11-11', '12-25');

    CREATE TEMP TABLE graine_v991_decalage ON COMMIT DROP AS
    SELECT i.id AS inter, i.statut, c.ancrage - coalesce(h.premier, i.created_at) AS decalage, c.ancrage
      FROM intervention i
      LEFT JOIN LATERAL (SELECT min(x.horodatage) AS premier FROM historique_statut_intervention x
                          WHERE x.intervention_id = i.id) h ON TRUE
      JOIN LATERAL (SELECT (j.jour + CASE i.statut WHEN 'EN_COURS' THEN time '13:05'
                                                   WHEN 'PLANIFIEE' THEN time '16:40'
                                                   ELSE time '08:05' END) AT TIME ZONE v_zone AS ancrage
                      FROM graine_v991_jour j
                     WHERE j.rang = CASE i.statut WHEN 'SUSPENDUE' THEN 3 ELSE 1 END) c ON TRUE
     WHERE i.created_by = 'demo' AND i.statut NOT IN ('TERMINEE', 'ANNULEE');

    UPDATE historique_statut_intervention h
       SET horodatage = h.horodatage + dc.decalage, created_at = h.created_at + dc.decalage,
           updated_at = h.updated_at + dc.decalage, updated_by = v_marque
      FROM graine_v991_decalage dc
     WHERE h.intervention_id = dc.inter;
    UPDATE ligne_intervention l
       SET created_at = coalesce((SELECT max(h.horodatage) FROM historique_statut_intervention h
                                   WHERE h.intervention_id = l.intervention_id
                                     AND h.statut_apres = 'ATTENTE_VALIDATION_MEMBRE'), dc.ancrage),
           updated_at = coalesce((SELECT max(h.horodatage) FROM historique_statut_intervention h
                                   WHERE h.intervention_id = l.intervention_id
                                     AND h.statut_apres = 'ATTENTE_VALIDATION_MEMBRE'), dc.ancrage),
           updated_by = v_marque
      FROM graine_v991_decalage dc
     WHERE l.intervention_id = dc.inter AND l.ajoutee_en_cours;
    UPDATE ligne_intervention l
       SET created_at = dc.ancrage, updated_at = dc.ancrage, updated_by = v_marque
      FROM graine_v991_decalage dc
     WHERE l.intervention_id = dc.inter AND NOT l.ajoutee_en_cours;
    UPDATE intervention i
       SET created_at = dc.ancrage,
           debut_reel = i.debut_reel + dc.decalage,
           updated_at = coalesce((SELECT max(h.horodatage) FROM historique_statut_intervention h
                                   WHERE h.intervention_id = i.id), dc.ancrage),
           updated_by = v_marque
      FROM graine_v991_decalage dc
     WHERE i.id = dc.inter;
    UPDATE message m
       SET date_envoi = m.date_envoi + dc.decalage, lu_le = m.lu_le + dc.decalage,
           created_at = m.created_at + dc.decalage, updated_at = m.updated_at + dc.decalage, updated_by = v_marque
      FROM conversation f JOIN graine_v991_decalage dc ON dc.inter = f.intervention_id
     WHERE m.conversation_id = f.id;
    UPDATE conversation f
       SET created_at = (SELECT min(m.date_envoi) FROM message m WHERE m.conversation_id = f.id),
           updated_at = (SELECT max(m.date_envoi) FROM message m WHERE m.conversation_id = f.id),
           updated_by = v_marque
      FROM graine_v991_decalage dc
     WHERE f.intervention_id = dc.inter;
    UPDATE notification n
       SET date_envoi = n.date_envoi + dc.decalage, date_lecture = n.date_lecture + dc.decalage,
           created_at = n.created_at + dc.decalage, updated_at = n.updated_at + dc.decalage, updated_by = v_marque
      FROM intervention i JOIN graine_v991_decalage dc ON dc.inter = i.id
     WHERE n.created_by = 'demo' AND n.corps = i.numero;

    -- 4. Clôture des dossiers ouverts de V924, sauf le plus récent.
    SELECT max(date_emission) INTO STRICT v_debut_tranche FROM facture;

    -- Créneaux de clôture : heures d'ouverture, du lundi au samedi matin, hors jours fériés
    -- à date fixe, après la dernière facture et avant le jour du déploiement.
    CREATE TEMP TABLE graine_v991_creneau ON COMMIT DROP AS
    SELECT (j.jour + h.heure) AT TIME ZONE v_zone AS creneau
      FROM generate_series((v_debut_tranche AT TIME ZONE v_zone)::date, v_aujourdhui - 1, interval '1 day') AS g(jour_ts)
     CROSS JOIN LATERAL (SELECT g.jour_ts::date AS jour) j
     CROSS JOIN LATERAL unnest(CASE WHEN EXTRACT(ISODOW FROM j.jour) = 6
                                    THEN ARRAY[time '10:00', time '11:30']
                                    ELSE ARRAY[time '10:00', time '11:30', time '15:00', time '16:30'] END) AS h(heure)
     WHERE EXTRACT(ISODOW FROM j.jour) <> 7
       AND to_char(j.jour, 'MM-DD') NOT IN ('01-01', '05-01', '07-21', '08-15', '11-01', '11-11', '12-25')
       AND (j.jour + h.heure) AT TIME ZONE v_zone > v_debut_tranche;

    CREATE TEMP TABLE graine_v991_cloture (inter bigint, statut_avant text, cloture timestamptz, ordre int)
        ON COMMIT DROP;

    v_precedente := v_debut_tranche;
    FOR d IN
        SELECT i.id, i.statut, i.vehicule_id, r.debut, r.fin, r.membre_id,
               (SELECT max(h.horodatage) FROM historique_statut_intervention h WHERE h.intervention_id = i.id) AS dernier
          FROM intervention i JOIN rdv r ON r.id = i.rdv_id
         WHERE i.created_by = 'demo-v924' AND i.statut NOT IN ('TERMINEE', 'ANNULEE')
           AND r.debut < (SELECT max(x.debut) FROM intervention y JOIN rdv x ON x.id = y.rdv_id
                           WHERE y.created_by = 'demo-v924' AND y.statut NOT IN ('TERMINEE', 'ANNULEE'))
         ORDER BY r.debut, i.id
    LOOP
        -- Ce qui reste à faire avant la clôture : démarrer, recevoir la pièce, obtenir l'accord.
        v_au_plus_tot := greatest(v_precedente, d.fin, CASE d.statut
            WHEN 'PLANIFIEE' THEN d.debut + interval '75 minutes'
            WHEN 'SUSPENDUE' THEN d.dernier + interval '2 hours'
            WHEN 'ATTENTE_VALIDATION_MEMBRE' THEN d.dernier + interval '4 hours'
            ELSE d.dernier + interval '1 hour' END);
        SELECT min(creneau) INTO v_cloture FROM graine_v991_creneau WHERE creneau > v_au_plus_tot;
        IF v_cloture IS NULL THEN
            RAISE EXCEPTION 'aucun créneau de clôture pour l''intervention %', d.id;
        END IF;

        IF d.statut = 'PLANIFIEE' THEN
            v_reprise := d.debut + interval '15 minutes';
            UPDATE intervention SET debut_reel = v_reprise WHERE id = d.id;
            INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage,
                                                        auteur_id, created_at, updated_at, created_by, updated_by)
            VALUES (d.id, 'PLANIFIEE', 'EN_COURS', v_reprise, v_admin, v_reprise, v_reprise, v_marque, v_marque);
        ELSIF d.statut = 'SUSPENDUE' THEN
            v_reprise := v_cloture - interval '90 minutes';
            INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage,
                                                        auteur_id, created_at, updated_at, created_by, updated_by)
            VALUES (d.id, 'SUSPENDUE', 'EN_COURS', v_reprise, v_admin, v_reprise, v_reprise, v_marque, v_marque);
        ELSIF d.statut = 'ATTENTE_VALIDATION_MEMBRE' THEN
            -- Le client accepte le dépassement, trois heures après la demande, comme dans V924.
            v_reprise := d.dernier + interval '3 hours';
            UPDATE ligne_intervention
               SET accord_membre = TRUE, updated_at = v_reprise, updated_by = v_marque
             WHERE intervention_id = d.id AND ajoutee_en_cours AND accord_membre IS NULL;
            INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage,
                                                        auteur_id, created_at, updated_at, created_by, updated_by)
            VALUES (d.id, 'ATTENTE_VALIDATION_MEMBRE', 'EN_COURS', v_reprise, d.membre_id, v_reprise, v_reprise,
                    v_marque, v_marque);
        END IF;

        INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage,
                                                    auteur_id, created_at, updated_at, created_by, updated_by)
        VALUES (d.id, 'EN_COURS', 'TERMINEE', v_cloture, v_admin, v_cloture, v_cloture, v_marque, v_marque);

        UPDATE intervention i
           SET statut = 'TERMINEE', fin_reelle = v_cloture,
               plaque_cloture = v.plaque, chassis_cloture = v.numero_chassis,
               version = (SELECT count(*) - 1 FROM historique_statut_intervention h WHERE h.intervention_id = i.id),
               updated_at = v_cloture, updated_by = v_marque
          FROM vehicule v
         WHERE i.id = d.id AND v.id = i.vehicule_id;

        INSERT INTO graine_v991_cloture VALUES (d.id, d.statut, v_cloture,
                                                (SELECT count(*) + 1 FROM graine_v991_cloture)::int);
        v_precedente := v_cloture;
    END LOOP;

    -- 5. Factures des dossiers clôturés, calcul de V925.
    CREATE TEMP TABLE graine_v991_facture ON COMMIT DROP AS
    WITH lignes AS (
        SELECT l.intervention_id, l.taux_tva,
               round(round(l.prix_unitaire_htva * (1 + round(l.taux_tva / 100, 4)), 2) * l.quantite, 2) AS tvac
          FROM ligne_intervention l
         WHERE (NOT l.ajoutee_en_cours OR l.accord_membre)
           AND l.intervention_id IN (SELECT inter FROM graine_v991_cloture)
    ), tranches AS (
        SELECT intervention_id, taux_tva, sum(tvac) AS tvac,
               round(sum(tvac) / (1 + round(taux_tva / 100, 4)), 2) AS base
          FROM lignes GROUP BY intervention_id, taux_tva
    ), totaux AS (
        SELECT intervention_id, sum(base) AS htva, sum(tvac - base) AS tva, sum(tvac) AS tvac,
               CASE WHEN count(*) = 1 THEN min(taux_tva) END AS taux
          FROM tranches GROUP BY intervention_id
    )
    SELECT c.ordre, i.id AS intervention, v.membre_id AS membre, c.cloture AS emission,
           i.langue_document AS langue, EXTRACT(YEAR FROM c.cloture AT TIME ZONE v_zone)::smallint AS exercice,
           t.htva, t.tva, t.tvac, t.taux, i.plaque_cloture, i.chassis_cloture, i.kilometrage_releve
      FROM graine_v991_cloture c
      JOIN intervention i ON i.id = c.inter
      JOIN vehicule v ON v.id = i.vehicule_id
      JOIN totaux t ON t.intervention_id = i.id;

    INSERT INTO facture (reference, numero, exercice, sequence_annuelle, intervention_id, membre_id,
                         montant_htva, montant_tva, montant_tvac, taux_tva_applique, date_emission, date_echeance,
                         client_prenom, client_nom, client_rue, client_numero_rue, client_code_postal,
                         client_localite, client_pays, langue_document, vehicule_plaque, vehicule_chassis,
                         vehicule_kilometrage, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-facture-' || g.intervention)::uuid,
           g.exercice || '-' || lpad(n.sequence::text, 4, '0'), g.exercice, n.sequence,
           g.intervention, g.membre, g.htva, g.tva, g.tvac, g.taux, g.emission,
           (g.emission AT TIME ZONE v_zone)::date,
           u.prenom, u.nom,
           coalesce(u.rue, 'Rue de la Station'), coalesce(u.numero_rue, (1 + g.intervention % 90)::text),
           coalesce(u.code_postal, '1000'), coalesce(u.localite, 'Bruxelles'), coalesce(u.pays, 'Belgique'),
           g.langue, g.plaque_cloture, g.chassis_cloture, g.kilometrage_releve,
           g.emission, g.emission, v_marque, v_marque
      FROM graine_v991_facture g
      JOIN utilisateur u ON u.id = g.membre
      JOIN (SELECT x.ordre, coalesce(c.dernier_numero, 0)
                   + row_number() OVER (PARTITION BY x.exercice ORDER BY x.emission, x.ordre) AS sequence
              FROM graine_v991_facture x LEFT JOIN compteur_facture c ON c.exercice = x.exercice) n ON n.ordre = g.ordre
     ORDER BY g.emission, g.ordre;

    INSERT INTO compteur_facture (exercice, dernier_numero, updated_at, updated_by)
    SELECT exercice, max(sequence_annuelle), v_maintenant, v_marque
      FROM facture GROUP BY exercice
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_facture.dernier_numero, excluded.dernier_numero),
            updated_at = excluded.updated_at, updated_by = excluded.updated_by;

    -- 6. Encaissements : au comptoir pour les nouvelles factures, par virement pour les
    --    factures de V925 restées en attente, deux à six jours après leur émission.
    INSERT INTO encaissement (reference, facture_id, moyen, montant, date_encaissement,
                              created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-encaissement-' || f.id)::uuid, f.id,
           CASE WHEN g.ordre % 3 = 0 THEN 'ESPECES' ELSE 'TERMINAL' END, f.montant_tvac,
           (f.date_emission AT TIME ZONE v_zone)::date,
           f.date_emission + interval '20 minutes', f.date_emission + interval '20 minutes', v_marque, v_marque
      FROM facture f JOIN graine_v991_facture g ON g.intervention = f.intervention_id
     ORDER BY f.date_emission;

    INSERT INTO encaissement (reference, facture_id, moyen, montant, date_encaissement,
                              created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-encaissement-' || x.id)::uuid, x.id, 'VIREMENT', x.montant_tvac, (x.regle AT TIME ZONE v_zone)::date,
           x.regle, x.regle, v_marque, v_marque
      FROM (SELECT f.id, f.montant_tvac,
                   least(f.date_emission + make_interval(days => 2 + (f.sequence_annuelle % 5)::int),
                         v_maintenant - interval '1 hour') AS regle
              FROM facture f
             WHERE f.created_by = 'demo-v925'
               AND NOT EXISTS (SELECT 1 FROM encaissement e WHERE e.facture_id = f.id AND e.annule_le IS NULL)
               AND NOT EXISTS (SELECT 1 FROM avoir a WHERE a.facture_id = f.id)) x
     ORDER BY x.regle, x.id;

    -- 7. Notes de crédit : la deuxième et la cinquième facture d'atelier des quatre dernières
    --    semaines, d'un client non anonymisé, annulées quatre et six jours après leur émission.
    CREATE TEMP TABLE graine_v991_avoir ON COMMIT DROP AS
    SELECT x.facture, x.montant_htva, x.montant_tva, x.montant_tvac, x.rang,
           x.date_emission + make_interval(days => 2 + x.rang / 2 * 2) AS emission
      FROM (SELECT f.id AS facture, f.montant_htva, f.montant_tva, f.montant_tvac, f.date_emission,
                   row_number() OVER (ORDER BY f.date_emission, f.id)::int AS rang
              FROM facture f JOIN utilisateur u ON u.id = f.membre_id
             WHERE f.intervention_id IS NOT NULL AND u.anonymise_le IS NULL
               AND f.date_emission >= v_maintenant - interval '28 days'
               AND NOT EXISTS (SELECT 1 FROM avoir a WHERE a.facture_id = f.id)) x
     WHERE x.rang IN (2, 5);

    INSERT INTO avoir (reference, numero, facture_id, montant_htva, montant_tva, montant_tvac, motif, "precision",
                       date_emission, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-avoir-' || x.facture)::uuid,
           'AV-' || x.exercice || '-' || lpad((coalesce(c.dernier_numero, 0)
               + row_number() OVER (PARTITION BY x.exercice ORDER BY x.emission, x.facture))::text, 4, '0'),
           x.facture, x.montant_htva, x.montant_tva, x.montant_tvac, 'ANNULATION_ATELIER',
           c_precisions[1 + x.rang % 2], x.emission, x.emission, x.emission, v_marque, v_marque
      FROM (SELECT a.*, EXTRACT(YEAR FROM a.emission AT TIME ZONE v_zone)::smallint AS exercice
              FROM graine_v991_avoir a) x
      LEFT JOIN compteur_avoir c ON c.exercice = x.exercice
     ORDER BY x.emission, x.facture;

    INSERT INTO compteur_avoir (exercice, dernier_numero, updated_at, updated_by)
    SELECT substring(numero FROM 4 FOR 4)::smallint, max(substring(numero FROM 9)::int), v_maintenant, v_marque
      FROM avoir GROUP BY 1
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_avoir.dernier_numero, excluded.dernier_numero),
            updated_at = excluded.updated_at, updated_by = excluded.updated_by;

    -- Notifications au client, comme V928 et V931 : non lue une fois sur deux pendant dix
    -- jours, menant au dossier.
    INSERT INTO notification (membre_id, type, titre, corps, statut, canal, date_envoi, date_lecture,
                              cible_type, cible_reference, created_at, updated_at, created_by, updated_by)
    SELECT n.membre, n.type, n.titre, n.argument,
           CASE WHEN n.envoi > v_maintenant - interval '10 days' AND n.rang % 2 = 0 THEN 'NON_LUE' ELSE 'LUE' END,
           'APPLICATION', n.envoi,
           CASE WHEN n.envoi > v_maintenant - interval '10 days' AND n.rang % 2 = 0 THEN NULL
                ELSE least(n.envoi + make_interval(hours => 1 + n.rang % 47), v_maintenant) END,
           'INTERVENTION', n.cible, n.envoi, n.envoi, v_marque, v_marque
      FROM (SELECT y.*, row_number() OVER (ORDER BY y.envoi, y.type)::int AS rang
              FROM (SELECT f.membre_id AS membre, 'INTERVENTION_TERMINEE' AS type, 'Travaux terminés' AS titre,
                           i.numero AS argument, i.fin_reelle AS envoi, i.reference AS cible
                      FROM graine_v991_facture g
                      JOIN intervention i ON i.id = g.intervention
                      JOIN facture f ON f.intervention_id = i.id
                    UNION ALL
                    SELECT f.membre_id, 'AVOIR_EMIS', 'Note de crédit émise', a.numero, a.date_emission, i.reference
                      FROM avoir a
                      JOIN facture f ON f.id = a.facture_id
                      JOIN intervention i ON i.id = f.intervention_id
                     WHERE a.created_by = v_marque) y) n
     ORDER BY n.envoi, n.type;
END $$;
