-- Qui a annulé un rendez-vous. Jusqu'ici la présence d'un motif en tenait lieu : le garage annule
-- avec un motif, le client sans. Une annulation à la suppression du compte du client, sans motif,
-- ou un motif que le client donnerait un jour, brouillaient ce partage au tableau de bord.
--
-- Reprise des lignes existantes sur la règle d'avant : annulé avec un motif, le garage, et sans
-- motif, le client. Puis la contrainte : origine renseignée si et seulement si le rendez-vous est annulé.
ALTER TABLE rdv ADD COLUMN origine_annulation VARCHAR(20);

UPDATE rdv SET origine_annulation = CASE WHEN motif_refus IS NOT NULL THEN 'GARAGE' ELSE 'MEMBRE' END
 WHERE statut = 'ANNULE';

ALTER TABLE rdv ADD CONSTRAINT ck_rdv_origine_annulation
    CHECK (origine_annulation IN ('MEMBRE', 'GARAGE', 'SUPPRESSION_COMPTE'));
ALTER TABLE rdv ADD CONSTRAINT ck_rdv_origine_si_annule
    CHECK ((statut = 'ANNULE') = (origine_annulation IS NOT NULL));
