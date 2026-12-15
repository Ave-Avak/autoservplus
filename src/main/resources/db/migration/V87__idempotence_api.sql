-- =====================================================================================
-- Clé d'idempotence de l'écriture par l'API.
--
-- Un logiciel qui crée un article et ne reçoit pas la réponse (coupure, délai dépassé) ne
-- sait pas si l'article existe. S'il renvoie sa requête, il ne doit pas en créer un second.
-- Il joint donc à sa création un identifiant qu'il a tiré lui-même, l'en-tête
-- Idempotency-Key. La première requête qui le porte crée l'article et inscrit ici ce
-- qu'elle a créé. Les suivantes reçoivent la même réponse sans rien créer.
--
-- L'identifiant vaut pour une clé d'API : deux logiciels peuvent tirer le même sans se
-- gêner. L'unicité (clé d'API, identifiant) est portée par la base, pour que deux envois
-- simultanés n'en laissent passer qu'un.
--
-- L'empreinte de la requête distingue le renvoi légitime de l'erreur de l'intégrateur :
-- le même identifiant avec un autre contenu est refusé au lieu de rendre la réponse d'une
-- autre requête.
--
-- Seule la création est concernée. Remplacer un article (PUT) ou le retirer (DELETE) donne
-- le même état quel que soit le nombre d'envois.
--
-- Table technique : ni colonnes d'auteur (l'auteur est la clé d'API de la ligne), ni
-- suppression logique. Les lignes ne sont pas purgées en V1, une par création.
-- =====================================================================================

CREATE TABLE idempotence_api
(
    id                  BIGSERIAL   PRIMARY KEY,
    clef_reference      UUID        NOT NULL,
    cle                 UUID        NOT NULL,
    empreinte_requete   VARCHAR(64) NOT NULL,
    reference_ressource UUID        NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT fk_idempotence_api_clef FOREIGN KEY (clef_reference)
        REFERENCES clef_api (reference) ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT uq_idempotence_api UNIQUE (clef_reference, cle)
);

COMMENT ON TABLE idempotence_api IS
    'Créations déjà faites par l''API sous une clé d''idempotence : un renvoi reçoit la même réponse sans rien créer.';
COMMENT ON COLUMN idempotence_api.cle IS 'Valeur de l''en-tête Idempotency-Key, tirée par le logiciel appelant.';
COMMENT ON COLUMN idempotence_api.empreinte_requete IS 'SHA-256 du contenu de la requête : un autre contenu sous la même clé est refusé.';
COMMENT ON COLUMN idempotence_api.reference_ressource IS 'Référence publique de l''article créé.';
