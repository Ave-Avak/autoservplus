-- =====================================================================================
-- Créneau choisi au récapitulatif, gardé sur la ligne de prestation de la commande.
--
-- Le membre choisit la date de chaque rendez-vous avant de payer, comme sur les places de
-- marché du secteur. Le créneau n'est pas retenu pendant le paiement : aucun statut de
-- rendez-vous nouveau, et la contrainte d'exclusion ex_rdv_poste_intervalle ne change pas.
-- Il est gardé ici comme un choix. Au paiement reçu, le rendez-vous se crée sur ce créneau
-- s'il est encore libre et dans la fenêtre d'exécution. Sinon le membre choisit une autre
-- date, prévenu par la page et par une notification.
--
-- Alternative écartée : un rendez-vous « retenu » pendant le paiement. Il demandait un
-- statut de plus dans la contrainte d'exclusion, une libération à l'échec et à
-- l'expiration (RM-21), et trois jours de travail de plus.
--
-- Le créneau ne se pose qu'à la conclusion, sur une ligne de prestation : une ligne au
-- panier ou une pièce n'en a jamais. Nul pour une prestation dont la date se choisit après
-- le paiement, et pour les commandes d'avant V89_7.
-- =====================================================================================

ALTER TABLE ligne_panier
    ADD COLUMN creneau_choisi TIMESTAMPTZ;

ALTER TABLE ligne_panier
    ADD CONSTRAINT ck_ligne_creneau_choisi CHECK (
        creneau_choisi IS NULL OR (service_id IS NOT NULL AND commande_id IS NOT NULL));

COMMENT ON COLUMN ligne_panier.creneau_choisi IS
    'Début du rendez-vous choisi au récapitulatif, créé au paiement s''il est encore libre. '
    'Un choix, pas une réservation.';
