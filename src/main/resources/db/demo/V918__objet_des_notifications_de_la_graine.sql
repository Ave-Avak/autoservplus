-- =====================================================================================
-- Notifications de la graine reliées à leur objet (V89_6).
--
-- V900 dépose ses notifications avant que la table ne garde l'objet dont elles parlent :
-- sans cible, elles s'afficheraient sans lien, et la démonstration ne montrerait pas
-- qu'une notification mène à sa commande, son rendez-vous ou son dossier. L'objet se
-- retrouve par le numéro que la notification porte déjà. V900, déjà appliquée, ne se
-- modifie pas.
--
-- Le message reçu de la graine porte un numéro de dossier et non celui d'un fil : il
-- reste sans lien, comme toute notification dont l'objet ne se retrouve pas.
--
-- Sous le seul profil demo. En production, les notifications d'avant V89_6 restent sans
-- lien, avec leur texte d'aujourd'hui.
-- =====================================================================================

UPDATE notification n
SET cible_type = 'RENDEZ_VOUS', cible_reference = r.reference
FROM rdv r
WHERE n.cible_type IS NULL
  AND n.type LIKE 'RDV\_%'
  AND r.numero = n.corps;

UPDATE notification n
SET cible_type = 'COMMANDE', cible_reference = c.reference
FROM commande c
WHERE n.cible_type IS NULL
  AND n.type IN ('COMMANDE_PAYEE', 'COMMANDE_EXPIREE', 'COMMANDE_A_PREPARER', 'PAIEMENT_A_REMBOURSER',
                 'RETRACTATION_DEMANDEE', 'RETRACTATION_REFUSEE')
  AND c.numero = n.corps;

UPDATE notification n
SET cible_type = 'INTERVENTION', cible_reference = i.reference
FROM intervention i
WHERE n.cible_type IS NULL
  AND n.type IN ('INTERVENTION_TERMINEE', 'DEPASSEMENT_A_VALIDER')
  AND i.numero = n.corps;
