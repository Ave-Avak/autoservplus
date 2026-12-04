-- =====================================================================================
-- Plaque et numéro de châssis figés sur le dossier d'atelier à sa clôture.
--
-- 1) POURQUOI
--
--    À la clôture, le garage remet au client un document de fin de travaux qui porte la
--    plaque, le numéro de châssis et le kilométrage relevé (arrêté royal du 30 septembre
--    2004, art. 1). Pour un travail payé à la commande, c'est le seul document à porter
--    le kilométrage : la facture est partie avant les travaux. Le kilométrage relevé est
--    déjà sur le dossier (intervention.kilometrage_releve). La plaque et le châssis s'y
--    figent ici, parce que le membre peut ensuite corriger son véhicule ou en changer la
--    plaque : le document d'un travail terminé ne doit pas changer avec lui.
--
-- 2) CE QUI DIFFÈRE DE LA FACTURE
--
--    La facture garde ses mentions après l'effacement du compte : c'est une pièce
--    comptable, conservée sept ans (Code TVA, art. 60). Le document de fin de travaux
--    n'en est pas une. À l'effacement du compte, ces deux colonnes et le kilométrage
--    relevé sont vidés avec le véhicule, et le document ne se délivre plus. Aucun
--    déclencheur d'immuabilité ne les protège donc : l'entité ne les écrit qu'à la
--    clôture, l'effacement les vide.
--
-- 3) DOSSIERS DÉJÀ CLOS
--
--    Un dossier clos qui porte un kilométrage relevé reprend la plaque et le châssis de
--    son véhicule, sauf si ce véhicule est déjà anonymisé (plaque « ANON- »). Sans
--    châssis connu, le dossier reste sans valeurs figées et son document ne se délivre
--    pas : il lui manquerait une mention obligatoire.
-- =====================================================================================

ALTER TABLE intervention
    ADD COLUMN plaque_cloture  VARCHAR(15),
    ADD COLUMN chassis_cloture VARCHAR(20);

UPDATE intervention i
SET plaque_cloture  = v.plaque,
    chassis_cloture = v.numero_chassis
FROM vehicule v
WHERE v.id = i.vehicule_id
  AND i.statut = 'TERMINEE'
  AND i.kilometrage_releve IS NOT NULL
  AND v.numero_chassis IS NOT NULL
  AND v.plaque NOT LIKE 'ANON-%';

-- Les deux valeurs vont ensemble, et seulement sur un dossier clos.
ALTER TABLE intervention
    ADD CONSTRAINT ck_intervention_vehicule_cloture CHECK (
        (plaque_cloture IS NULL AND chassis_cloture IS NULL)
        OR (plaque_cloture IS NOT NULL AND chassis_cloture IS NOT NULL AND statut = 'TERMINEE'));

COMMENT ON COLUMN intervention.plaque_cloture IS
    'Plaque du véhicule à la clôture du dossier, imprimée sur le document de fin de travaux. '
    'Vidée à l''effacement du compte du titulaire.';
COMMENT ON COLUMN intervention.chassis_cloture IS
    'Numéro de châssis du véhicule à la clôture du dossier. Vidé à l''effacement du compte.';
