-- =====================================================================================
-- Véhicule figé sur la ligne de prestation d'une commande.
--
-- 1) POURQUOI
--
--    Une prestation payée en ligne est facturée au paiement, avant les travaux. Cette
--    facture est souvent la seule de ces travaux : la facture d'atelier ne porte que les
--    ajouts acceptés, et il n'y en a pas quand il n'y a pas d'ajout. Elle ne nommait
--    aucun véhicule, alors que le membre en désigne un par prestation depuis V84 et
--    qu'une commande peut en concerner plusieurs.
--
--    La plaque, et le numéro de châssis quand il est connu, sont donc recopiés sur la
--    ligne à la conclusion de la commande. La facture et la note de crédit les impriment
--    sous le libellé de la prestation. Le kilométrage n'existe pas encore à ce moment :
--    il se relève à la clôture du dossier d'atelier.
--
-- 2) POURQUOI UNE COPIE, ET PAS LA LECTURE DU VÉHICULE
--
--    vehicule_id tombe à NULL quand le véhicule disparaît (ON DELETE SET NULL, V84), et
--    un véhicule gardé pour son historique perd sa plaque et son châssis à l'effacement
--    du compte. Une facture relue du véhicule changerait donc après son émission. Les
--    deux colonnes font partie de la pièce comptable, comme le libellé, le prix et le
--    taux, et se conservent avec elle (Code TVA, art. 60), comme le nom et l'adresse du
--    client figés sur la facture depuis V61.
--
-- 3) LIGNES EXISTANTES
--
--    Les lignes de commande qui désignent un véhicule encore présent reprennent sa
--    plaque et son châssis. Un véhicule déjà anonymisé porte une plaque de substitution
--    (« ANON- » suivi de son identifiant) : elle n'est pas reprise, la ligne reste sans
--    véhicule imprimé. Les factures déjà archivées en PDF ne sont pas refaites.
-- =====================================================================================

ALTER TABLE ligne_panier
    ADD COLUMN vehicule_plaque  VARCHAR(15),
    ADD COLUMN vehicule_chassis VARCHAR(20);

UPDATE ligne_panier l
SET vehicule_plaque  = v.plaque,
    vehicule_chassis = v.numero_chassis
FROM vehicule v
WHERE v.id = l.vehicule_id
  AND l.commande_id IS NOT NULL
  AND l.service_id IS NOT NULL
  AND v.plaque NOT LIKE 'ANON-%';

-- Seule une ligne de prestation rattachée à une commande porte un véhicule figé, et le
-- châssis ne va pas sans la plaque. Une ligne encore au panier n'en porte pas : le membre
-- peut changer de véhicule jusqu'à la conclusion.
ALTER TABLE ligne_panier
    ADD CONSTRAINT ck_ligne_vehicule_fige CHECK (
        (vehicule_plaque IS NULL AND vehicule_chassis IS NULL)
        OR (vehicule_plaque IS NOT NULL AND commande_id IS NOT NULL AND service_id IS NOT NULL));

COMMENT ON COLUMN ligne_panier.vehicule_plaque IS
    'Plaque du véhicule de la prestation, figée à la conclusion de la commande et imprimée '
    'sur la facture. Nulle pour une pièce et pour une ligne encore au panier.';
COMMENT ON COLUMN ligne_panier.vehicule_chassis IS
    'Numéro de châssis du véhicule à la conclusion de la commande, s''il était connu.';
