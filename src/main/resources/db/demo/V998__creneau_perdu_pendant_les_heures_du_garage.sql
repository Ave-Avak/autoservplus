-- =====================================================================================
-- Jeu de données de démonstration (seed data) : la fermeture qui fait perdre son créneau à
-- la cliente (V996) est posée pendant les heures d'ouverture du garage.
--
-- Pourquoi : V996 la posait dix minutes après la commande, à l'heure que donnait V994, un
-- dimanche à 10:47 pour un déploiement le dimanche. Un geste du garage tombe dans une plage
-- d'ouverture, comme V994 le veut pour tout l'historique des dossiers.
--
-- Ce qu'elle fait :
--   1. La fermeture se pose au dernier moment d'ouverture, dix minutes au moins avant le
--      paiement. S'il tombe entre la commande et le paiement, rien d'autre ne bouge.
--   2. Sinon, la commande se place dix minutes avant la fermeture et le paiement quinze
--      minutes après, dans le délai de 30 minutes. La cliente peut payer en dehors des
--      heures du garage, un soir ou un dimanche, jamais la nuit. Tout ce que V994 et V996
--      dataient de la commande ou du paiement suit, et le dernier jour de la rétractation de
--      la notification est recalculé (V995).
--   3. Dans ce second cas, la commande et sa facture reprennent leur rang dans l'ordre des
--      dates de leur exercice, comme V990 l'a fait pour tout l'historique : celles qui les
--      suivent désormais avancent d'un numéro, la notification qui cite une commande la suit,
--      et les PDF se régénèrent.
--
-- Juste pour un déploiement à toute heure, la bascule du samedi après 13:00 comprise : la
-- fermeture tombe alors le samedi avant 13:00, et paiement et commande le suivent.
-- Sous le seul profil demo, sur une base vierge (docs/deploiement.md), ou à la suite de V997.
-- =====================================================================================

CREATE FUNCTION pg_temp.v998_ouvert(t timestamptz) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS (SELECT 1 FROM plage_ouverture p
                    WHERE p.actif AND p.deleted_at IS NULL
                      AND p.jour_semaine = EXTRACT(ISODOW FROM t AT TIME ZONE 'Europe/Brussels')
                      AND (t AT TIME ZONE 'Europe/Brussels')::time >= p.heure_debut
                      AND (t AT TIME ZONE 'Europe/Brussels')::time < p.heure_fin)
$$;

-- Dernier moment d'ouverture jusqu'à t, quelques minutes avant la fin de la plage.
CREATE FUNCTION pg_temp.v998_ouverture_precedente(t timestamptz, minutes int) RETURNS timestamptz
LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_jour date := (t AT TIME ZONE 'Europe/Brussels')::date;
    p      record;
    c      timestamptz;
BEGIN
    IF pg_temp.v998_ouvert(t) THEN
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

CREATE FUNCTION pg_temp.v998_paques(annee int) RETURNS date LANGUAGE plpgsql IMMUTABLE AS $$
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

-- Jour ouvrable de DelaiRetractation : ni samedi, ni dimanche, ni jour férié.
CREATE FUNCTION pg_temp.v998_ouvrable(jour date) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
    SELECT EXTRACT(ISODOW FROM jour) < 6
       AND to_char(jour, 'MM-DD') NOT IN ('01-01', '05-01', '07-21', '08-15', '11-01', '11-11', '12-25')
       AND jour NOT IN (pg_temp.v998_paques(EXTRACT(YEAR FROM jour)::int) + 1,
                        pg_temp.v998_paques(EXTRACT(YEAR FROM jour)::int) + 39,
                        pg_temp.v998_paques(EXTRACT(YEAR FROM jour)::int) + 50)
$$;

DO $$
DECLARE
    v_marque    CONSTANT text := 'demo-v998';
    v_zone      CONSTANT text := 'Europe/Brussels';
    v_cmd       record;
    v_fac       record;
    v_fermeture timestamptz;
    v_commande  timestamptz;
    v_paye      timestamptz;
    v_exercice  smallint;
    v_rang      int;
    v_dernier   date;
