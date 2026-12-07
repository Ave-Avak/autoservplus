-- Verrouillage optimiste de la commande (CLAUDE.md, ressource critique : paiement, annulation,
-- rétractation, remboursement). La commande n'avait pas de colonne version : deux écritures
-- concurrentes hors du verrou pessimiste se recouvraient sans erreur. Avec la version, la
-- seconde échoue au lieu d'écraser la première (AUD-23). Défaut 0 pour les lignes existantes.
ALTER TABLE commande ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
