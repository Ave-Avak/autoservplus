-- =====================================================================================
-- Jeu de données de démonstration (seed data) : la notification du créneau choisi perdu
-- (V994, point 4) prend le texte que l'application dépose depuis le 6 décembre 2026.
--
-- Pourquoi : quand rien de la commande n'est entamé et que le délai de rétractation court,
-- la notification propose deux choix, une autre date ou la rétractation de la commande
-- entière jusqu'à son dernier jour (CDE, art. VI.47, CGV art. 6). Elle porte alors le type
-- CRENEAU_PRIS_AVEC_RETRACTATION et ce dernier jour en troisième valeur, au format ISO,
-- que l'application écrit dans la langue du lecteur. Celle de V994 gardait l'ancien texte.
--
-- Même règle que RendezVousCommandeService.retractationPossibleJusquAu : commande payée,
-- ni remise de pièces, ni dossier démarré, ni rendez-vous honoré, et le jour du
-- déploiement au plus tard le dernier jour du délai. Ce dernier jour suit
-- DelaiRetractation : quatorze jours après la commande, reporté au jour ouvrable suivant
-- s'il tombe un samedi, un dimanche ou un jour férié légal belge (JoursFeries). Sinon la
-- notification de V994 reste telle quelle, comme l'application l'aurait déposée.
--
-- Ce qu'elle fait, sans rien renuméroter : elle s'applique à la suite de V994.
-- Sous le seul profil demo, sur une base vierge (docs/deploiement.md), ou à la suite de V994.
-- =====================================================================================

CREATE FUNCTION pg_temp.v995_paques(annee int) RETURNS date LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    a int := annee % 19;
    b int := annee / 100;
    c int := annee % 100;
    d int := b / 4;
    e int := b % 4;
    f int := (b + 8) / 25;
    g int := (b - f + 1) / 3;
    h int := (19 * a + b - d - g + 15) % 30;
    i int := c / 4;
    k int := c % 4;
    l int := (32 + 2 * e + 2 * i - h - k) % 7;
    m int := (a + 11 * h + 22 * l) / 451;
BEGIN
    -- Algorithme grégorien anonyme, comme JoursFeries.paques.
    RETURN make_date(annee, (h + l - 7 * m + 114) / 31, ((h + l - 7 * m + 114) % 31) + 1);
END $$;

CREATE FUNCTION pg_temp.v995_ouvrable(jour date) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
    SELECT EXTRACT(ISODOW FROM jour) < 6
       AND to_char(jour, 'MM-DD') NOT IN ('01-01', '05-01', '07-21', '08-15', '11-01', '11-11', '12-25')
       AND jour NOT IN (pg_temp.v995_paques(EXTRACT(YEAR FROM jour)::int) + 1,
                        pg_temp.v995_paques(EXTRACT(YEAR FROM jour)::int) + 39,
                        pg_temp.v995_paques(EXTRACT(YEAR FROM jour)::int) + 50)
$$;

DO $$
DECLARE
    v_marque CONSTANT text := 'demo-v995';
    v_zone   CONSTANT text := 'Europe/Brussels';
    v_cmd    record;
    v_dernier date;
BEGIN
    SELECT c.id, c.numero, c.reference, (c.date_commande AT TIME ZONE v_zone)::date AS jour
      INTO v_cmd
      FROM commande c
     WHERE c.created_by = 'demo-v994' AND c.statut = 'PAYEE'
       AND c.date_remise IS NULL
       AND NOT EXISTS (SELECT 1 FROM intervention i
                        WHERE i.deleted_at IS NULL AND i.statut NOT IN ('ANNULEE', 'PLANIFIEE')
                          AND (i.commande_id = c.id
                               OR EXISTS (SELECT 1 FROM ligne_intervention li JOIN ligne_panier lp
                                             ON lp.id = li.ligne_panier_id
                                           WHERE li.intervention_id = i.id AND lp.commande_id = c.id)))
       AND NOT EXISTS (SELECT 1 FROM ligne_panier lp JOIN rdv_service rs ON rs.ligne_panier_id = lp.id
                         JOIN rdv r ON r.id = rs.rdv_id
                        WHERE lp.commande_id = c.id AND r.deleted_at IS NULL AND r.statut = 'HONORE');
    IF v_cmd.id IS NULL THEN
        RETURN;
    END IF;

    v_dernier := v_cmd.jour + 14;
    WHILE NOT pg_temp.v995_ouvrable(v_dernier) LOOP
        v_dernier := v_dernier + 1;
    END LOOP;
    IF (now() AT TIME ZONE v_zone)::date > v_dernier THEN
        RETURN;
    END IF;

    UPDATE notification
       SET type = 'CRENEAU_PRIS_AVEC_RETRACTATION', valeur_3 = to_char(v_dernier, 'YYYY-MM-DD'),
           updated_by = v_marque
     WHERE type = 'CRENEAU_CHOISI_PRIS' AND corps = v_cmd.numero AND cible_reference = v_cmd.reference;
END $$;

DROP FUNCTION pg_temp.v995_ouvrable(date);
DROP FUNCTION pg_temp.v995_paques(int);
