-- Historique des modifications du catalogue de démonstration.
--
-- Pourquoi : la graine ne portait aucune ligne d'historique du catalogue, que le journal
-- du back-office et la fiche d'un article affichent. Les lignes imitent
-- AdminCatalogueService.historiser : un champ modifié par ligne, valeurs sous leur forme
-- canonique (montants à deux décimales), auteur l'administrateur.
--
-- Ce qui est journalisé, et pourquoi ces gestes seulement : la révision des tarifs des
-- prestations, datée de dix jours avant le début de l'historique, et les réceptions de
-- stock des pièces. Aucun prix ne change pendant l'historique : chaque rendez-vous, devis
-- et commande de la graine porte le prix actuel du catalogue, qu'un changement de tarif
-- en cours d'historique contredirait. La dernière valeur écrite de chaque champ est celle
-- que porte l'article. Les ventes et les clôtures sortent les pièces du stock sans ligne
-- d'historique, comme dans l'application : deux réceptions d'une même pièce ne se suivent
-- donc pas valeur pour valeur.

DO $$
DECLARE
    v_zone   CONSTANT text := 'Europe/Brussels';
    v_marque CONSTANT text := 'demo-v930';
    v_admin  bigint;
    v_tarifs timestamptz;
BEGIN
    SELECT id INTO STRICT v_admin FROM utilisateur WHERE email = 'admin@bielle-bleue.test';
    v_tarifs := ((date_trunc('day', now() AT TIME ZONE v_zone) - interval '15 months' - interval '10 days')
                 + time '08:30') AT TIME ZONE v_zone;

    -- Révision des tarifs : 3 % de hausse sur chaque prestation, pose seule comprise.
    INSERT INTO historique_modification_catalogue (type_entite, entite_id, champ_modifie, valeur_avant, valeur_apres,
                                                   horodatage, auteur_id, created_at, updated_at, created_by, updated_by)
    SELECT 'PRESTATION', s.id, c.champ, to_char(round(c.prix / 1.03, 2), 'FM999990.00'), to_char(c.prix, 'FM999990.00'),
           v_tarifs, v_admin, v_tarifs, v_tarifs, v_marque, v_marque
      FROM service s
      CROSS JOIN LATERAL (VALUES (1, 'prixHtva', s.prix_htva), (2, 'prixPoseSeuleHtva', s.prix_pose_seule_htva)) AS c(ordre, champ, prix)
     WHERE c.prix IS NOT NULL
     ORDER BY s.id, c.ordre;

    -- Réceptions de stock : deux pour une pièce sur trois, une troisième pour une sur neuf. La
    -- plus récente porte le stock actuel, sauf pour une pièce en rupture.
    INSERT INTO historique_modification_catalogue (type_entite, entite_id, champ_modifie, valeur_avant, valeur_apres,
                                                   horodatage, auteur_id, created_at, updated_at, created_by, updated_by)
    SELECT 'PIECE', r.id, 'quantiteStock', r.avant::text, r.apres::text, r.t, v_admin, r.t, r.t, v_marque, v_marque
      FROM (SELECT p.id, greatest(0, p.quantite_stock - (10 + p.id % 15)::int) AS avant, p.quantite_stock AS apres,
                   ((date_trunc('day', now() AT TIME ZONE v_zone) - make_interval(days => (5 + p.id % 60)::int))
                    + time '09:15') AT TIME ZONE v_zone AS t
              FROM piece p WHERE p.id % 3 = 0 AND p.quantite_stock > 0
            UNION ALL
            SELECT p.id, (p.id % 5)::int, (p.id % 5 + 12 + p.id % 9)::int,
                   ((date_trunc('day', now() AT TIME ZONE v_zone) - make_interval(days => (100 + p.id % 200)::int))
                    + time '09:15') AT TIME ZONE v_zone
              FROM piece p WHERE p.id % 3 = 0
            UNION ALL
            SELECT p.id, (p.id % 4)::int, (p.id % 4 + 20)::int,
                   ((date_trunc('day', now() AT TIME ZONE v_zone) - make_interval(days => (320 + p.id % 90)::int))
                    + time '09:15') AT TIME ZONE v_zone
              FROM piece p WHERE p.id % 9 = 0) r
     ORDER BY r.t, r.id;
END $$;
