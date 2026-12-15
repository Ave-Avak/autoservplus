-- Devis F15 de démonstration : 110 devis émis sur quinze mois.
--
-- Pourquoi : aucun devis dans la graine, alors que la liste du membre, le PDF et la
-- recherche du back-office en dépendent. Un devis se tire du panier du membre pour un de
-- ses véhicules (DevisService.emettre) : il recopie les lignes du panier, leurs prix et
-- leurs taux, et les totaux du panier ventilés par taux. Valable trente jours
-- (Devis.JOURS_DE_VALIDITE) : les plus anciens sont expirés, les derniers encore valables.
--
-- Méthode : le devis de rang n est émis 3,9 n jours avant le lancement, entre 9 h et 19 h
-- selon le rang, par un membre de V921 inscrit depuis une semaine au moins, ni suspendu ni
-- anonymisé à cette date (l'anonymisation supprime les devis), qui a un véhicule actif.
-- Une à trois lignes : forfaits de l'atelier, pose seule ou pièces fournies quand la
-- prestation propose le choix, et pièces du catalogue, aux prix de la graine. Instantané du
-- client et du véhicule au jour de l'émission, comme les factures (V925).
--
-- Numéros : DEV-AAAA-NNNN par année au garage, dans l'ordre d'émission, par compteur_devis.

DO $$
DECLARE
    v_zone    CONSTANT text := 'Europe/Brussels';
    v_marque  CONSTANT text := 'demo-v926';
    c_services CONSTANT text[] := ARRAY['REVISION_COMPLETE', 'DISQUES_PLAQUETTES_AV', 'KIT_DISTRIBUTION',
        'PLAQUETTES_AV', 'REMPLACEMENT_BATTERIE', 'EMBRAYAGE', 'GEOMETRIE', 'REVISION_ANNUELLE',
        'LIQUIDE_REFROIDISSEMENT', 'DISQUES_PLAQUETTES_AR', 'RECHARGE_CLIM'];
    v_t        timestamptz;
    v_membre   RECORD;
    v_devis    bigint;
    v_langue   text;
BEGIN
    CREATE TEMP TABLE graine_v926_ligne (devis bigint, rang smallint, nature text, libelle text, quantite smallint,
                                         prix numeric, taux numeric, pieces_client boolean) ON COMMIT DROP;

    FOR n IN 1..110 LOOP
        v_t := (date_trunc('day', (now() - make_interval(hours => (n * 936) / 10)) AT TIME ZONE v_zone)
                + make_interval(hours => 9, mins => (n * 37) % 600)) AT TIME ZONE v_zone;

        SELECT u.* INTO v_membre
          FROM (SELECT u.id, u.langue, u.prenom, u.nom, u.rue, u.numero_rue, u.code_postal, u.localite, u.pays,
                       row_number() OVER (ORDER BY u.created_at) AS ordre, count(*) OVER () AS total
                  FROM utilisateur u
                 WHERE u.created_by = 'demo-v921' AND u.email_verifie_le IS NOT NULL AND u.anonymise_le IS NULL
                   AND u.created_at < v_t - interval '7 days'
                   AND EXISTS (SELECT 1 FROM vehicule v WHERE v.membre_id = u.id AND v.created_at < v_t
                                  AND coalesce(v.deleted_at, 'infinity') > v_t)
                   AND NOT EXISTS (
                       SELECT 1 FROM historique_statut_utilisateur s
                        WHERE s.utilisateur_id = u.id AND s.statut_apres = 'SUSPENDU' AND s.horodatage <= v_t
                          AND coalesce((SELECT min(a.horodatage) FROM historique_statut_utilisateur a
                                         WHERE a.utilisateur_id = u.id AND a.statut_avant = 'SUSPENDU'
                                           AND a.horodatage > s.horodatage), 'infinity') > v_t)) u
         WHERE u.ordre = 1 + (n * 17) % u.total;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'devis % sans membre éligible le %', n, v_t;
        END IF;
        v_langue := CASE WHEN v_membre.langue = 'nl' THEN 'nl' ELSE 'fr' END;

        INSERT INTO devis (reference, numero, membre_id, date_emission, valable_jusqu_au, langue_document,
                           client_prenom, client_nom, client_rue, client_numero_rue, client_code_postal,
                           client_localite, client_pays, vehicule_plaque, vehicule_marque, vehicule_modele,
                           montant_htva, montant_tva, montant_tvac, created_at, updated_at, created_by, updated_by)
        SELECT md5(v_marque || '-devis-' || n)::uuid, 'DEV-EN-COURS-' || n, v_membre.id, v_t,
               (v_t AT TIME ZONE v_zone)::date + 30, v_langue,
               v_membre.prenom,
               coalesce((SELECT h.valeur_avant FROM historique_modification_compte h
                          WHERE h.utilisateur_id = v_membre.id AND h.champ = 'NOM' AND h.horodatage > v_t
                          ORDER BY h.horodatage LIMIT 1), v_membre.nom),
               CASE WHEN a.rue_avant THEN NULL ELSE v_membre.rue END,
               CASE WHEN a.rue_avant THEN NULL ELSE v_membre.numero_rue END,
               CASE WHEN a.rue_avant THEN NULL ELSE v_membre.code_postal END,
               CASE WHEN a.rue_avant THEN NULL ELSE v_membre.localite END,
               v_membre.pays, ve.plaque, ve.marque, ve.modele, 0.01, 0, 0.01, v_t, v_t, v_marque, v_marque
          FROM (SELECT EXISTS (SELECT 1 FROM historique_modification_compte h
                                WHERE h.utilisateur_id = v_membre.id AND h.champ = 'RUE' AND h.horodatage > v_t)
                       AS rue_avant) a,
               LATERAL (SELECT v.plaque, v.marque, v.modele FROM vehicule v
                         WHERE v.membre_id = v_membre.id AND v.created_at < v_t
                           AND coalesce(v.deleted_at, 'infinity') > v_t
                         ORDER BY v.id DESC LIMIT 1) ve
        RETURNING id INTO v_devis;

        -- Première ligne : un forfait, pose seule une fois sur quatre quand elle est proposée.
        INSERT INTO graine_v926_ligne
        SELECT v_devis, 0, 'PRESTATION',
               CASE WHEN v_langue = 'nl' THEN coalesce(s.libelle_nl, s.libelle) ELSE s.libelle END, 1,
               CASE WHEN s.prix_pose_seule_htva IS NOT NULL AND n % 4 = 0 THEN s.prix_pose_seule_htva ELSE s.prix_htva END,
               s.taux_tva,
               CASE WHEN s.prix_pose_seule_htva IS NOT NULL THEN n % 4 = 0 END
          FROM service s WHERE s.code = c_services[1 + (n * 7) % 11];

        -- Deuxième et troisième lignes : pièces du catalogue.
        IF n % 3 <> 0 THEN
            INSERT INTO graine_v926_ligne
            SELECT v_devis, k::smallint, 'PIECE',
                   CASE WHEN v_langue = 'nl' THEN coalesce(p.libelle_nl, p.libelle) ELSE p.libelle END,
                   (1 + (n + k) % 2)::smallint, p.prix_htva, p.taux_tva, NULL
              FROM generate_series(1, 1 + n % 2) AS k
              CROSS JOIN LATERAL (
                  SELECT p.* FROM piece p JOIN categorie c ON c.id = p.categorie_id
                   WHERE p.actif AND p.deleted_at IS NULL AND c.code LIKE 'P\_%'
                   ORDER BY (p.id * 11 + n * 5 + k * 3) % 89, p.id
                   LIMIT 1) p;
        END IF;
    END LOOP;

    INSERT INTO ligne_devis (devis_id, rang, libelle, quantite, prix_unitaire_htva, taux_tva, pieces_client, nature)
    SELECT devis, rang, libelle, quantite, prix, taux, pieces_client, nature
      FROM graine_v926_ligne ORDER BY devis, rang;

    -- Totaux du panier recopiés : ventilation par taux, comme les factures (V925). Le devis
    -- est inséré avec un total provisoire d'un cent, ck_devis_montants refusant un total nul.
    UPDATE devis d
       SET montant_htva = t.htva, montant_tva = t.tva, montant_tvac = t.tvac
      FROM (SELECT devis_id, sum(base) AS htva, sum(tvac - base) AS tva, sum(tvac) AS tvac
              FROM (SELECT devis_id, taux_tva, sum(tvac) AS tvac,
                           round(sum(tvac) / (1 + round(taux_tva / 100, 4)), 2) AS base
                      FROM (SELECT devis_id, taux_tva,
                                   round(round(prix_unitaire_htva * (1 + round(taux_tva / 100, 4)), 2) * quantite, 2)
                                       AS tvac
                              FROM ligne_devis) l
                     GROUP BY devis_id, taux_tva) tr
             GROUP BY devis_id) t
     WHERE d.id = t.devis_id AND d.created_by = v_marque;

    UPDATE devis d
       SET numero = n.numero
      FROM (SELECT x.id, 'DEV-' || x.exercice || '-' || lpad((coalesce(c.dernier_numero, 0)
                       + row_number() OVER (PARTITION BY x.exercice ORDER BY x.date_emission, x.id))::text, 4, '0')
                       AS numero
              FROM (SELECT id, date_emission, EXTRACT(YEAR FROM date_emission AT TIME ZONE v_zone)::smallint AS exercice
                      FROM devis WHERE created_by = v_marque) x
              LEFT JOIN compteur_devis c ON c.exercice = x.exercice) n
     WHERE d.id = n.id;

    INSERT INTO compteur_devis (exercice, dernier_numero)
    SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM devis GROUP BY 1
    ON CONFLICT (exercice) DO UPDATE SET dernier_numero = greatest(compteur_devis.dernier_numero, excluded.dernier_numero);
END $$;
