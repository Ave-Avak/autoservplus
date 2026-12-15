-- =====================================================================================
-- Annulation d'une commande payée par le garage (F30).
--
-- Jusqu'ici, une commande payée ne se remboursait que sur une demande de rétractation du
-- membre. Le garage n'avait aucun moyen d'annuler lui-même : après deux rendez-vous manqués,
-- ou quand il ne peut plus exécuter la prestation, il ne pouvait ni rendre l'argent ni
-- libérer le compte du client, dont la suppression reste refusée tant qu'une prestation
-- payée n'est ni exécutée ni remboursée.
--
-- L'annulation par le garage suit le chemin de la rétractation acceptée : note de crédit,
-- remboursement, commande remboursée. Elle s'inscrit dans la même table, validée d'emblée,
-- avec son auteur, sa date, son motif et sa note de crédit. L'origine distingue les deux :
-- le garage qui annule doit toujours dire pourquoi, le motif étant envoyé au client.
--
-- Les lignes existantes sont des demandes de membres.
-- =====================================================================================

ALTER TABLE demande_annulation
    ADD COLUMN origine VARCHAR(10) NOT NULL DEFAULT 'MEMBRE';

ALTER TABLE demande_annulation
    ADD CONSTRAINT ck_demande_annulation_origine CHECK (origine IN ('MEMBRE', 'GARAGE')),
    ADD CONSTRAINT ck_demande_annulation_garage CHECK (
        origine = 'MEMBRE'
     OR (statut = 'VALIDEE' AND motif_decision IS NOT NULL AND motif_decision ~ '[^[:space:]]'));

COMMENT ON COLUMN demande_annulation.origine IS
    'MEMBRE : demande de rétractation. GARAGE : annulation décidée par le garage, validée d''emblée et motivée.';
