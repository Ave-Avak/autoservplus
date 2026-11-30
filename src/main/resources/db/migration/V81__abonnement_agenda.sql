-- =====================================================================================
-- Abonnement personnel à l'agenda des rendez-vous (F38).
--
-- 1) L'EMPREINTE DU JETON, JAMAIS LE JETON
--
--    Un client de calendrier ne s'authentifie pas : l'adresse d'abonnement porte un
--    jeton de 256 bits qui tient lieu de mot de passe. La table n'en garde que
--    l'empreinte SHA-256, en hexadécimal. Le jeton est montré une seule fois au membre,
--    à la création. Une copie volée de la base ne permet donc de lire aucun agenda.
--    SHA-256 suffit sans sel ni coût : le jeton est tiré au hasard sur 256 bits, aucune
--    attaque par dictionnaire ne s'applique, à la différence d'un mot de passe choisi.
--
-- 2) UN SEUL ABONNEMENT ACTIF PAR MEMBRE
--
--    Régénérer révoque l'ancien dans la même transaction. L'index partiel en fait une
--    règle de la base. Les abonnements révoqués restent, datés : ils disent au membre
--    depuis quand l'ancienne adresse ne répond plus.
--
-- 3) SANS created_by NI updated_by
--
--    L'abonnement n'est écrit que par son membre, désigné par membre_id. Les colonnes
--    d'auteur recopieraient son adresse, que la suppression du compte devrait ensuite
--    balayer. created_at et updated_at suffisent à dater les écritures.
--
-- 4) DERNIER ACCÈS AU JOUR PRÈS
--
--    Le membre voit si un calendrier lit encore son adresse. Le jour suffit à cet usage
--    et borne l'écriture à une par jour, quelle que soit la fréquence de lecture du
--    client. Aucune adresse IP ni aucun agent n'est gardé.
--
-- 5) SUPPRIMÉ AVEC LE COMPTE (F23)
--
--    Aucune obligation ne fait conserver un abonnement. La suppression du compte efface
--    ses lignes, ce qui coupe aussi l'adresse encore active.
-- =====================================================================================

CREATE TABLE abonnement_agenda
(
    id               BIGSERIAL    PRIMARY KEY,
    reference        UUID         NOT NULL DEFAULT gen_random_uuid(),
    membre_id        BIGINT       NOT NULL,
    empreinte_jeton  VARCHAR(64)  NOT NULL,
    revoque_le       TIMESTAMPTZ,
    dernier_acces_le DATE,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT uq_abonnement_agenda_reference UNIQUE (reference),
    CONSTRAINT uq_abonnement_agenda_empreinte UNIQUE (empreinte_jeton),
    CONSTRAINT fk_abonnement_agenda_membre
        FOREIGN KEY (membre_id) REFERENCES utilisateur (id)
            ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT ck_abonnement_agenda_empreinte CHECK (empreinte_jeton ~ '^[0-9a-f]{64}$')
);

CREATE UNIQUE INDEX ux_abonnement_agenda_actif ON abonnement_agenda (membre_id)
    WHERE revoque_le IS NULL;

COMMENT ON TABLE abonnement_agenda IS
    'Abonnement F38 d''un membre à l''agenda de ses rendez-vous, par une adresse à jeton. '
    'Seule l''empreinte du jeton est gardée. Supprimé avec le compte (F23).';
COMMENT ON COLUMN abonnement_agenda.empreinte_jeton IS
    'SHA-256 du jeton de l''adresse, en hexadécimal minuscule. Le jeton n''est jamais stocké.';
COMMENT ON COLUMN abonnement_agenda.dernier_acces_le IS
    'Dernier jour où un calendrier a lu l''adresse, au fuseau du garage. NULL : jamais lue.';
