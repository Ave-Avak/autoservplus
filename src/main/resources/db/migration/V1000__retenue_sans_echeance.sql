-- La retenue du créneau choisi n'a plus d'échéance propre depuis V997 : elle prend fin avec sa
-- commande. V997 avait gardé la colonne parce que les migrations de démonstration V994, V996
-- et V998 l'écrivent. Numérotée après tous les scripts de db/demo, celle-ci passe après eux
-- sous le profil demo comme sans lui, sur une base vierge comme sur une base existante, sans
-- recourir aux migrations hors ordre. Toute migration suivante prend un numéro au-dessus.
ALTER TABLE retenue_creneau DROP COLUMN expire_le;
