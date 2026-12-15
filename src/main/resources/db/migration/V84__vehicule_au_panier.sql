-- =====================================================================================
-- Véhicule choisi au panier pour chaque prestation (F12, F14, Q-v11-20).
--
-- Une prestation s'exécute sur un véhicule. Le membre le désigne sur la ligne du panier,
-- avant de payer : le récapitulatif peut alors annoncer une fenêtre d'exécution qui tient,
-- et la commande se planifie véhicule par véhicule. La même prestation pour deux véhicules
-- fait deux lignes, chacune d'une unité.
--
-- La colonne reste nulle pour une pièce, et pour les lignes de commande d'avant cette
-- migration, que l'écran de planification rattache au véhicule choisi au rendez-vous. Le
-- service exige un véhicule sur chaque prestation au moment de conclure.
--
-- ON DELETE SET NULL, et non RESTRICT comme rdv ou intervention : la suppression d'un
-- compte efface physiquement un véhicule que rien n'historise (F23), et une ligne de panier
-- ou de commande n'est pas un historique du véhicule. Le véhicule ne fait pas partie des
-- valeurs comptables figées de la ligne (libellé, prix, taux), qui restent intactes.
--
-- L'unicité (prestation, véhicule) dans un panier est portée par un index partiel. Une ligne
-- encore sans véhicule échappe à l'index (NULL distinct) : l'entité Panier en tient une seule
-- par prestation.
-- =====================================================================================

ALTER TABLE ligne_panier
    ADD COLUMN vehicule_id BIGINT
        CONSTRAINT fk_ligne_panier_vehicule REFERENCES vehicule (id)
            ON UPDATE CASCADE ON DELETE SET NULL;

ALTER TABLE ligne_panier
    ADD CONSTRAINT ck_ligne_vehicule_prestation CHECK (vehicule_id IS NULL OR service_id IS NOT NULL);

CREATE UNIQUE INDEX uq_ligne_panier_prestation_vehicule
    ON ligne_panier (panier_id, service_id, vehicule_id)
    WHERE panier_id IS NOT NULL AND vehicule_id IS NOT NULL;

CREATE INDEX ix_ligne_panier_vehicule ON ligne_panier (vehicule_id)
    WHERE vehicule_id IS NOT NULL;
