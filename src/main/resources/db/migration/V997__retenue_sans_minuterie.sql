-- La retenue du créneau choisi (V993) n'a plus de minuterie : elle prend fin avec sa commande,
-- dans la même transaction. Payée, elle devient le rendez-vous. Annulée, à l'échéance, à la
-- limite haute ou remplacée par une nouvelle commande du client, elle est libérée. La tâche
-- d'échéance libère en filet toute retenue dont la commande n'attend plus son paiement.
--
-- Sa date d'expiration n'est plus lue par aucune requête ni aucun écran, et l'application ne
-- l'écrit plus : la contrainte disparaît, la colonne devient facultative. La colonne reste :
-- les migrations de démonstration V994 et V996 l'écrivent, et le profil demo peut les jouer
-- après celle-ci, hors ordre. Suppression de la colonne écartée pour cette raison.
ALTER TABLE retenue_creneau DROP CONSTRAINT ck_retenue_creneau_expiration;
ALTER TABLE retenue_creneau ALTER COLUMN expire_le DROP NOT NULL;
COMMENT ON COLUMN retenue_creneau.expire_le IS
    'Plus lue ni écrite par l''application depuis V997 : la retenue prend fin avec sa commande. Gardée pour V994 et V996 (démonstration).';
