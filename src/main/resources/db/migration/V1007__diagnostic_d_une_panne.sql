-- Diagnostic pour le client qui ne connaît pas la cause de sa panne. Le formulaire de
-- rendez-vous ne proposait que des travaux nommés : un client qui entend un bruit ou voit un
-- voyant ne savait pas quoi cocher. La catégorie « Diagnostic électronique » devient
-- « Diagnostic » (elle range aussi la batterie, l'éclairage et les essuie-glaces), et y reçoit
-- la prestation « Diagnostic d'une panne ».
--
-- Purement additive hors du libellé de la catégorie : aucune autre donnée existante ne change.
-- Le libellé n'est remplacé que s'il est encore celui de V67 : un garage qui a renommé sa
-- catégorie garde son choix. Prestation au forfait, une heure, au taux horaire de la
-- main-d'œuvre (65,00 € hors TVA, celui de V907), sans pièce. Hors de l'accueil
-- (ordre_vitrine nul) : elle se choisit au formulaire, où la phrase d'aide de l'étape 2 la
-- nomme.
--
-- Sa description dit la règle de RM-15 telle qu'elle est : une réparation n'attend l'accord
-- du client qu'au-delà de 10 % du devis initial (Intervention.appliquerSeuilDepassement), ici
-- le prix du diagnostic.
--
-- Traductions écrites par le développeur, à relire par un locuteur.

UPDATE categorie
SET libelle = 'Diagnostic', libelle_nl = 'Diagnose', libelle_en = 'Diagnosis',
    updated_at = CURRENT_TIMESTAMP, updated_by = 'systeme'
WHERE code = 'DIAGNOSTIC'
  AND libelle = 'Diagnostic électronique';

INSERT INTO service (categorie_id, code, libelle, libelle_nl, libelle_en, description, description_nl,
                     description_en, prix_htva, taux_tva, duree_minutes, unite, created_by, updated_by)
SELECT c.id, 'DIAG_PANNE', 'Diagnostic d''une panne', 'Diagnose van een defect', 'Fault diagnosis',
       'Un bruit, un voyant ou un comportement inhabituel dont vous ne connaissez pas la cause : le '
           || 'mécanicien en recherche l''origine. Toute réparation qui dépasse de plus de 10 % le devis '
           || 'initial vous est présentée avec son prix et attend votre accord.',
       'Een geluid, een waarschuwingslampje of ongewoon gedrag waarvan u de oorzaak niet kent: de '
           || 'mecanicien zoekt de oorsprong. Elke herstelling die de oorspronkelijke offerte met meer dan '
           || '10 % overschrijdt, wordt u met de prijs voorgelegd en wacht op uw akkoord.',
       'A noise, a warning light or unusual behaviour whose cause you do not know: the mechanic finds '
           || 'the source. Any repair that exceeds the initial quote by more than 10% is presented to you '
           || 'with its price and waits for your approval.',
       65.00, 21.00, 60, 'FORFAIT', 'systeme', 'systeme'
FROM categorie c
WHERE c.code = 'DIAGNOSTIC'
  AND NOT EXISTS (SELECT 1 FROM service WHERE code = 'DIAG_PANNE');
