-- =====================================================================================
-- Jeu de données de démonstration (seed data) : chaque fermeture de la démonstration a été
-- posée par le garage dans le passé, pendant ses heures d'ouverture.
--
-- Pourquoi : V923 date la création d'une fermeture à minuit, quatorze jours avant elle. Une
-- fermeture du 21 décembre se disait donc posée le 7 décembre à 00:00, dans le futur pour un
-- déploiement le 6, et la nuit, quand le garage est fermé. Un geste du garage tombe dans une
-- plage d'ouverture, comme V994 le veut pour l'historique des dossiers, et aucun horodatage
-- de la démonstration n'est dans le futur.
--
-- Ce qu'elle fait, sans rien renuméroter : la création et la dernière modification de chaque
-- fermeture passent au dernier moment d'ouverture avant le plus tôt de trois instants, la date
-- de V923, la veille de la fermeture et une heure avant le déploiement. Quelques minutes tirées
-- de l'identifiant évitent que toutes tombent à la même heure.
-- Sous le seul profil demo, sur une base vierge (docs/deploiement.md), ou à la suite de V998.
-- =====================================================================================

CREATE FUNCTION pg_temp.v999_ouvert(t timestamptz) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS (SELECT 1 FROM plage_ouverture p
                    WHERE p.actif AND p.deleted_at IS NULL
                      AND p.jour_semaine = EXTRACT(ISODOW FROM t AT TIME ZONE 'Europe/Brussels')
                      AND (t AT TIME ZONE 'Europe/Brussels')::time >= p.heure_debut
                      AND (t AT TIME ZONE 'Europe/Brussels')::time < p.heure_fin)
$$;

-- Dernier moment d'ouverture jusqu'à t, quelques minutes avant la fermeture de la plage.
CREATE FUNCTION pg_temp.v999_ouverture_precedente(t timestamptz, minutes int) RETURNS timestamptz
LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_jour date := (t AT TIME ZONE 'Europe/Brussels')::date;
    p      record;
    c      timestamptz;
BEGIN
    IF pg_temp.v999_ouvert(t) THEN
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

UPDATE indisponibilite i
   SET created_at = x.posee, updated_at = x.posee, updated_by = 'demo-v999'
  FROM (SELECT id, pg_temp.v999_ouverture_precedente(
                   least(created_at, debut - interval '1 day', now() - interval '1 hour'), (id % 40)::int) AS posee
          FROM indisponibilite
         WHERE deleted_at IS NULL AND created_by LIKE 'demo%') x
 WHERE i.id = x.id
   AND (i.created_at > now() OR NOT pg_temp.v999_ouvert(i.created_at) OR i.created_at >= i.debut);

DROP FUNCTION pg_temp.v999_ouverture_precedente(timestamptz, int);
DROP FUNCTION pg_temp.v999_ouvert(timestamptz);
