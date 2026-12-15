-- Langue dans laquelle un avis est écrit (WCAG 3.1.2, langue d'un passage). Un avis
-- néerlandais affiché sur la page française était lu par un lecteur d'écran avec la
-- prononciation française. La page pose l'attribut lang sur l'avis quand sa langue diffère
-- de la sienne.
--
-- Colonne facultative : une langue inconnue n'est pas devinée. Les avis existants prennent la
-- langue préférée de leur auteur, la meilleure trace disponible de la langue de leur dépôt.
-- Les suivants prennent la langue de l'interface du membre au moment du dépôt.

ALTER TABLE avis ADD COLUMN langue VARCHAR(2);

ALTER TABLE avis ADD CONSTRAINT ck_avis_langue
    CHECK (langue IS NULL OR langue IN ('fr', 'nl', 'en'));

COMMENT ON COLUMN avis.langue IS
    'Langue du texte de l''avis : celle de l''interface au dépôt, ou la langue préférée de l''auteur pour les avis antérieurs à V1008.';

UPDATE avis a
SET langue = u.langue
FROM utilisateur u
WHERE u.id = a.membre_id
  AND a.langue IS NULL;
