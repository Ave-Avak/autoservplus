-- =====================================================================================
-- Prestation payée en ligne, puis planifiée (F14, F16).
--
-- 1) LA LIGNE EXÉCUTÉE, PAS LA COMMANDE
--
--    Après le paiement, le membre choisit lui-même son rendez-vous, ou le garage le
--    planifie. La ligne du rendez-vous et celle du dossier d'atelier gardent la ligne de
--    commande qu'elles exécutent. Le lien porte sur la ligne et non sur la commande : une
--    commande peut viser deux véhicules, donc deux rendez-vous, et un rendez-vous peut
--    porter à la fois des prestations payées en ligne et d'autres réglées à l'atelier.
--
-- 2) CE QUI RESTE À PLANIFIER SE DÉDUIT
--
--    Une ligne de service d'une commande payée est à planifier tant qu'aucun rendez-vous
--    en cours ne l'exécute. Un rendez-vous annulé, refusé ou expiré la rend de nouveau à
--    planifier, sans écriture sur la commande. Aucune colonne d'état n'est ajoutée : elle
--    devrait suivre chaque changement de statut du rendez-vous.
--
--    L'unicité d'une ligne parmi les rendez-vous en cours ne s'écrit pas en contrainte :
--    le statut vit sur rdv, la ligne sur rdv_service, et un index partiel ne lit qu'une
--    table. Le service la garde sous un verrou sur la commande.
--
-- 3) LA FACTURE D'ATELIER ÉCARTE LE PAYÉ
--
--    Une ligne d'intervention qui porte ligne_panier_id est déjà facturée par la commande.
--    La facture émise à la clôture ne reprend que les autres.
-- =====================================================================================

ALTER TABLE rdv_service
    ADD COLUMN ligne_panier_id BIGINT
        CONSTRAINT fk_rdv_service_ligne_panier REFERENCES ligne_panier (id)
            ON UPDATE CASCADE ON DELETE RESTRICT;

CREATE INDEX ix_rdv_service_ligne_panier ON rdv_service (ligne_panier_id)
    WHERE ligne_panier_id IS NOT NULL;

ALTER TABLE ligne_intervention
    ADD COLUMN ligne_panier_id BIGINT
        CONSTRAINT fk_ligne_interv_ligne_panier REFERENCES ligne_panier (id)
            ON UPDATE CASCADE ON DELETE RESTRICT;

CREATE INDEX ix_ligne_interv_ligne_panier ON ligne_intervention (ligne_panier_id)
    WHERE ligne_panier_id IS NOT NULL;
