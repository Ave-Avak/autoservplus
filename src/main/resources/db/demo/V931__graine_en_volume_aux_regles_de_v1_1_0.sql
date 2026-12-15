-- =====================================================================================
-- Graine en volume alignée sur les règles de v1.1.0.
--
-- V921 à V930 ont été écrites avant la facture conforme, le document de fin de travaux et
-- les notifications qui mènent à leur objet. Sans cette mise au point, la démonstration
-- montrerait des factures d'atelier sans plaque ni adresse, des dossiers clos sans relevé,
-- et des notifications sans lien ou au texte d'un autre événement. Même démarche que V916,
-- V917 et V918 pour V900 : les migrations déjà écrites ne se modifient pas, une suivante les
-- complète. Toute valeur est tirée du rang de la ligne, aucun hasard : le test de la graine
-- en refait le compte.
--
-- Sous le seul profil demo.
-- =====================================================================================

-- 1. Adresse des membres actifs qui n'en ont pas : la facture d'atelier imprime le nom et
--    l'adresse du client, et la commande en ligne l'exige.
WITH rang AS (
    SELECT id, row_number() OVER (ORDER BY id) AS n
    FROM utilisateur
    WHERE type_utilisateur = 'MEMBRE' AND anonymise_le IS NULL AND (rue IS NULL OR localite IS NULL)
)
UPDATE utilisateur u
SET rue         = (ARRAY['Rue de la Station', 'Avenue des Tilleuls', 'Rue du Moulin', 'Chaussée de Wavre',
                         'Rue des Écoles', 'Avenue de la Gare', 'Rue Haute', 'Rue du Marché'])[1 + (r.n % 8)],
    numero_rue  = (1 + (r.n * 7) % 140)::TEXT,
    code_postal = (ARRAY['1000', '1050', '1080', '1150', '1180', '1300', '1340', '1400'])[1 + (r.n % 8)],
    localite    = (ARRAY['Bruxelles', 'Ixelles', 'Molenbeek-Saint-Jean', 'Woluwe-Saint-Pierre', 'Uccle',
                         'Wavre', 'Ottignies', 'Nivelles'])[1 + (r.n % 8)],
    pays        = coalesce(u.pays, 'Belgique')
FROM rang r
WHERE u.id = r.id;

-- 2. Numéro de châssis des véhicules encore identifiés qui n'en ont pas : la clôture d'un
--    dossier l'exige (V89_2). Dix-sept caractères, sans I, O ni Q, comme un VIN.
UPDATE vehicule v
SET numero_chassis = 'WVWZZZ1KZ' || lpad((v.id * 7919 % 100000000)::TEXT, 8, '0')
WHERE v.numero_chassis IS NULL AND v.plaque NOT LIKE 'ANON-%';

-- 3. Prestations commandées sans véhicule : celui que le membre a au parc, son plus ancien.
--    La facture de la commande nomme le véhicule de chaque prestation (V89_1).
UPDATE ligne_panier l
SET vehicule_id      = v.id,
    vehicule_plaque  = v.plaque,
    vehicule_chassis = v.numero_chassis
FROM commande c
JOIN LATERAL (SELECT ve.id, ve.plaque, ve.numero_chassis FROM vehicule ve
              WHERE ve.membre_id = c.membre_id AND ve.plaque NOT LIKE 'ANON-%'
              ORDER BY ve.id LIMIT 1) v ON TRUE
WHERE l.commande_id = c.id AND l.service_id IS NOT NULL AND l.vehicule_id IS NULL;

UPDATE ligne_panier l
SET vehicule_plaque  = v.plaque,
    vehicule_chassis = v.numero_chassis
FROM vehicule v
WHERE l.commande_id IS NOT NULL AND l.service_id IS NOT NULL AND l.vehicule_id = v.id
  AND l.vehicule_plaque IS NULL AND v.plaque NOT LIKE 'ANON-%';

-- 4. Dossiers clos : relevé de clôture (kilométrage, plaque, châssis) que le document de fin
--    de travaux imprime (V89_4). Le kilométrage croît d'un dossier au suivant du même véhicule.
WITH rang AS (
    SELECT i.id, i.vehicule_id,
           row_number() OVER (PARTITION BY i.vehicule_id ORDER BY i.fin_reelle, i.id) AS n
    FROM intervention i
    WHERE i.statut = 'TERMINEE'
)
UPDATE intervention i
SET kilometrage_releve = 18000 + (r.vehicule_id * 1373) % 60000 + r.n * 11500
FROM rang r
WHERE i.id = r.id AND i.kilometrage_releve IS NULL;

UPDATE intervention i
SET plaque_cloture  = v.plaque,
    chassis_cloture = v.numero_chassis
