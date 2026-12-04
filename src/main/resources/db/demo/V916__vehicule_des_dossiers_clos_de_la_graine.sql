-- =====================================================================================
-- Plaque et numéro de châssis des dossiers clos de la graine de démonstration.
--
-- V900 et V915, écrites avant V89_4 et intouchables, insèrent des dossiers clos avec leur
-- kilométrage relevé mais sans la plaque ni le châssis figés à la clôture. Sur une base
-- demo neuve, V89_4 passe avant elles et n'a rien à reprendre : sans cette migration, le
-- document de fin de travaux de ces dossiers ne se délivrerait pas.
--
-- Même reprise que V89_4, rejouée après la graine. Sur une base où la graine existait
-- déjà quand V89_4 est passée, elle ne trouve plus rien à faire.
--
-- Sous le seul profil demo : en production, c'est la clôture qui fige ces valeurs.
-- =====================================================================================

UPDATE intervention i
SET plaque_cloture  = v.plaque,
    chassis_cloture = v.numero_chassis
FROM vehicule v
WHERE v.id = i.vehicule_id
  AND i.statut = 'TERMINEE'
  AND i.plaque_cloture IS NULL
  AND i.kilometrage_releve IS NOT NULL
  AND v.numero_chassis IS NOT NULL
  AND v.plaque NOT LIKE 'ANON-%';
