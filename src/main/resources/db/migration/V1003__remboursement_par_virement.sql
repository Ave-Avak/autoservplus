-- Remboursement par virement bancaire, quand Mollie refuse le remboursement ou qu'un remboursement
-- accepté échoue ensuite (statut « failed » notifié par Mollie). Le virement reste l'exception :
-- CDE art. VI.51, § 1, et l'article 7 des CGV veulent le même moyen de paiement, sauf accord
-- exprès du client et sans frais pour lui. Aucun IBAN n'est gardé : la date, la référence du
-- virement et la date de l'accord suffisent à prouver le geste.

-- Paiement -----------------------------------------------------------------------------------
ALTER TABLE paiement
    ADD COLUMN mode_remboursement     VARCHAR(20),
    ADD COLUMN echec_remboursement_le TIMESTAMPTZ,
    ADD COLUMN virement_le            DATE,
    ADD COLUMN reference_virement     VARCHAR(100),
    ADD COLUMN accord_virement_le     DATE,
    ADD COLUMN virement_note_le       TIMESTAMPTZ,
    ADD COLUMN virement_note_par      VARCHAR(120);

-- Tout remboursement d'avant ce lot est passé par le prestataire.
UPDATE paiement SET mode_remboursement = 'PRESTATAIRE' WHERE statut = 'REMBOURSE';

ALTER TABLE paiement DROP CONSTRAINT ck_paiement_statut;
ALTER TABLE paiement ADD CONSTRAINT ck_paiement_statut
    CHECK (statut IN ('INITIE', 'EN_COURS', 'REUSSI', 'ECHOUE', 'EXPIRE', 'REMBOURSE', 'REMBOURSEMENT_ECHOUE'));

ALTER TABLE paiement ADD CONSTRAINT ck_paiement_mode_remboursement
    CHECK (mode_remboursement IN ('PRESTATAIRE', 'VIREMENT'));
-- Un mode si et seulement si le paiement est remboursé.
ALTER TABLE paiement ADD CONSTRAINT ck_paiement_mode_si_rembourse
    CHECK ((statut = 'REMBOURSE') = (mode_remboursement IS NOT NULL));
ALTER TABLE paiement ADD CONSTRAINT ck_paiement_prestataire_reference
    CHECK (mode_remboursement IS DISTINCT FROM 'PRESTATAIRE' OR reference_remboursement IS NOT NULL);
-- Les cinq traces du virement vont ensemble, et seulement avec le mode VIREMENT.
ALTER TABLE paiement ADD CONSTRAINT ck_paiement_virement_complet
    CHECK (num_nonnulls(virement_le, reference_virement, accord_virement_le, virement_note_le,
                        virement_note_par) IN (0, 5)
           AND COALESCE(mode_remboursement = 'VIREMENT', FALSE) = (virement_le IS NOT NULL));
-- L'accord du client précède le virement.
ALTER TABLE paiement ADD CONSTRAINT ck_paiement_accord_avant_virement
    CHECK (accord_virement_le IS NULL OR accord_virement_le <= virement_le);
-- Un virement ne se note qu'après un refus ou un échec constaté chez le prestataire.
ALTER TABLE paiement ADD CONSTRAINT ck_paiement_virement_apres_echec
    CHECK (virement_le IS NULL OR echec_remboursement_le IS NOT NULL);
-- V64 liait le remboursement d'un paiement reçu après annulation au statut REMBOURSE. Ce
-- remboursement peut désormais échouer ensuite : son auteur et sa date restent, statut
-- REMBOURSEMENT_ECHOUE.
ALTER TABLE paiement DROP CONSTRAINT ck_paiement_remboursement_apres_annulation;
ALTER TABLE paiement ADD CONSTRAINT ck_paiement_remboursement_apres_annulation CHECK (
    (rembourse_le IS NULL AND rembourse_par IS NULL)
    OR (rembourse_le IS NOT NULL AND rembourse_par IS NOT NULL
        AND recu_apres_annulation_le IS NOT NULL AND statut IN ('REMBOURSE', 'REMBOURSEMENT_ECHOUE')));
ALTER TABLE paiement ADD CONSTRAINT ck_paiement_echec_constate
    CHECK (statut <> 'REMBOURSEMENT_ECHOUE'
           OR (echec_remboursement_le IS NOT NULL AND reference_remboursement IS NOT NULL));

-- Note de crédit ---------------------------------------------------------------------------
-- Le mode est fixé à l'émission : la mention de remboursement imprimée en dépend, et une note
-- reconstruite après la perte de son archive doit porter la même. Nul pour une facture d'atelier,
-- réglée au comptoir.
ALTER TABLE avoir
    ADD COLUMN mode_remboursement VARCHAR(20),
    ADD COLUMN virement_le        DATE;

-- Reprise avant le nouveau déclencheur, qui refuserait la mise à jour.
UPDATE avoir a SET mode_remboursement = 'PRESTATAIRE'
  FROM facture f
 WHERE f.id = a.facture_id AND f.commande_id IS NOT NULL;

ALTER TABLE avoir ADD CONSTRAINT ck_avoir_mode_remboursement
    CHECK (mode_remboursement IN ('PRESTATAIRE', 'VIREMENT'));
ALTER TABLE avoir ADD CONSTRAINT ck_avoir_virement
    CHECK (COALESCE(mode_remboursement = 'VIREMENT', FALSE) = (virement_le IS NOT NULL));

CREATE OR REPLACE FUNCTION fn_avoir_immuable() RETURNS TRIGGER AS $$
BEGIN
    IF OLD.numero        IS DISTINCT FROM NEW.numero
       OR OLD.facture_id    IS DISTINCT FROM NEW.facture_id
       OR OLD.montant_htva  IS DISTINCT FROM NEW.montant_htva
       OR OLD.montant_tva   IS DISTINCT FROM NEW.montant_tva
       OR OLD.montant_tvac  IS DISTINCT FROM NEW.montant_tvac
       OR OLD.motif         IS DISTINCT FROM NEW.motif
       OR OLD.precision     IS DISTINCT FROM NEW.precision
       OR OLD.date_emission IS DISTINCT FROM NEW.date_emission
       OR OLD.mode_remboursement IS DISTINCT FROM NEW.mode_remboursement
       OR OLD.virement_le   IS DISTINCT FROM NEW.virement_le THEN
        RAISE EXCEPTION 'Une note de credit emise est immuable.';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
