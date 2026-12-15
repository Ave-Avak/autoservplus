-- =====================================================================================
-- Jeu de données de démonstration (seed data) : le créneau choisi perdu par le chemin qui
-- reste possible, une fermeture posée par le garage pendant le paiement.
--
-- Pourquoi : le cas d'incident de V994 (point 4) ne peut plus arriver. Sa cliente payait
-- 2 h 35 après sa commande, au-delà de la limite haute de 95 minutes (RM-21 précisée le
-- 6 décembre 2026), et un autre client prenait entre-temps le créneau qu'elle avait choisi,
-- alors que la retenue tient désormais tant que la commande attend son paiement.
--
-- Ce qu'elle fait, sans rien renuméroter, sur la commande de V994 :
--   1. La commande se place 25 minutes avant son paiement, qui ne change pas : la facture,
--      sa date et son numéro restent ceux de V994. Consentement, ligne et tentative de
--      paiement suivent la nouvelle heure.
--   2. Le créneau choisi passe un matin ouvrable sans rendez-vous, entre trois jours et la
--      fin de la période d'exécution, à 10 h, sur le premier poste actif.
--   3. Dix minutes après la commande, le garage ferme tout l'atelier ce matin-là, de 8 h à
--      12 h. Au paiement, le rendez-vous ne peut pas se poser : la retenue est rendue
--      (ECHOUEE), la prestation reste payée et à planifier, la cliente est prévenue
--      (notification de V994 et V995), le garage voit le badge « Créneau choisi perdu ».
--
-- Sous le seul profil demo, sur une base vierge (docs/deploiement.md), ou à la suite de V995.
-- =====================================================================================

CREATE FUNCTION pg_temp.v996_paques(annee int) RETURNS date LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    a int := annee % 19;
    b int := annee / 100;
    c int := annee % 100;
    d int := b / 4;
    e int := b % 4;
    f int := (b + 8) / 25;
    g int := (b - f + 1) / 3;
    h int := (19 * a + b - d - g + 15) % 30;
    i int := c / 4;
    k int := c % 4;
    l int := (32 + 2 * e + 2 * i - h - k) % 7;
    m int := (a + 11 * h + 22 * l) / 451;
BEGIN
    -- Algorithme grégorien anonyme, comme JoursFeries.paques.
    RETURN make_date(annee, (h + l - 7 * m + 114) / 31, ((h + l - 7 * m + 114) % 31) + 1);
END $$;

CREATE FUNCTION pg_temp.v996_ferie(jour date) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
    SELECT to_char(jour, 'MM-DD') IN ('01-01', '05-01', '07-21', '08-15', '11-01', '11-11', '12-25')
        OR jour IN (pg_temp.v996_paques(EXTRACT(YEAR FROM jour)::int) + 1,
                    pg_temp.v996_paques(EXTRACT(YEAR FROM jour)::int) + 39,
                    pg_temp.v996_paques(EXTRACT(YEAR FROM jour)::int) + 50)
$$;

DO $$
DECLARE
    v_marque   CONSTANT text := 'demo-v996';
    v_zone     CONSTANT text := 'Europe/Brussels';
    v_cmd      record;
    v_paye     timestamptz;
    v_commande timestamptz;
    v_jour     date;
    v_debut    timestamptz;
    v_fin      timestamptz;
    v_poste    bigint;
    v_pas      int;
    v_duree    int;
