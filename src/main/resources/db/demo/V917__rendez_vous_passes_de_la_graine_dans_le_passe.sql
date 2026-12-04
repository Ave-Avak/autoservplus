-- =====================================================================================
-- Rendez-vous de la graine dans un état passé, ramenés dans le passé.
--
-- V900 date ses rendez-vous à partir du lundi qui suit la semaine prochaine. Son
-- rendez-vous « absent » tombe sept jours avant ce lundi, donc la semaine qui vient : le
-- jour où la graine passe, il est encore dans le futur. Un client absent à un rendez-vous
-- qui n'a pas encore eu lieu est un état que l'application interdit (Rdv.marquerAbsent),
-- et la démonstration le montrait.
--
-- Tout rendez-vous « absent » ou « honoré » qui finit après le moment du déploiement
-- recule d'autant de semaines entières qu'il faut pour finir avant lui. Le jour de la
-- semaine et l'heure ne changent pas, et le calcul part du moment où la migration passe :
-- le rendez-vous est dans le passé quel que soit le jour de la bascule. V900, déjà
-- appliquée, ne se modifie pas.
--
-- Aucun conflit possible : la contrainte ex_rdv_poste_intervalle ne porte que sur les
-- rendez-vous en attente ou confirmés.
--
-- Sous le seul profil demo. En production, seul le geste du garage, après la fin du
-- créneau, marque un rendez-vous absent ou honoré.
-- =====================================================================================

UPDATE rdv
SET debut = debut - interval '7 days' * (floor(extract(epoch FROM (fin - now())) / 604800) + 1),
    fin   = fin   - interval '7 days' * (floor(extract(epoch FROM (fin - now())) / 604800) + 1)
WHERE statut IN ('ABSENT', 'HONORE')
  AND fin > now();
