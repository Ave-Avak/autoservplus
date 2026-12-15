-- Agenda de démonstration : 400 rendez-vous passés, 50 à venir, 15 indisponibilités.
--
-- Pourquoi : six rendez-vous ne remplissaient ni le planning de la semaine, ni les listes
-- filtrées par statut, ni les statistiques. Le constat de la défense demande 450
-- rendez-vous, dont 50 à venir, avec des jours fériés évités et aucun chevauchement par
-- poste.
--
-- Grille : chaque jour ouvré (lundi à vendredi, hors jours fériés légaux belges) porte six
-- places, une par poste le matin à 8 h et une l'après-midi à 13 h, heure de Bruxelles.
-- Une demi-journée dure quatre heures au moins (le vendredi ferme à 17 h) et la durée d'un
-- rendez-vous ne passe jamais 240 minutes, deux prestations de 120 minutes au plus : un
-- rendez-vous tient donc dans sa demi-journée, et deux rendez-vous ne se chevauchent pas
-- sur un poste. Le samedi n'est pas utilisé.
--
-- Nombre fixe : le n-ième rendez-vous passé occupe la place 6 + 4,2 (n - 1) en remontant
-- depuis hier, poussée à la suivante si une indisponibilité la prend. Le compte ne dépend
-- donc ni du jour du lancement ni du nombre de jours fériés, seul le calendrier se décale.
-- Les rendez-vous à venir occupent de même les places à partir du deuxième jour ouvré,
-- au-delà du délai minimal de 24 h et en deçà de l'horizon de 60 jours, et sautent les
-- demi-journées déjà prises par un rendez-vous actif de V900.
--
-- Jours fériés : graine_v923_ferie() refait le calcul de JoursFeries (sept dates fixes,
-- Pâques par l'algorithme de Meeus, Jones et Butcher). Elle est retirée en fin de
-- migration, le schéma n'en garde rien.
--
-- Membres : un rendez-vous revient à un membre de V921 confirmé, inscrit et dont le
-- véhicule est déclaré avant la réservation, ni suspendu à la réservation ni au
-- rendez-vous. Les comptes anonymisés reçoivent ensuite deux rendez-vous honorés chacun. Statuts passés : honoré, annulé par le membre, absent, refusé par le
-- garage, expiré sans réponse. À venir : confirmés, un sur trois encore en attente dans
-- son délai de réponse. Mode de confirmation manuel (parametre_atelier) : chaque demande
-- porte son échéance de réponse, 24 h après la réservation.
--
-- Numéros : par année au garage et dans l'ordre des réservations, par compteur_rdv comme
-- CompteurAnnuel. Ceux de V900, pris avant, sont remis dans l'ordre par V990.

CREATE FUNCTION graine_v923_ferie(p_jour date) RETURNS boolean
    LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    a int := EXTRACT(YEAR FROM p_jour)::int;
    b int; c int; d int; e int; f int; g int; h int; i int; k int; l int; m int; mois int; jour int;
    v_paques date;
BEGIN
    IF to_char(p_jour, 'MM-DD') IN ('01-01', '05-01', '07-21', '08-15', '11-01', '11-11', '12-25') THEN
        RETURN TRUE;
    END IF;
    b := a / 100; c := a % 100; d := b / 4; e := b % 4; f := (b + 8) / 25; g := (b - f + 1) / 3;
    h := (19 * (a % 19) + b - d - g + 15) % 30; i := c / 4; k := c % 4;
    l := (32 + 2 * e + 2 * i - h - k) % 7; m := ((a % 19) + 11 * h + 22 * l) / 451;
    mois := (h + l - 7 * m + 114) / 31; jour := (h + l - 7 * m + 114) % 31 + 1;
    v_paques := make_date(a, mois, jour);
    RETURN p_jour IN (v_paques + 1, v_paques + 39, v_paques + 50);
END $$;

DO $$
DECLARE
    v_zone       CONSTANT text        := 'Europe/Brussels';
    v_maintenant CONSTANT timestamptz := now();
    v_aujourdhui CONSTANT date        := (v_maintenant AT TIME ZONE v_zone)::date;
    v_marque     CONSTANT text        := 'demo-v923';

    -- Prestations réservées, les plus demandées plusieurs fois. Aucune à l'heure, aucune
    -- de plus de 120 minutes.
    c_codes CONSTANT text[] := ARRAY['VIDANGE_STD', 'REVISION_ANNUELLE', 'VIDANGE_STD', 'PLAQUETTES_AV',
        'CHANGEMENT_ROUES', 'REVISION_COMPLETE', 'VIDANGE_STD', 'DIAG_ELEC', 'PLAQUETTES_AR',
        'RECHARGE_CLIM', 'REVISION_ANNUELLE', 'MONTAGE_PNEU', 'PREPARATION_CT', 'FILTRE_AIR',
        'DISQUES_PLAQUETTES_AV', 'CHANGEMENT_ROUES', 'CONTROLE_BATTERIE', 'GEOMETRIE', 'VIDANGE_STD',
        'REMPLACEMENT_BATTERIE', 'AMPOULES_PHARES', 'PERMUTATION_PNEUS', 'FILTRE_HABITACLE',
        'CREVAISON', 'BOUGIES', 'PURGE_FREIN', 'LIQUIDE_REFROIDISSEMENT', 'DESINFECTION_CLIM',
        'RETOUCHE_PEINTURE', 'DISQUES_PLAQUETTES_AR', 'CONTROLE_FREINAGE', 'BALAIS_ESSUIE_GLACE',
        'RENOVATION_OPTIQUES'];
    c_commentaires CONSTANT text[] := ARRAY[
        'Bruit au freinage depuis une semaine.',
        'Je dépose la voiture la veille au soir si possible.',
        'Voyant moteur allumé par intermittence.',
        'Merci de vérifier aussi la pression des pneus.',
        'Je reste sur place pendant l''intervention.',
        'Pneus d''hiver dans le coffre.'];
    c_refus CONSTANT text[] := ARRAY[
        'Pièce en rupture chez le fournisseur ce jour-là, merci de choisir une autre date.',
        'Le pont est réservé à un travail plus long, un autre créneau vous est proposé par message.',
        'Prestation non réalisable sur ce modèle, contactez le garage pour un devis.'];

    v_passes   date[];
    v_futurs   date[];
    v_postes   bigint[];
    v_pos      int;
    v_dernier  int;
    v_jour     date;
    v_poste    bigint;
    v_debut    timestamptz;
    v_fin      timestamptz;
    v_reserve  timestamptz;
    v_statut   text;
    v_duree    int;
    v_s1       bigint;
    v_s2       bigint;
    v_membre   bigint;
    v_vehicule bigint;
    v_n        int;
    v_actifs   bigint[];
    v_anonyme  RECORD;
BEGIN
    SELECT array_agg(id ORDER BY ordre) INTO v_postes FROM poste_atelier WHERE actif AND deleted_at IS NULL;

    SELECT array_agg(v_aujourdhui - k ORDER BY k) INTO v_passes
      FROM generate_series(1, 480) AS k
     WHERE EXTRACT(ISODOW FROM v_aujourdhui - k) <= 5 AND NOT graine_v923_ferie(v_aujourdhui - k);
    SELECT array_agg(v_aujourdhui + k ORDER BY k) INTO v_futurs
      FROM generate_series(1, 40) AS k
     WHERE EXTRACT(ISODOW FROM v_aujourdhui + k) <= 5 AND NOT graine_v923_ferie(v_aujourdhui + k);

    -- Indisponibilités. Place p : jour p / 6 de la liste, poste 1 + p % 3, matin si p % 6 < 3.
    CREATE TEMP TABLE graine_v923_indispo (jour date, poste bigint, demi int, motif text) ON COMMIT DROP;
    INSERT INTO graine_v923_indispo
    SELECT v_passes[j], NULL, NULL, m
      FROM (VALUES (37, 'Formation de l''équipe chez le fournisseur de diagnostic.'),
                   (121, 'Inventaire annuel du stock.'),
                   (205, 'Travaux électriques dans l''atelier.')) AS t(j, m);
    INSERT INTO graine_v923_indispo
    SELECT v_passes[15 + 25 * k], v_postes[1 + k % 3], k % 2,
           CASE 1 + k % 3 WHEN 3 THEN 'Mise à jour et étalonnage de la valise de diagnostic.'
                          ELSE 'Contrôle périodique du pont élévateur.' END
      FROM generate_series(1, 10) AS k;
    INSERT INTO graine_v923_indispo
    VALUES (v_futurs[4], v_postes[3], 0, 'Mise à jour et étalonnage de la valise de diagnostic.'),
           (v_futurs[11], v_postes[3], 1, 'Remplacement de l''analyseur de gaz d''échappement.');

    INSERT INTO indisponibilite (reference, poste_id, debut, fin, motif, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-indisponibilite-' || row_number() OVER (ORDER BY jour, poste NULLS FIRST))::uuid,
           poste,
           CASE WHEN demi IS NULL THEN jour::timestamp
                WHEN demi = 0 THEN jour + time '08:00' ELSE jour + time '13:00' END AT TIME ZONE v_zone,
           CASE WHEN demi IS NULL THEN (jour + 1)::timestamp
                WHEN demi = 0 THEN jour + time '12:00' ELSE jour + time '18:00' END AT TIME ZONE v_zone,
           motif,
           (jour - 14)::timestamp AT TIME ZONE v_zone, (jour - 14)::timestamp AT TIME ZONE v_zone,
           v_marque, v_marque
      FROM graine_v923_indispo;

    CREATE TEMP TABLE graine_v923_rdv (
        rang int, membre bigint, vehicule bigint, poste bigint, debut timestamptz, fin timestamptz,
        reserve timestamptz, statut text, s1 bigint, s2 bigint, avenir boolean) ON COMMIT DROP;

    -- Rendez-vous passés, du plus récent au plus ancien.
    v_dernier := -1;
    FOR n IN 1..400 LOOP
        v_pos := greatest(6 + floor((n - 1) * 4.2)::int, v_dernier + 1);
        LOOP
            v_jour  := v_passes[1 + v_pos / 6];
            v_poste := v_postes[1 + v_pos % 3];
            EXIT WHEN NOT EXISTS (SELECT 1 FROM graine_v923_indispo x WHERE x.jour = v_jour
                                     AND (x.poste IS NULL OR (x.poste = v_poste AND x.demi = (v_pos % 6) / 3)));
            v_pos := v_pos + 1;
        END LOOP;
        v_dernier := v_pos;
        v_debut := (v_jour + CASE WHEN (v_pos % 6) / 3 = 0 THEN time '08:00' ELSE time '13:00' END) AT TIME ZONE v_zone;
        v_reserve := v_debut - make_interval(days => 3 + n % 11) + make_interval(hours => 4 + n % 7);
        -- 86 % honorés, 4 % refusés, 4 % absents, 4 % annulés, 2 % expirés.
        v_statut := CASE n % 25 WHEN 0 THEN 'REFUSE' WHEN 5 THEN 'ABSENT' WHEN 13 THEN 'ANNULE'
                                ELSE CASE WHEN n % 50 = 21 THEN 'EXPIRE' ELSE 'HONORE' END END;

        SELECT u.id, v.id INTO v_membre, v_vehicule
          FROM (SELECT u.id, row_number() OVER (ORDER BY u.created_at) AS ordre, count(*) OVER () AS total
                  FROM utilisateur u
                 WHERE u.created_by = 'demo-v921' AND u.email_verifie_le IS NOT NULL
                   AND u.anonymise_le IS NULL
                   AND EXISTS (SELECT 1 FROM vehicule v WHERE v.membre_id = u.id
                                  AND v.created_at < v_reserve - interval '1 day'
                                  AND coalesce(v.deleted_at, 'infinity') > v_debut)
                   AND NOT EXISTS (
                       SELECT 1 FROM historique_statut_utilisateur s
                        WHERE s.utilisateur_id = u.id AND s.statut_apres = 'SUSPENDU'
                          AND s.horodatage <= v_debut + interval '1 day'
                          AND coalesce((SELECT min(a.horodatage) FROM historique_statut_utilisateur a
                                         WHERE a.utilisateur_id = u.id AND a.statut_avant = 'SUSPENDU'
                                           AND a.horodatage > s.horodatage), 'infinity') > v_reserve)) u
          JOIN LATERAL (SELECT v.id FROM vehicule v
                         WHERE v.membre_id = u.id AND v.created_at < v_reserve - interval '1 day'
                           AND coalesce(v.deleted_at, 'infinity') > v_debut
                         ORDER BY v.id LIMIT 1 OFFSET 0) v ON TRUE
         WHERE u.ordre = 1 + (n * 13) % u.total;
        IF v_membre IS NULL THEN
            RAISE EXCEPTION 'rendez-vous % sans membre éligible le %', n, v_debut;
        END IF;

        SELECT id, duree_minutes INTO STRICT v_s1, v_duree FROM service WHERE code = c_codes[1 + (n * 7) % 33];
        v_s2 := NULL;
        IF n % 3 = 0 THEN
            SELECT id INTO STRICT v_s2 FROM service WHERE code = c_codes[1 + (n * 11 + 5) % 33];
            IF v_s2 = v_s1 THEN
                SELECT id INTO STRICT v_s2 FROM service WHERE code = c_codes[1 + (n * 11 + 6) % 33];
            END IF;
            v_duree := v_duree + (SELECT duree_minutes FROM service WHERE id = v_s2);
        END IF;
        v_fin := v_debut + make_interval(mins => ((v_duree + 29) / 30) * 30);

        INSERT INTO graine_v923_rdv VALUES (n, v_membre, v_vehicule, v_poste, v_debut, v_fin, v_reserve, v_statut,
                                            v_s1, v_s2, FALSE);
        v_membre := NULL;
    END LOOP;

    -- Comptes anonymisés : deux rendez-vous honorés chacun, les plus récents de leur
    -- période d'activité, pris parmi les rangs dont le dossier se clôt sans dépassement.
    -- Leur part est fixée par règle : le nombre de leurs notifications, effacées à
    -- l'anonymisation, ne dépend pas du calendrier.
    FOR v_anonyme IN
        SELECT u.id, u.anonymise_le, v.id AS vehicule, v.created_at AS declare_le
          FROM utilisateur u JOIN vehicule v ON v.membre_id = u.id
         WHERE u.created_by = 'demo-v921' AND u.anonymise_le IS NOT NULL
         ORDER BY u.created_at
    LOOP
        UPDATE graine_v923_rdv g
           SET membre = v_anonyme.id, vehicule = v_anonyme.vehicule
         WHERE g.rang IN (
               SELECT x.rang FROM graine_v923_rdv x
                WHERE x.statut = 'HONORE' AND x.rang > 12 AND x.rang % 50 <> 26 AND x.rang % 15 <> 0
                  AND x.debut + interval '10 days' < v_anonyme.anonymise_le
                  AND x.reserve - interval '1 day' > v_anonyme.declare_le
                  AND NOT EXISTS (
                      SELECT 1 FROM historique_statut_utilisateur s
                       WHERE s.utilisateur_id = v_anonyme.id AND s.statut_apres = 'SUSPENDU'
                         AND s.horodatage <= x.debut + interval '1 day'
                         AND coalesce((SELECT min(a.horodatage) FROM historique_statut_utilisateur a
                                        WHERE a.utilisateur_id = v_anonyme.id AND a.statut_avant = 'SUSPENDU'
                                          AND a.horodatage > s.horodatage), 'infinity') > x.reserve)
                  AND x.membre NOT IN (SELECT id FROM utilisateur WHERE anonymise_le IS NOT NULL)
                ORDER BY x.debut DESC
                LIMIT 2);
        IF (SELECT count(*) FROM graine_v923_rdv WHERE membre = v_anonyme.id) <> 2 THEN
            RAISE EXCEPTION 'compte anonymisé % sans ses deux rendez-vous', v_anonyme.id;
        END IF;
    END LOOP;

    -- Rendez-vous à venir : membres actifs aujourd'hui, chacun une fois au plus.
    SELECT array_agg(u.id ORDER BY u.created_at) INTO v_actifs
      FROM utilisateur u WHERE u.created_by = 'demo-v921' AND u.statut = 'ACTIF';
    v_n := array_length(v_actifs, 1);
    v_dernier := 5;
    FOR n IN 1..50 LOOP
        v_pos := greatest(6 + floor((n - 1) * 1.6)::int, v_dernier + 1);
        LOOP
            v_jour  := v_futurs[1 + v_pos / 6];
            v_poste := v_postes[1 + v_pos % 3];
            v_debut := (v_jour + CASE WHEN (v_pos % 6) / 3 = 0 THEN time '08:00' ELSE time '13:00' END) AT TIME ZONE v_zone;
            EXIT WHEN NOT EXISTS (SELECT 1 FROM graine_v923_indispo x WHERE x.jour = v_jour
                                     AND (x.poste IS NULL OR (x.poste = v_poste AND x.demi = (v_pos % 6) / 3)))
                  AND NOT EXISTS (SELECT 1 FROM rdv r WHERE r.poste_id = v_poste AND r.deleted_at IS NULL
                                     AND r.statut IN ('EN_ATTENTE', 'CONFIRME')
                                     AND tstzrange(r.debut, r.fin) && tstzrange(v_debut, v_debut + interval '4 hours'));
            v_pos := v_pos + 1;
        END LOOP;
        v_dernier := v_pos;
        v_membre := v_actifs[1 + (n * 37) % v_n];
        SELECT id INTO STRICT v_vehicule FROM vehicule
         WHERE membre_id = v_membre AND deleted_at IS NULL ORDER BY id LIMIT 1;
        v_statut := CASE WHEN n % 3 = 0 THEN 'EN_ATTENTE' ELSE 'CONFIRME' END;
        v_reserve := CASE WHEN v_statut = 'EN_ATTENTE' THEN v_maintenant - make_interval(hours => 1 + n % 20)
                          ELSE v_maintenant - make_interval(days => 2 + n % 6, hours => n % 9) END;

        SELECT id, duree_minutes INTO STRICT v_s1, v_duree FROM service WHERE code = c_codes[1 + (n * 5 + 2) % 33];
        v_s2 := NULL;
        IF n % 3 = 0 THEN
            SELECT id INTO STRICT v_s2 FROM service WHERE code = c_codes[1 + (n * 3 + 1) % 33];
            IF v_s2 = v_s1 THEN
                SELECT id INTO STRICT v_s2 FROM service WHERE code = c_codes[1 + (n * 3 + 2) % 33];
            END IF;
            v_duree := v_duree + (SELECT duree_minutes FROM service WHERE id = v_s2);
        END IF;
        v_fin := v_debut + make_interval(mins => ((v_duree + 29) / 30) * 30);

        INSERT INTO graine_v923_rdv VALUES (1000 + n, v_membre, v_vehicule, v_poste, v_debut, v_fin, v_reserve,
                                            v_statut, v_s1, v_s2, TRUE);
    END LOOP;

    -- Écriture dans l'ordre des réservations, numéro par année au garage.
    INSERT INTO rdv (reference, numero, membre_id, vehicule_id, statut, commentaire, motif_refus, date_annulation,
                     version, debut, fin, poste_id, rappel_envoye_le, echeance_reponse, en_attente_depuis,
                     created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-rdv-' || g.rang)::uuid,
           'RDV-' || g.exercice || '-' || lpad((coalesce(c.dernier_numero, 0)
                     + row_number() OVER (PARTITION BY g.exercice ORDER BY g.reserve, g.rang))::text, 4, '0'),
           g.membre, g.vehicule, g.statut,
           CASE WHEN g.rang % 6 = 0 THEN c_commentaires[1 + (g.rang / 6) % 6] END,
           CASE WHEN g.statut = 'REFUSE' THEN c_refus[1 + g.rang % 3] END,
           CASE WHEN g.statut = 'ANNULE' THEN g.reserve + (g.debut - g.reserve) * 0.6 END,
           CASE g.statut WHEN 'HONORE' THEN 2 WHEN 'ABSENT' THEN 2 WHEN 'ANNULE' THEN 2
                         WHEN 'CONFIRME' THEN 1 WHEN 'REFUSE' THEN 1 WHEN 'EXPIRE' THEN 1 ELSE 0 END,
           g.debut, g.fin, g.poste,
           CASE WHEN g.statut IN ('HONORE', 'ABSENT') THEN g.debut - interval '24 hours' END,
           g.reserve + interval '24 hours', g.reserve,
           g.reserve,
           CASE g.statut
               WHEN 'HONORE'   THEN g.debut + interval '5 minutes'
               WHEN 'ABSENT'   THEN g.debut + interval '30 minutes'
               WHEN 'ANNULE'   THEN g.reserve + (g.debut - g.reserve) * 0.6
               WHEN 'REFUSE'   THEN g.reserve + make_interval(hours => 2 + g.rang % 5)
               WHEN 'EXPIRE'   THEN g.reserve + interval '24 hours'
               WHEN 'CONFIRME' THEN g.reserve + make_interval(hours => 2 + g.rang % 5)
               ELSE g.reserve
           END,
           v_marque, v_marque
      FROM (SELECT x.*, EXTRACT(YEAR FROM x.reserve AT TIME ZONE v_zone)::smallint AS exercice
              FROM graine_v923_rdv x) g
      LEFT JOIN compteur_rdv c ON c.exercice = g.exercice
     ORDER BY g.reserve, g.rang;

    INSERT INTO compteur_rdv (exercice, dernier_numero)
    SELECT substring(numero FROM 5 FOR 4)::smallint, max(substring(numero FROM 10)::int)
      FROM rdv WHERE created_by = v_marque GROUP BY 1
    ON CONFLICT (exercice) DO UPDATE SET dernier_numero = greatest(compteur_rdv.dernier_numero, excluded.dernier_numero);

    -- Prestations réservées, prix et taux figés à la réservation. Une prestation qui propose
    -- la pose seule porte le choix du membre : pièces apportées pour un rendez-vous sur cinq.
    INSERT INTO rdv_service (rdv_id, service_id, quantite, prix_unitaire_htva, taux_tva, pieces_client,
                             created_at, updated_at, created_by, updated_by)
    SELECT r.id, s.id, 1,
           CASE WHEN s.prix_pose_seule_htva IS NOT NULL AND g.rang % 5 = 0 THEN s.prix_pose_seule_htva
                ELSE s.prix_htva END,
           s.taux_tva,
           CASE WHEN s.prix_pose_seule_htva IS NOT NULL THEN g.rang % 5 = 0 END,
           g.reserve, g.reserve, v_marque, v_marque
      FROM graine_v923_rdv g
      JOIN rdv r ON r.reference = md5(v_marque || '-rdv-' || g.rang)::uuid
      JOIN service s ON s.id IN (g.s1, g.s2)
     ORDER BY g.reserve, g.rang, s.id;
END $$;

DROP FUNCTION graine_v923_ferie(date);
