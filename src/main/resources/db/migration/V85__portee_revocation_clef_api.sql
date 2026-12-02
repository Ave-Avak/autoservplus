-- =====================================================================================
-- Clés d'API : portées, préfixe affichable, révocation et dernière utilisation (D1, Q-S-8).
--
-- La table du socle (V1) ne servait à rien : l'API ne faisait que lire. L'écriture du
-- catalogue s'ouvre à une clé créée au back-office, et une clé porte désormais ce qu'il faut
-- pour la gérer sans jamais la revoir en clair.
--
-- Deux portées choisies à la création, écriture (POST, PUT) et suppression (DELETE), et non
-- une seule : une clé sans suppression qui tente un DELETE reçoit un 403, et le refus hors
-- portée devient démontrable. Une clé sans aucune portée n'ouvrirait rien, la base la refuse.
--
-- Le préfixe est le début de la clé en clair, assez court pour ne rien révéler, assez long
-- pour reconnaître une clé dans la liste et dans le journal. L'empreinte SHA-256 reste la
-- seule forme stockée du reste.
--
-- Une clé révoquée garde sa ligne, comme un code de secours consommé : elle répond à la
-- question « quelle clé a servi, et quand a-t-elle été retirée ». La colonne
-- actif de V1 est gardée, et la contrainte la lie à la date de révocation pour qu'elles ne
-- puissent pas diverger.
--
-- Aucune ligne à reprendre : aucun code n'a écrit dans clef_api depuis V1 et la graine n'en
-- sème aucune. Le préfixe est donc obligatoire d'emblée. Ni la graine ni Volume ne touchent
-- la table : l'ordre d'application sous demo (avant la graine sur une base vierge, après elle
-- sur une base persistante) donne le même état.
-- =====================================================================================

ALTER TABLE clef_api
    ADD COLUMN prefixe              VARCHAR(16) NOT NULL,
    ADD COLUMN portee_ecriture      BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN portee_suppression   BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN revoquee_le          TIMESTAMPTZ,
    ADD COLUMN derniere_utilisation TIMESTAMPTZ;

ALTER TABLE clef_api
    ADD CONSTRAINT ck_clef_api_portee     CHECK (portee_ecriture OR portee_suppression),
    ADD CONSTRAINT ck_clef_api_revocation CHECK (actif = (revoquee_le IS NULL));

COMMENT ON COLUMN clef_api.prefixe IS 'Début de la clé en clair, affiché pour la reconnaître. Le reste n est connu que par son empreinte.';
COMMENT ON COLUMN clef_api.revoquee_le IS 'Une clé révoquée n est jamais supprimée : sa ligne reste la trace de son usage.';
COMMENT ON COLUMN clef_api.derniere_utilisation IS 'Dernière requête acceptée avec cette clé.';