BEGIN
    SELECT c.id, c.reference, c.numero, c.date_commande, c.date_paiement INTO STRICT v_cmd
      FROM commande c WHERE c.created_by = 'demo-v994';
    SELECT f.id, f.exercice, f.sequence_annuelle INTO STRICT v_fac FROM facture f WHERE f.commande_id = v_cmd.id;

    v_fermeture := pg_temp.v998_ouverture_precedente(v_cmd.date_paiement - interval '10 minutes', 3);
    IF v_fermeture > v_cmd.date_commande THEN
        UPDATE indisponibilite SET created_at = v_fermeture, updated_at = v_fermeture, updated_by = v_marque
         WHERE reference = md5('demo-v996-indisponibilite')::uuid;
        RETURN;
    END IF;

    v_commande := v_fermeture - interval '10 minutes';
    v_paye := v_fermeture + interval '15 minutes';
    v_exercice := EXTRACT(YEAR FROM v_commande AT TIME ZONE v_zone)::smallint;
    IF v_exercice <> v_fac.exercice OR EXTRACT(YEAR FROM v_paye AT TIME ZONE v_zone) <> v_fac.exercice
       OR substring(v_cmd.numero FROM 5 FOR 4)::smallint <> v_exercice THEN
        -- Un recul par-dessus le 1er janvier demanderait de renuméroter deux exercices.
        RAISE EXCEPTION 'commande de V994 reculée hors de son exercice : déployer après le 2 janvier';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM ligne_panier l WHERE l.commande_id = v_cmd.id
                      AND (l.creneau_choisi AT TIME ZONE v_zone)::date
                          < (v_commande AT TIME ZONE v_zone)::date
                            + (SELECT delai_engagement_jours FROM parametre_atelier)) THEN
        RAISE EXCEPTION 'créneau choisi de V996 hors de la période d''exécution de la commande reculée';
    END IF;

    UPDATE commande SET date_commande = v_commande, created_at = v_commande, date_paiement = v_paye,
                        updated_at = v_paye, updated_by = v_marque
     WHERE id = v_cmd.id;
    UPDATE ligne_panier SET created_at = v_commande - interval '12 minutes', updated_at = v_commande
     WHERE commande_id = v_cmd.id;
    UPDATE consentement SET date_consentement = v_commande, created_at = v_commande, updated_at = v_commande
     WHERE commande_id = v_cmd.id;
    UPDATE paiement SET date_initiation = v_commande + interval '1 minute', created_at = v_commande + interval '1 minute',
                        date_finalisation = v_paye, updated_at = v_paye
     WHERE commande_id = v_cmd.id;
    UPDATE retenue_creneau SET created_at = v_commande, expire_le = v_commande + interval '95 minutes',
                               liberee_le = v_paye, updated_at = v_paye, updated_by = v_marque
     WHERE commande_id = v_cmd.id;
    UPDATE indisponibilite SET created_at = v_fermeture, updated_at = v_fermeture, updated_by = v_marque
     WHERE reference = md5('demo-v996-indisponibilite')::uuid;

    -- Le paiement reçu, puis le créneau perdu une minute plus tard. Le dernier jour de la
    -- rétractation suit la nouvelle date de la commande (DelaiRetractation.dernierJour).
    v_dernier := (v_commande AT TIME ZONE v_zone)::date + 14;
    WHILE NOT pg_temp.v998_ouvrable(v_dernier) LOOP
        v_dernier := v_dernier + 1;
    END LOOP;
    UPDATE notification
       SET date_envoi = v_paye + CASE WHEN type = 'COMMANDE_PAYEE' THEN interval '0' ELSE interval '1 minute' END,
           created_at = v_paye + CASE WHEN type = 'COMMANDE_PAYEE' THEN interval '0' ELSE interval '1 minute' END,
           updated_at = v_paye + CASE WHEN type = 'COMMANDE_PAYEE' THEN interval '0' ELSE interval '1 minute' END,
           valeur_3 = CASE WHEN type = 'CRENEAU_PRIS_AVEC_RETRACTATION' THEN to_char(v_dernier, 'YYYY-MM-DD')
                           ELSE valeur_3 END,
           updated_by = v_marque
     WHERE cible_reference = v_cmd.reference AND created_by = 'demo-v994';

    -- La commande reprend son rang parmi les commandes de l'exercice, dans l'ordre des dates.
    SELECT count(*) + 1 INTO v_rang FROM commande
     WHERE substring(numero FROM 5 FOR 4)::smallint = v_exercice AND id <> v_cmd.id AND date_commande <= v_commande;
    IF v_rang < substring(v_cmd.numero FROM 10)::int THEN
        CREATE TEMP TABLE graine_v998 ON COMMIT DROP AS
        SELECT c.id, c.numero AS ancien,
               'CMD-' || v_exercice || '-' || lpad((v_rang + CASE WHEN c.id = v_cmd.id THEN 0
                    ELSE row_number() OVER (ORDER BY c.id = v_cmd.id, c.date_commande, c.id) END)::text, 4, '0') AS nouveau
          FROM commande c
         WHERE substring(c.numero FROM 5 FOR 4)::smallint = v_exercice
           AND substring(c.numero FROM 10)::int >= v_rang;
        UPDATE commande c SET numero = 'TMP-' || c.id FROM graine_v998 g WHERE g.id = c.id;
        UPDATE commande c SET numero = g.nouveau FROM graine_v998 g WHERE g.id = c.id;
        UPDATE notification n SET corps = g.nouveau FROM graine_v998 g WHERE n.corps = g.ancien;
        UPDATE conversation c SET sujet = replace(c.sujet, g.ancien, g.nouveau)
          FROM graine_v998 g WHERE position(g.ancien IN c.sujet) > 0;
    END IF;

    -- La facture est émise au paiement et reprend son rang de la même façon. Le déclencheur
    -- qui fige une facture émise est levé le temps de la renumérotation, comme dans V990.
    SELECT count(*) + 1 INTO v_rang FROM facture
     WHERE exercice = v_fac.exercice AND id <> v_fac.id AND date_emission <= v_paye;
    ALTER TABLE facture DISABLE TRIGGER tg_facture_immuable;
    UPDATE facture SET date_emission = v_paye, created_at = v_paye, updated_at = v_paye, updated_by = v_marque
     WHERE id = v_fac.id;
    IF v_rang < v_fac.sequence_annuelle THEN
        UPDATE facture f SET numero = 'TMP-' || f.id, sequence_annuelle = 100000 + f.id
         WHERE f.exercice = v_fac.exercice AND f.sequence_annuelle >= v_rang;
        UPDATE facture f SET sequence_annuelle = o.rang, chemin_pdf = NULL
          FROM (SELECT id, (row_number() OVER (ORDER BY date_emission, id) + v_rang)::int AS rang
                  FROM facture WHERE exercice = v_fac.exercice AND sequence_annuelle > 100000 AND id <> v_fac.id) o
         WHERE f.id = o.id;
        UPDATE facture SET sequence_annuelle = v_rang, chemin_pdf = NULL WHERE id = v_fac.id;
        UPDATE facture f SET numero = f.exercice || '-' || lpad(f.sequence_annuelle::text, 4, '0')
         WHERE f.exercice = v_fac.exercice AND f.numero LIKE 'TMP-%';
    END IF;
    ALTER TABLE facture ENABLE TRIGGER tg_facture_immuable;
END $$;

DROP FUNCTION pg_temp.v998_ouvrable(date);
DROP FUNCTION pg_temp.v998_paques(int);
DROP FUNCTION pg_temp.v998_ouverture_precedente(timestamptz, int);
DROP FUNCTION pg_temp.v998_ouvert(timestamptz);
