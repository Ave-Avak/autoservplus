-- Dossiers d'atelier des rendez-vous honorés de V923, et devis de l'intervention de V900.
--
-- Pourquoi : dix-huit interventions ne montraient ni la chronologie d'un dossier qui a vécu,
-- ni un dépassement de devis, ni les pièces incluses des forfaits. Chaque rendez-vous honoré
-- de V923 ouvre son intervention, comme dans l'application (Intervention(numero, rdv)) :
-- lignes du rendez-vous recopiées avec leurs prix figés, devis initial égal à leur somme,
-- composition des forfaits copiée en pièces incluses (COPIE au journal des pièces).
--
-- Déroulé d'un dossier, en minutes après le début du rendez-vous : créé à 5, démarré à 15.
-- Le garage ajoute ensuite deux à quatre pièces tant que le total reste sous le seuil de
-- RM-15 (devis majoré de 10 %, arrondi au cent), qu'il accepte d'office comme
-- Intervention.appliquerSeuilDepassement. Un dossier sur deux est suspendu quarante
-- minutes dans l'attente d'une pièce. Un sur quinze reçoit une prestation qui dépasse le
-- seuil : le dossier attend le membre, qui accepte, ou refuse une fois sur deux, trois
-- heures plus tard. La clôture tombe à la fin prévue du rendez-vous, ou après le dernier
-- événement. Les dix rendez-vous honorés les plus récents gardent leur dossier ouvert
-- (planifié, en cours, suspendu ou en attente du membre), huit dossiers sont annulés après
-- le diagnostic.
--
-- Choix des pièces ajoutées : pièces de catégorie P_ (pièces d'atelier, ni accessoires ni
-- produits d'entretien), dans un ordre tiré du rang, la première qui tient dans la marge
-- restante. Le nombre de lignes dépend donc des prix du catalogue de la graine, fixes, et
-- reste le même à chaque lancement.
--
-- AUD-255 : l'intervention terminée de V900 portait un devis de 180,00 pour des lignes de
-- 192,40. Le filtre à huile n'était pas au rendez-vous : il devient la pièce ajoutée en
-- cours de travail, acceptée sous le seuil, et le devis reste celui du rendez-vous.
--
-- Numéros : par année au garage, dans l'ordre de création, par compteur_intervention.

DO $$
DECLARE
    v_zone    CONSTANT text := 'Europe/Brussels';
    v_marque  CONSTANT text := 'demo-v924';
    c_depassements CONSTANT text[] := ARRAY['DISQUES_PLAQUETTES_AV', 'REMPLACEMENT_BATTERIE', 'GEOMETRIE',
        'LIQUIDE_REFROIDISSEMENT', 'DISQUES_PLAQUETTES_AR'];
    c_diagnostics CONSTANT text[] := ARRAY[
        'Usure normale pour le kilométrage, rien d''autre à signaler.',
        'Plaquettes arrière à surveiller, environ 3 mm restants.',
        'Fuite légère au carter, à contrôler à la prochaine vidange.',
        'Pneus avant usés sur le bord intérieur, géométrie conseillée.'];
    c_annulation CONSTANT text :=
        'Réparation refusée par le client après diagnostic, véhicule rendu en l''état.';

    v_admin    bigint;
    r          RECORD;
    v_inter    bigint;
    v_langue   text;
    v_statut   text;
    v_cree     timestamptz;
    v_demarre  timestamptz;
    v_t        timestamptz;
    v_fin      timestamptz;
    v_devis    numeric;
    v_seuil    numeric;
    v_total    numeric;
    v_piece    RECORD;
    v_service  RECORD;
    v_ligne    bigint;
    v_accord   boolean;
BEGIN
    SELECT id INTO STRICT v_admin FROM utilisateur WHERE email = 'admin@bielle-bleue.test';

    -- AUD-255.
    UPDATE ligne_intervention l
       SET ajoutee_en_cours = TRUE, accord_membre = TRUE, updated_by = v_marque
      FROM intervention i
     WHERE i.id = l.intervention_id AND i.statut = 'TERMINEE' AND i.rdv_id IS NOT NULL AND i.created_by = 'demo'
       AND l.piece_id IS NOT NULL AND NOT l.ajoutee_en_cours;

    CREATE TEMP TABLE graine_v924 (rdv bigint, inter bigint, rang int, statut text, cree timestamptz)
        ON COMMIT DROP;

    FOR r IN
        SELECT d.id AS rdv, d.debut, d.fin, d.vehicule_id, d.membre_id, u.langue,
               (SELECT count(*) FROM rdv x WHERE x.created_by = 'demo-v923' AND x.debut >= d.debut
                   AND x.debut < now())::int AS rang,
               v.kilometrage
          FROM rdv d
          JOIN utilisateur u ON u.id = d.membre_id
          JOIN vehicule v ON v.id = d.vehicule_id
         WHERE d.created_by = 'demo-v923' AND d.statut = 'HONORE'
         ORDER BY d.debut
    LOOP
        v_langue := CASE WHEN r.langue = 'nl' THEN 'nl' ELSE 'fr' END;
        v_statut := CASE
                        WHEN r.rang <= 12 THEN CASE r.rang % 5 WHEN 0 THEN 'PLANIFIEE' WHEN 2 THEN 'SUSPENDUE'
                                                               WHEN 4 THEN 'ATTENTE_VALIDATION_MEMBRE' ELSE 'EN_COURS' END
                        WHEN r.rang % 50 = 26 THEN 'ANNULEE'
                        ELSE 'TERMINEE'
                    END;
        v_cree    := r.debut + interval '5 minutes';
        v_demarre := r.debut + interval '15 minutes';

        INSERT INTO intervention (reference, numero, rdv_id, vehicule_id, statut, diagnostic, montant_devis_htva,
                                  debut_reel, kilometrage_releve, version, commentaire_admin, langue_document,
                                  created_at, updated_at, created_by, updated_by)
        VALUES (md5(v_marque || '-intervention-' || r.rdv)::uuid, 'INT-EN-COURS-' || r.rdv, r.rdv, r.vehicule_id,
                'PLANIFIEE',
                CASE WHEN r.rang % 9 = 0 THEN c_diagnostics[1 + (r.rang / 9) % 4] END,
                0,
                CASE WHEN v_statut <> 'PLANIFIEE' THEN v_demarre END,
                greatest(1000, coalesce(r.kilometrage, 60000)
                               - (EXTRACT(EPOCH FROM now() - r.debut) / 86400)::int * (25 + r.rang % 20)),
                0,
                CASE WHEN v_statut = 'ANNULEE' THEN c_annulation END,
                v_langue, v_cree, v_cree, v_marque, v_marque)
        RETURNING id INTO v_inter;

        -- Lignes du rendez-vous, prix figés à la réservation.
        INSERT INTO ligne_intervention (intervention_id, service_id, libelle_fige, quantite, prix_unitaire_htva,
                                        taux_tva, ajoutee_en_cours, accord_membre, unite, pieces_client,
                                        created_at, updated_at, created_by, updated_by)
        SELECT v_inter, s.id, CASE WHEN v_langue = 'nl' THEN coalesce(s.libelle_nl, s.libelle) ELSE s.libelle END,
               rs.quantite, rs.prix_unitaire_htva, rs.taux_tva, FALSE, NULL, s.unite, rs.pieces_client,
               v_cree, v_cree, v_marque, v_marque
          FROM rdv_service rs JOIN service s ON s.id = rs.service_id
         WHERE rs.rdv_id = r.rdv
         ORDER BY rs.id;

        SELECT sum(round(prix_unitaire_htva * quantite, 2)) INTO v_devis
          FROM ligne_intervention WHERE intervention_id = v_inter;
        UPDATE intervention SET montant_devis_htva = v_devis WHERE id = v_inter;
        v_seuil := round(v_devis * 1.1, 2);
        v_total := v_devis;

        INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage, auteur_id,
                                                    motif, created_at, updated_at, created_by, updated_by)
        VALUES (v_inter, NULL, 'PLANIFIEE', v_cree, v_admin, NULL, v_cree, v_cree, v_marque, v_marque);
        v_t := v_cree;

        IF v_statut <> 'PLANIFIEE' THEN
            v_t := v_demarre;
            INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage,
                                                        auteur_id, created_at, updated_at, created_by, updated_by)
            VALUES (v_inter, 'PLANIFIEE', 'EN_COURS', v_t, v_admin, v_t, v_t, v_marque, v_marque);
        END IF;

        IF v_statut NOT IN ('PLANIFIEE', 'ANNULEE') THEN
            -- Pièces ajoutées sous le seuil.
            FOR k IN 1..(2 + r.rang % 3) LOOP
                SELECT p.id, p.libelle, p.libelle_nl, p.prix_htva, p.taux_tva INTO v_piece
                  FROM piece p JOIN categorie c ON c.id = p.categorie_id
                 WHERE p.actif AND p.deleted_at IS NULL AND c.code LIKE 'P\_%'
                   AND v_total + p.prix_htva <= v_seuil
                   AND NOT EXISTS (SELECT 1 FROM ligne_intervention l WHERE l.intervention_id = v_inter
                                      AND l.piece_id = p.id)
                 ORDER BY (p.id * 7 + r.rang * 13 + k) % 101, p.id
                 LIMIT 1;
                EXIT WHEN NOT FOUND;
                v_t := v_demarre + make_interval(mins => 20 * k);
                INSERT INTO ligne_intervention (intervention_id, piece_id, libelle_fige, quantite, prix_unitaire_htva,
                                                taux_tva, ajoutee_en_cours, accord_membre, unite,
                                                created_at, updated_at, created_by, updated_by)
                VALUES (v_inter, v_piece.id,
                        CASE WHEN v_langue = 'nl' THEN coalesce(v_piece.libelle_nl, v_piece.libelle) ELSE v_piece.libelle END,
                        1, v_piece.prix_htva, v_piece.taux_tva, TRUE, TRUE, 'PIECE', v_t, v_t, v_marque, v_marque);
                v_total := v_total + v_piece.prix_htva;
            END LOOP;

            -- Attente d'une pièce.
            IF r.rang % 2 = 0 OR v_statut = 'SUSPENDUE' THEN
                v_t := v_demarre + interval '70 minutes';
                INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage,
                                                            auteur_id, created_at, updated_at, created_by, updated_by)
                VALUES (v_inter, 'EN_COURS', 'SUSPENDUE', v_t, v_admin, v_t, v_t, v_marque, v_marque);
                IF v_statut <> 'SUSPENDUE' THEN
                    v_t := v_demarre + interval '110 minutes';
                    INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres,
                                                                horodatage, auteur_id, created_at, updated_at,
                                                                created_by, updated_by)
                    VALUES (v_inter, 'SUSPENDUE', 'EN_COURS', v_t, v_admin, v_t, v_t, v_marque, v_marque);
                END IF;
            END IF;

            -- Dépassement de devis (RM-15), soumis au membre.
            IF v_statut = 'ATTENTE_VALIDATION_MEMBRE' OR (v_statut = 'TERMINEE' AND r.rang % 15 = 0) THEN
                SELECT s.* INTO v_service FROM service s
                 WHERE s.code = c_depassements[1 + (r.rang / 15) % 5]
                   AND NOT EXISTS (SELECT 1 FROM ligne_intervention l WHERE l.intervention_id = v_inter
                                      AND l.service_id = s.id);
                IF NOT FOUND THEN
                    SELECT s.* INTO STRICT v_service FROM service s WHERE s.code = 'GEOMETRIE';
                END IF;
                v_t := v_demarre + interval '130 minutes';
                v_accord := CASE WHEN v_statut = 'ATTENTE_VALIDATION_MEMBRE' THEN NULL ELSE r.rang % 30 <> 0 END;
                INSERT INTO ligne_intervention (intervention_id, service_id, libelle_fige, quantite, prix_unitaire_htva,
                                                taux_tva, ajoutee_en_cours, accord_membre, unite, pieces_client,
                                                created_at, updated_at, created_by, updated_by)
                VALUES (v_inter, v_service.id,
                        CASE WHEN v_langue = 'nl' THEN coalesce(v_service.libelle_nl, v_service.libelle)
                             ELSE v_service.libelle END,
                        1, v_service.prix_htva, v_service.taux_tva, TRUE, v_accord, v_service.unite,
                        CASE WHEN v_service.prix_pose_seule_htva IS NOT NULL THEN FALSE END,
                        v_t, v_t, v_marque, v_marque);
                IF v_total + v_service.prix_htva <= v_seuil THEN
                    RAISE EXCEPTION 'dépassement sous le seuil pour le rendez-vous %', r.rdv;
                END IF;
                INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage,
                                                            auteur_id, created_at, updated_at, created_by, updated_by)
                VALUES (v_inter, 'EN_COURS', 'ATTENTE_VALIDATION_MEMBRE', v_t, v_admin, v_t, v_t, v_marque, v_marque);
                IF v_accord IS NOT NULL THEN
                    v_t := v_t + interval '3 hours';
                    INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres,
                                                                horodatage, auteur_id, created_at, updated_at,
                                                                created_by, updated_by)
                    VALUES (v_inter, 'ATTENTE_VALIDATION_MEMBRE', 'EN_COURS', v_t, r.membre_id, v_t, v_t,
                            v_marque, v_marque);
                    UPDATE ligne_intervention SET updated_at = v_t
                     WHERE intervention_id = v_inter AND service_id = v_service.id AND ajoutee_en_cours;
                END IF;
            END IF;
        END IF;

        IF v_statut IN ('TERMINEE', 'ANNULEE') THEN
            v_fin := CASE WHEN v_statut = 'ANNULEE' THEN v_demarre + interval '30 minutes'
                          ELSE greatest(r.fin - interval '10 minutes', v_t + interval '30 minutes') END;
            INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage,
                                                        auteur_id, created_at, updated_at, created_by, updated_by)
            VALUES (v_inter, 'EN_COURS', v_statut, v_fin, v_admin, v_fin, v_fin, v_marque, v_marque);
            v_t := v_fin;
        END IF;

        UPDATE intervention
           SET statut = v_statut,
               fin_reelle = CASE WHEN v_statut = 'TERMINEE' THEN v_fin END,
               version = (SELECT count(*) - 1 FROM historique_statut_intervention h WHERE h.intervention_id = v_inter),
               updated_at = v_t
         WHERE id = v_inter;

        INSERT INTO graine_v924 VALUES (r.rdv, v_inter, r.rang, v_statut, v_cree);
    END LOOP;

    -- Pièces incluses : composition copiée sur chaque forfait dont le garage fournit les
    -- pièces (LigneIntervention.copierLaComposition), au journal comme COPIE.
    INSERT INTO piece_incluse (ligne_intervention_id, piece_id, quantite, created_at, updated_at, created_by, updated_by)
    SELECT l.id, cp.piece_id, cp.quantite * l.quantite::int, l.created_at, l.created_at, v_marque, v_marque
      FROM ligne_intervention l
      JOIN composition_prestation cp ON cp.service_id = l.service_id
     WHERE l.created_by = v_marque AND l.unite = 'FORFAIT' AND l.pieces_client IS NOT TRUE
     ORDER BY l.id, cp.piece_id;

    INSERT INTO historique_piece_incluse (intervention_id, ligne_intervention_id, piece_id, evenement, quantite_avant,
                                          quantite_apres, horodatage, auteur_id, created_at, updated_at,
                                          created_by, updated_by)
    SELECT l.intervention_id, l.id, pi.piece_id, 'COPIE', NULL, pi.quantite, l.created_at, v_admin,
           l.created_at, l.created_at, v_marque, v_marque
      FROM piece_incluse pi JOIN ligne_intervention l ON l.id = pi.ligne_intervention_id
     WHERE pi.created_by = v_marque
     ORDER BY pi.id;

    -- Numéros, dans l'ordre de création, à la suite du compteur de chaque année.
    UPDATE intervention i
       SET numero = n.numero
      FROM (SELECT g.inter,
                   'INT-' || g.exercice || '-' || lpad((coalesce(c.dernier_numero, 0)
                       + row_number() OVER (PARTITION BY g.exercice ORDER BY g.cree, g.inter))::text, 4, '0') AS numero
              FROM (SELECT x.*, EXTRACT(YEAR FROM x.cree AT TIME ZONE v_zone)::smallint AS exercice
                      FROM graine_v924 x) g
              LEFT JOIN compteur_intervention c ON c.exercice = g.exercice) n
     WHERE i.id = n.inter;

    INSERT INTO compteur_intervention (exercice, dernier_numero)
    SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM intervention WHERE created_by = v_marque GROUP BY 1
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_intervention.dernier_numero, excluded.dernier_numero);
END $$;
