-- Rétractations en attente de la graine datées de deux et quatre jours avant le déploiement.
--
-- V927 datait chaque demande de la remise des pièces plus quelques jours : selon le jour du
-- déploiement, une demande en attente pouvait avoir trois semaines, et le jury aurait lu un garage
-- en retard sur le remboursement que la loi lui impose sous quatorze jours. Règle 7 de la graine :
-- un état en cours reste en cours quel que soit le jour de la bascule.
--
-- La demande se fait dans les quatorze jours de la remise : la remise des pièces avance donc avec
-- elle quand elle en sortirait, à un jour ouvré, deux jours avant la demande, et son historique
-- et la notification de la demande au garage suivent du même écart. Ne touche que les demandes
-- en attente semées par V927, ce qui laisse intact tout ce qu'un essai sur « recette » a créé.
DO $$
DECLARE
    v_zone    CONSTANT text := 'Europe/Brussels';
    v_marque  CONSTANT text := 'demo-v999-1';
    v_aujourdhui CONSTANT date := (now() AT TIME ZONE v_zone)::date;
BEGIN
    CREATE TEMP TABLE v999_1 ON COMMIT DROP AS
    SELECT x.*,
           (x.jour + time '11:00') AT TIME ZONE v_zone AS demandee,
           CASE WHEN x.ancienne_remise BETWEEN x.jour - 13 AND x.jour THEN x.ancienne_remise
                ELSE greatest(x.jour - 2 - CASE EXTRACT(DOW FROM x.jour - 2)::int WHEN 0 THEN 2 WHEN 6 THEN 1 ELSE 0 END,
                              x.paye_le)
           END AS nouvelle_remise
      FROM (SELECT d.id AS demande, d.commande_id AS commande, c.numero, c.date_remise AS ancienne_remise,
                   d.date_demande AS ancienne_demande,
                   (c.date_paiement AT TIME ZONE v_zone)::date AS paye_le,
                   v_aujourdhui - least(2 * row_number() OVER (ORDER BY d.date_demande, d.id), 5)::int AS jour
              FROM demande_annulation d
              JOIN commande c ON c.id = d.commande_id
             WHERE d.statut = 'EN_ATTENTE' AND d.created_by = 'demo-v927') x;

    UPDATE demande_annulation d
       SET date_demande = v.demandee, created_at = v.demandee, updated_at = v.demandee, updated_by = v_marque
      FROM v999_1 v WHERE v.demande = d.id;

    UPDATE commande c
       SET date_remise = v.nouvelle_remise, updated_by = v_marque
      FROM v999_1 v WHERE v.commande = c.id AND v.nouvelle_remise <> v.ancienne_remise;

    -- L'historique de la remise se décale du même nombre de jours, valeurs et horodatage.
    UPDATE historique_modification_commande h
       SET valeur_avant = CASE WHEN h.valeur_avant IS NULL THEN NULL
                               ELSE (h.valeur_avant::date + (v.nouvelle_remise - v.ancienne_remise))::text END,
           valeur_apres = (h.valeur_apres::date + (v.nouvelle_remise - v.ancienne_remise))::text,
           horodatage = h.horodatage + (v.nouvelle_remise - v.ancienne_remise) * interval '1 day',
           created_at = h.created_at + (v.nouvelle_remise - v.ancienne_remise) * interval '1 day',
           updated_at = h.updated_at + (v.nouvelle_remise - v.ancienne_remise) * interval '1 day',
           updated_by = v_marque
      FROM v999_1 v
     WHERE h.commande_id = v.commande AND h.champ = 'DATE_REMISE' AND v.nouvelle_remise <> v.ancienne_remise;

    -- La notification de la demande, adressée aux administrateurs, porte la date de la demande.
    UPDATE notification n
       SET date_envoi = v.demandee, created_at = v.demandee, updated_at = v.demandee,
           date_lecture = CASE WHEN n.date_lecture IS NOT NULL
                               THEN least(v.demandee + interval '2 hours', now()) END,
           updated_by = v_marque
      FROM v999_1 v
     WHERE n.type = 'RETRACTATION_DEMANDEE' AND n.corps = v.numero;
END $$;
