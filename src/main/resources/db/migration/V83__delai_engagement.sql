-- =====================================================================================
-- Délai d'engagement du garage sur une prestation payée en ligne (CDE, art. VI.45, § 1er, 7°).
--
-- Le récapitulatif d'une commande de prestations annonce deux bornes : le premier jour
-- possible, et le jour où le garage s'engage à avoir exécuté. La seconde se compte depuis la
-- conclusion, en jours, réglée par le garage.
--
-- Trente jours par défaut : le délai supplétif de livraison d'un bien que fixe la directive
-- 2011/83/UE (art. 18), faute de délai légal pour un service. Quinze jours au moins : sans demande d'exécution
-- pendant le délai de rétractation, le premier jour possible est le quinzième, et la fenêtre
-- doit en contenir au moins un. La borne haute par l'horizon de réservation est contrôlée par
-- l'entité, qui connaît les deux valeurs.
-- =====================================================================================

ALTER TABLE parametre_atelier
    ADD COLUMN delai_engagement_jours SMALLINT NOT NULL DEFAULT 30
        CONSTRAINT ck_parametre_delai_engagement CHECK (delai_engagement_jours BETWEEN 15 AND 365);