FROM vehicule v
WHERE v.id = i.vehicule_id
  AND i.statut = 'TERMINEE'
  AND i.plaque_cloture IS NULL
  AND v.numero_chassis IS NOT NULL
  AND v.plaque NOT LIKE 'ANON-%';

-- 5. Factures d'atelier : véhicule et adresse figés, comme à l'émission (V89_2). Pour un
--    compte effacé depuis, la facture garde ce qu'elle portait : une adresse et une plaque
--    tirées du rang, le compte n'en ayant plus.
--
--    Le déclencheur tg_facture_immuable refuse toute écriture sur une facture émise : il est
--    suspendu le temps de ces deux mises à jour, comme dans V990, et seulement sous demo. Ce
--    n'est pas réécrire une facture : la graine reconstitue ce que l'émission aurait figé si
--    la règle avait existé quand ces factures ont été semées.
ALTER TABLE facture DISABLE TRIGGER tg_facture_immuable;

UPDATE facture f
SET vehicule_plaque      = coalesce(i.plaque_cloture, '1-EFF-' || lpad((f.id % 1000)::TEXT, 3, '0')),
    vehicule_chassis     = i.chassis_cloture,
    vehicule_kilometrage = i.kilometrage_releve
FROM intervention i
WHERE f.intervention_id = i.id AND f.vehicule_plaque IS NULL;

UPDATE facture f
SET client_rue         = coalesce(u.rue, 'Rue de la Station'),
    client_numero_rue  = coalesce(u.numero_rue, (1 + f.id % 90)::TEXT),
    client_code_postal = coalesce(u.code_postal, '1000'),
    client_localite    = coalesce(u.localite, 'Bruxelles'),
    client_pays        = coalesce(f.client_pays, u.pays, 'Belgique')
FROM utilisateur u
WHERE u.id = f.membre_id AND (coalesce(f.client_rue, '') = '' OR coalesce(f.client_localite, '') = '');

ALTER TABLE facture ENABLE TRIGGER tg_facture_immuable;

-- 6. Notifications : un texte par événement (rétractation acceptée plutôt que « note de
--    crédit émise »), puis l'objet de chacune, comme V918 pour V900.
UPDATE notification n
SET type    = 'RETRACTATION_ACCEPTEE',
    titre   = 'Rétractation acceptée',
    corps   = c.numero,
    valeur_2 = a.numero
FROM avoir a
JOIN demande_annulation d ON d.avoir_id = a.id AND d.origine = 'MEMBRE'
JOIN commande c ON c.id = d.commande_id
WHERE n.type = 'AVOIR_EMIS' AND n.corps = a.numero;

UPDATE notification n
SET cible_type = 'RENDEZ_VOUS', cible_reference = r.reference
FROM rdv r
WHERE n.cible_type IS NULL AND n.type LIKE 'RDV\_%' AND r.numero = n.corps;

UPDATE notification n
SET cible_type = 'COMMANDE', cible_reference = c.reference
FROM commande c
WHERE n.cible_type IS NULL
  AND n.type IN ('COMMANDE_PAYEE', 'COMMANDE_EXPIREE', 'COMMANDE_A_PREPARER', 'PAIEMENT_A_REMBOURSER',
                 'RETRACTATION_DEMANDEE', 'RETRACTATION_REFUSEE', 'RETRACTATION_ACCEPTEE')
  AND c.numero = n.corps;

UPDATE notification n
SET cible_type = 'INTERVENTION', cible_reference = i.reference
FROM intervention i
WHERE n.cible_type IS NULL
  AND n.type IN ('INTERVENTION_TERMINEE', 'DEPASSEMENT_A_VALIDER', 'AVIS_DEPOSE')
  AND i.numero = n.corps;

UPDATE notification n
SET cible_type = 'FIL', cible_reference = f.reference
FROM conversation f
WHERE n.cible_type IS NULL AND n.type = 'MESSAGE_RECU' AND f.numero = n.corps;

-- Note de crédit d'une facture d'atelier : la notification mène au dossier de la facture.
UPDATE notification n
SET cible_type = 'INTERVENTION', cible_reference = i.reference
FROM avoir a
JOIN facture f ON f.id = a.facture_id
JOIN intervention i ON i.id = f.intervention_id
WHERE n.cible_type IS NULL AND n.type = 'AVOIR_EMIS' AND n.corps = a.numero;

UPDATE notification n
SET cible_type = 'COMMANDE', cible_reference = c.reference
FROM avoir a
JOIN facture f ON f.id = a.facture_id
JOIN commande c ON c.id = f.commande_id
WHERE n.cible_type IS NULL AND n.type = 'AVOIR_EMIS' AND n.corps = a.numero;
