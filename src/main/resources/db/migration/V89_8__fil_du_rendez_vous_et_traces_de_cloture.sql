-- =====================================================================================
-- Fil d'un rendez-vous, date prévue d'un rendez-vous honoré à la clôture, châssis remplacé.
--
-- Une seule migration pour trois besoins, tous avant la graine de démonstration.
--
-- 1) conversation.rdv_id
--
--    Le client écrit au garage à propos d'un rendez-vous. Un rendez-vous réservé en ligne
--    n'a pas de dossier avant le début des travaux : le fil se rattache au rendez-vous, et
--    le dossier le retrouve par son rendez-vous quand il s'ouvre. Alternative écartée :
--    ouvrir un dossier à la confirmation de tout rendez-vous, qui aurait changé le cycle de
--    tous les dossiers à quelques jours du gel. Un fil se rattache à un dossier ou à un
--    rendez-vous, jamais aux deux : un fil de dossier existe déjà, il n'en faut pas un second.
--
-- 2) rdv.debut_prevu, rdv.fin_prevue
--
--    Un dossier clos avant la date de son rendez-vous laissait ce rendez-vous « confirmé »
--    dans le futur, son créneau occupé. À la clôture, il passe à honoré au moment réel des
--    travaux, et son créneau se libère. La date prévue est gardée ici, pour que le garage
--    voie ce qui a été avancé. Nulles pour tout autre rendez-vous.
--
-- 3) intervention.chassis_remplace
--
--    Le numéro de châssis saisi à la clôture remplace celui du véhicule. S'il diffère, le
--    garage le confirme, et l'ancien numéro est gardé sur le dossier, à côté du nouveau
--    (chassis_cloture, V89_4). Nul quand rien n'a été remplacé.
-- =====================================================================================

ALTER TABLE conversation
    ADD COLUMN rdv_id BIGINT;

ALTER TABLE conversation
    ADD CONSTRAINT fk_conversation_rdv FOREIGN KEY (rdv_id) REFERENCES rdv (id)
        ON UPDATE CASCADE ON DELETE RESTRICT;

ALTER TABLE conversation
    ADD CONSTRAINT ck_conversation_un_seul_rattachement
        CHECK (rdv_id IS NULL OR intervention_id IS NULL);

CREATE INDEX ix_conversation_rdv ON conversation (rdv_id) WHERE rdv_id IS NOT NULL;

ALTER TABLE rdv
    ADD COLUMN debut_prevu TIMESTAMPTZ,
    ADD COLUMN fin_prevue  TIMESTAMPTZ;

ALTER TABLE rdv
    ADD CONSTRAINT ck_rdv_date_prevue CHECK (
        (debut_prevu IS NULL AND fin_prevue IS NULL)
        OR (debut_prevu IS NOT NULL AND fin_prevue IS NOT NULL AND statut = 'HONORE'));

ALTER TABLE intervention
    ADD COLUMN chassis_remplace VARCHAR(20);

COMMENT ON COLUMN conversation.rdv_id IS
    'Rendez-vous dont parle le fil, tant qu''il n''a pas de dossier. Exclusif de intervention_id.';
COMMENT ON COLUMN rdv.debut_prevu IS
    'Début prévu d''un rendez-vous honoré à la clôture de son dossier, avancé au moment réel des travaux.';
COMMENT ON COLUMN intervention.chassis_remplace IS
    'Numéro de châssis du véhicule remplacé par celui saisi à la clôture, confirmé par le garage.';
