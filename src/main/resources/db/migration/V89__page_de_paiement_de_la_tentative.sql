-- =====================================================================================
-- Page de paiement gardée sur la tentative, pour la reprendre après un essai manqué.
--
-- 1) POURQUOI
--
--    Un paiement est créé chez le prestataire avec deux moyens. Quand un essai y échoue
--    (carte refusée, authentification 3-D Secure ratée), le prestataire ne clôt pas le
--    paiement : il reste ouvert jusqu'à son expiration, et la relecture ne rend plus
--    l'adresse de sa page. Sans cette adresse, le site ne pouvait ni y renvoyer le
--    membre, ni ouvrir une seconde tentative, qui aurait pu encaisser deux fois : le
--    membre restait sans moyen de payer pendant un quart d'heure, alors que le délai de
--    paiement de sa commande courait (RM-21).
--
--    L'adresse rendue à la création rouvre le choix du moyen tant que le paiement est
--    ouvert. Elle est donc gardée ici, et la reprise s'en sert quand la relecture n'en
--    rend plus.
--
-- 2) TENTATIVES EXISTANTES
--
--    Aucune reprise : l'adresse d'une tentative déjà créée n'a été gardée nulle part.
--    La colonne reste vide pour elles, et une tentative ouverte sans adresse se dit
--    comme telle au membre, avec l'heure de son expiration.
--
-- 3) TEXT
--
--    La longueur de l'adresse appartient au prestataire. Une colonne bornée ferait
--    échouer la création d'un paiement le jour où elle s'allonge.
-- =====================================================================================

ALTER TABLE paiement ADD COLUMN url_paiement TEXT;

COMMENT ON COLUMN paiement.url_paiement IS
    'Adresse de la page de paiement rendue par le prestataire à la création. Sert à '
    'reprendre une tentative restée ouverte quand la relecture ne la rend plus.';
