-- =====================================================================================
-- Confirmation d'un kilométrage relevé inférieur au relevé précédent du même véhicule.
--
-- Un compteur ne recule pas. Quand le garage relève à la clôture un kilométrage plus bas
-- que celui de son relevé précédent sur le même véhicule, la clôture demande une
-- confirmation : erreur de saisie le plus souvent, compteur remplacé ou manipulé parfois.
-- Le relevé confirmé s'imprime tel quel sur les documents. Cette colonne garde qui l'a
-- confirmé, sur le dossier.
--
-- Une colonne, et non le motif de l'historique des statuts : ce motif s'affiche au client
-- dans le suivi de son dossier, et la confirmation est une trace du garage.
--
-- Rien à reprendre : aucun relevé n'a été saisi avant V89_2.
-- =====================================================================================

ALTER TABLE intervention
    ADD COLUMN releve_inferieur_confirme_par VARCHAR(120);

ALTER TABLE intervention
    ADD CONSTRAINT ck_intervention_releve_confirme CHECK (
        releve_inferieur_confirme_par IS NULL OR kilometrage_releve IS NOT NULL);

COMMENT ON COLUMN intervention.releve_inferieur_confirme_par IS
    'Adresse de l''administrateur qui a confirmé à la clôture un kilométrage relevé inférieur '
    'au relevé précédent du véhicule. Nulle quand le relevé n''appelait pas de confirmation.';