BEGIN
    SELECT c.id, c.date_paiement INTO STRICT v_cmd
      FROM commande c WHERE c.created_by = 'demo-v994';
    v_paye := v_cmd.date_paiement;
    v_commande := v_paye - interval '25 minutes';

    SELECT pas_minutes INTO STRICT v_pas FROM parametre_atelier;
    SELECT s.duree_minutes INTO STRICT v_duree
      FROM ligne_panier l JOIN service s ON s.id = l.service_id WHERE l.commande_id = v_cmd.id;
    v_duree := ((v_duree + v_pas - 1) / v_pas) * v_pas;
    SELECT id INTO STRICT v_poste FROM poste_atelier WHERE actif ORDER BY ordre, libelle LIMIT 1;

    -- Un matin ouvrable de la période d'exécution, ouvert à 10 h, sans rendez-vous ni
    -- fermeture : la fermeture du garage ne déplace personne d'autre.
    SELECT d::date INTO v_jour
      FROM generate_series((v_paye AT TIME ZONE v_zone)::date + 3,
                           (v_commande AT TIME ZONE v_zone)::date
                               + (SELECT delai_engagement_jours FROM parametre_atelier) - 1,
                           interval '1 day') AS d
     WHERE EXTRACT(ISODOW FROM d) BETWEEN 1 AND 5
       AND NOT pg_temp.v996_ferie(d::date)
       AND EXISTS (SELECT 1 FROM plage_ouverture p
                    WHERE p.actif AND p.deleted_at IS NULL AND p.jour_semaine = EXTRACT(ISODOW FROM d)
                      AND p.heure_debut <= time '10:00'
                      AND p.heure_fin >= time '10:00' + make_interval(mins => v_duree))
       AND NOT EXISTS (SELECT 1 FROM rdv r
                        WHERE r.deleted_at IS NULL AND r.statut IN ('EN_ATTENTE', 'CONFIRME')
                          AND r.debut < (d::date + time '12:00') AT TIME ZONE v_zone
                          AND r.fin > (d::date + time '08:00') AT TIME ZONE v_zone)
       AND NOT EXISTS (SELECT 1 FROM indisponibilite i
                        WHERE i.deleted_at IS NULL
                          AND i.debut < (d::date + time '12:00') AT TIME ZONE v_zone
                          AND i.fin > (d::date + time '08:00') AT TIME ZONE v_zone)
     ORDER BY d
     LIMIT 1;
    IF v_jour IS NULL THEN
        RAISE EXCEPTION 'aucun matin libre pour la fermeture posée pendant le paiement';
    END IF;
    v_debut := (v_jour + time '10:00') AT TIME ZONE v_zone;
    v_fin := v_debut + make_interval(mins => v_duree);

    UPDATE commande SET date_commande = v_commande, created_at = v_commande WHERE id = v_cmd.id;
    UPDATE ligne_panier
       SET creneau_choisi = v_debut, created_at = v_commande - interval '12 minutes', updated_at = v_commande
     WHERE commande_id = v_cmd.id;
    UPDATE consentement
       SET date_consentement = v_commande, created_at = v_commande, updated_at = v_commande
     WHERE commande_id = v_cmd.id;
    UPDATE paiement
       SET date_initiation = v_commande + interval '1 minute', created_at = v_commande + interval '1 minute'
     WHERE commande_id = v_cmd.id;
    UPDATE retenue_creneau
       SET poste_id = v_poste, debut = v_debut, fin = v_fin, expire_le = v_commande + interval '95 minutes',
           liberee_le = v_paye, motif_liberation = 'ECHOUEE', created_at = v_commande, updated_at = v_paye,
           updated_by = v_marque
     WHERE commande_id = v_cmd.id;

    INSERT INTO indisponibilite (reference, poste_id, debut, fin, motif, created_at, updated_at, created_by, updated_by)
    VALUES (md5(v_marque || '-indisponibilite')::uuid, NULL,
            (v_jour + time '08:00') AT TIME ZONE v_zone, (v_jour + time '12:00') AT TIME ZONE v_zone,
            'Coupure d''électricité annoncée par le gestionnaire du réseau.',
            v_commande + interval '10 minutes', v_commande + interval '10 minutes', v_marque, v_marque);
END $$;

DROP FUNCTION pg_temp.v996_ferie(date);
DROP FUNCTION pg_temp.v996_paques(int);
