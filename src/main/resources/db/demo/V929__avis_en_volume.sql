-- Avis de démonstration en volume : un avis sur un peu plus de deux interventions terminées sur cinq.
--
-- Pourquoi : treize avis (V900, V915) ne montraient qu'une note moyenne figée, et aucun avis
-- masqué ni signalé dans la modération. Chaque avis porte sur une intervention terminée de
-- son auteur (règle de dépôt du module, uq_avis_intervention), déposé un à six jours après
-- la clôture. Notes de 1 à 5, surtout 4 et 5, comme les avis d'un garage réel. Deux avis
-- sur trois portent un commentaire, dans la langue de l'auteur. La modération masque un
-- avis sur trente-sept et en signale un sur vingt-neuf. Le commentaire d'un compte
-- anonymisé est effacé, la note reste publiée (Avis.anonymiserCommentaire).
--
-- Méthode : interventions terminées de V924 et V927 dans l'ordre de clôture, retenues
-- quand leur rang modulo 5 vaut 0 ou 2, ou leur rang modulo 20 vaut 9. La note et le
-- commentaire se tirent ensuite du rang de l'avis dans l'ordre des dépôts.

DO $$
DECLARE
    v_marque CONSTANT text := 'demo-v929';
    c_notes CONSTANT int[] := ARRAY[5, 5, 4, 5, 5, 4, 5, 3, 5, 4, 5, 5, 4, 2, 5, 4, 5, 3, 1, 4];
    c_fr CONSTANT text[] := ARRAY[
        'Très déçu : la voiture est revenue avec le même voyant allumé.',
        'Travail fait, mais il a fallu attendre une heure de plus que prévu.',
        'Correct, prix conforme au devis.',
        'Bon accueil et explications claires sur ce qui a été changé.',
        'Impeccable, voiture prête à l''heure et propre.'];
    c_nl CONSTANT text[] := ARRAY[
        'Erg teleurgesteld: de wagen kwam terug met hetzelfde lampje aan.',
        'Werk gedaan, maar ik moest een uur langer wachten dan gepland.',
        'Correct, prijs volgens de offerte.',
        'Vriendelijk ontvangen en duidelijke uitleg over wat vervangen werd.',
        'Perfect, wagen op tijd klaar en proper.'];
BEGIN
    INSERT INTO avis (reference, membre_id, intervention_id, note, commentaire, publie, signale, date_depot,
                      created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-avis-' || y.intervention)::uuid, y.membre, y.intervention, c_notes[1 + y.n % 20],
           CASE WHEN y.anonyme OR y.n % 3 = 0 THEN NULL
                WHEN y.langue = 'nl' THEN c_nl[c_notes[1 + y.n % 20]] ELSE c_fr[c_notes[1 + y.n % 20]] END,
           y.n % 37 <> 0, y.n % 29 = 0, y.depot, y.depot, y.depot, v_marque, v_marque
      FROM (SELECT x.*, row_number() OVER (ORDER BY x.depot, x.intervention)::int AS n
              FROM (SELECT i.id AS intervention, v.membre_id AS membre, u.langue,
                           u.anonymise_le IS NOT NULL AS anonyme, u.anonymise_le,
                           (row_number() OVER (ORDER BY i.fin_reelle, i.id))::int AS rang,
                           i.fin_reelle + make_interval(days => 1 + (i.id % 6)::int, hours => 3) AS depot
                      FROM intervention i
                      JOIN vehicule v ON v.id = i.vehicule_id
                      JOIN utilisateur u ON u.id = v.membre_id
                     WHERE i.created_by IN ('demo-v924', 'demo-v927') AND i.statut = 'TERMINEE') x
             WHERE (x.rang % 5 IN (0, 2) OR x.rang % 20 = 9)
               AND x.depot < now()
               AND coalesce(x.anonymise_le, 'infinity') > x.depot) y
     ORDER BY y.depot;
END $$;
