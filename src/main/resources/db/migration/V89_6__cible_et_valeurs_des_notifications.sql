-- =====================================================================================
-- Notification qui mène à son objet, et qui porte plusieurs valeurs.
--
-- 1) CIBLE
--
--    Une notification parle d'une commande, d'un rendez-vous, d'un dossier d'atelier ou
--    d'un fil de messages, mais n'y menait pas : le membre devait retrouver l'objet seul. La
--    notification garde maintenant le type et la référence de son objet. L'adresse de la
--    page se construit à l'affichage à partir de ces deux valeurs, jamais d'une adresse
--    stockée : une route qui change ne laisse pas de lien mort en base, et une valeur
--    stockée ne peut pas mener hors du site. La page cible garde son propre contrôle
--    d'accès.
--
-- 2) VALEURS
--
--    Le texte d'une notification se compose à l'affichage, dans la langue du lecteur, à
--    partir de ses valeurs : jamais une phrase stockée toute faite. Une seule valeur ne
--    suffisait plus : l'annulation d'une commande par le garage nomme la commande, le
--    motif saisi et la note de crédit. Deux colonnes s'ajoutent à corps, qui reste la
--    première valeur. Deux colonnes nommées plutôt qu'un tableau : trois valeurs au plus,
--    lisibles telles quelles dans la base et dans l'export des données du membre.
--
-- 3) EXISTANT
--
--    Les notifications déjà déposées n'ont ni cible ni valeur de plus : elles restent
--    affichées sans lien, avec leur texte d'aujourd'hui.
-- =====================================================================================

ALTER TABLE notification
    ADD COLUMN cible_type      VARCHAR(20),
    ADD COLUMN cible_reference UUID,
    ADD COLUMN valeur_2        TEXT,
    ADD COLUMN valeur_3        TEXT;

ALTER TABLE notification
    ADD CONSTRAINT ck_notification_cible CHECK (
        (cible_type IS NULL AND cible_reference IS NULL)
        OR (cible_type IN ('COMMANDE', 'RENDEZ_VOUS', 'INTERVENTION', 'FIL') AND cible_reference IS NOT NULL));

COMMENT ON COLUMN notification.cible_type IS
    'Type de l''objet de la notification, d''où se construit le lien à l''affichage. Nul pour '
    'une notification sans objet à ouvrir.';
COMMENT ON COLUMN notification.cible_reference IS
    'Référence publique de l''objet. Aucune adresse n''est stockée.';
COMMENT ON COLUMN notification.valeur_2 IS
    'Deuxième valeur du texte, composé à l''affichage dans la langue du lecteur.';
COMMENT ON COLUMN notification.valeur_3 IS
    'Troisième valeur du texte, composé à l''affichage dans la langue du lecteur.';
