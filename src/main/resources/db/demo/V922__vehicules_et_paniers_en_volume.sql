-- Véhicules et paniers des membres de V921.
--
-- Pourquoi : les dossiers d'atelier, les rendez-vous et les commandes des migrations
-- suivantes se rattachent à un véhicule et à un panier. Chaque membre confirmé de V921
-- déclare un véhicule après son inscription, un sur quatre un second, et un sur douze
-- retire ce second du parc (vendu). Une inscription jamais confirmée n'a rien : le compte
-- ne s'est jamais connecté.
--
-- Méthode : comme V921, tout dérive du rang du membre, retrouvé par l'ordre des
-- inscriptions (quatre jours d'écart). Marque, modèle et motorisation viennent d'un
-- tableau fixe, l'année et le kilométrage d'une règle sur le rang. Plaques au format belge
-- (2-VLM-NNN et 2-VLN-NNN), numéros de châssis inventés à partir du code constructeur.
--
-- Comptes anonymisés : un seul véhicule, qui a un historique d'atelier (deux rendez-vous
-- honorés, V923), donc gardé et anonymisé comme le fait SuppressionCompteService, plaque
-- ANON-<id>, châssis et kilométrage effacés, véhicule inactif. Un second véhicule sans
-- historique aurait été supprimé à l'anonymisation.
--
-- Paniers : le panier naît au premier ajout et ne disparaît plus, les lignes passent à la
-- commande à la conversion (PanierService, LignePanier.rattacherA). Chaque membre
-- confirmé en a un, comme chaque membre de V915, dont le panier date du lendemain de son
-- avis. Un membre actif sur sept a laissé une pièce dans son panier, au prix figé du jour
-- de l'ajout, qui est celui du catalogue de la graine.

DO $$
DECLARE
    v_marque      CONSTANT text := 'demo-v922';
    v_annee_cours CONSTANT int  := EXTRACT(YEAR FROM now() AT TIME ZONE 'Europe/Brussels')::int;

    c_modeles CONSTANT text[][] := ARRAY[
        ['Volkswagen', 'Golf', 'DIESEL', 'WVW'], ['Volkswagen', 'T-Roc', 'ESSENCE', 'WVG'],
        ['Peugeot', '308', 'ESSENCE', 'VF3'], ['Peugeot', '2008', 'HYBRIDE', 'VF3'],
        ['Renault', 'Clio', 'ESSENCE', 'VF1'], ['Renault', 'Mégane', 'DIESEL', 'VF1'],
        ['Citroën', 'C4', 'DIESEL', 'VF7'], ['Toyota', 'Corolla', 'HYBRIDE', 'SB1'],
        ['Toyota', 'Aygo', 'ESSENCE', 'JTD'], ['BMW', 'Série 3', 'DIESEL', 'WBA'],
        ['Audi', 'A3', 'ESSENCE', 'WAU'], ['Mercedes-Benz', 'Classe A', 'ESSENCE', 'WDD'],
        ['Skoda', 'Fabia', 'ESSENCE', 'TMB'], ['Kia', 'Niro', 'HYBRIDE', 'KNA'],
        ['Hyundai', 'i20', 'ESSENCE', 'NLH'], ['Tesla', 'Model 3', 'ELECTRIQUE', '5YJ'],
        ['Renault', 'Zoé', 'ELECTRIQUE', 'VF1'], ['Dacia', 'Duster', 'GPL', 'UU1'],
        ['Ford', 'Fiesta', 'ESSENCE', 'WF0'], ['Opel', 'Astra', 'DIESEL', 'W0V'],
        ['Fiat', 'Panda', 'ESSENCE', 'ZFA'], ['Volvo', 'XC40', 'HYBRIDE', 'YV1']];

    m             RECORD;
    v_fin         timestamptz;
    v_duree       interval;
    v_indice      int;
    v_annee       int;
    v_vehicule    bigint;
    v_declare     timestamptz;
    v_panier      bigint;
    v_piece       RECORD;
BEGIN
    FOR m IN
        SELECT u.id, u.email, u.statut, u.created_at, u.anonymise_le,
               row_number() OVER (ORDER BY u.created_at)::int AS rang,
               (SELECT max(h.horodatage) FROM historique_statut_utilisateur h
                 WHERE h.utilisateur_id = u.id AND h.statut_apres = 'SUSPENDU') AS suspendu_le
          FROM utilisateur u
         WHERE u.created_by = 'demo-v921'
         ORDER BY u.created_at
    LOOP
        CONTINUE WHEN m.statut = 'EN_ATTENTE_VALIDATION';

        v_fin := CASE m.statut WHEN 'SUPPRIME' THEN m.anonymise_le
                               WHEN 'SUSPENDU' THEN m.suspendu_le
                               ELSE now() END;
        v_duree := v_fin - m.created_at;

        FOR k IN 1..(CASE WHEN m.rang % 4 = 0 AND m.statut <> 'SUPPRIME' THEN 2 ELSE 1 END) LOOP
            v_indice  := 1 + (m.rang * 3 + k * 7) % 22;
            v_annee   := 2012 + (m.rang * 5 + k * 3) % 13;
            v_declare := CASE k WHEN 1 THEN m.created_at + make_interval(days => 2 + m.rang % 5, hours => 3)
                                ELSE m.created_at + v_duree * 0.25 END;

            INSERT INTO vehicule (reference, membre_id, plaque, marque, modele, motorisation, annee, kilometrage,
                                  numero_chassis, actif, created_at, updated_at, created_by, updated_by,
                                  deleted_at, deleted_by)
            VALUES (md5(v_marque || '-vehicule-' || m.rang || '-' || k)::uuid, m.id,
                    CASE k WHEN 1 THEN '2-VLM-' ELSE '2-VLN-' END || lpad(m.rang::text, 3, '0'),
                    c_modeles[v_indice][1], c_modeles[v_indice][2], c_modeles[v_indice][3], v_annee,
                    greatest(800, (v_annee_cours - v_annee) * (8000 + (m.rang * 389 + k * 97) % 10000)),
                    c_modeles[v_indice][4] || 'ZZZ9V' || lpad((m.rang * 10 + k)::text, 9, '0'),
                    TRUE, v_declare, v_declare, v_marque, v_marque,
                    CASE WHEN k = 2 AND m.rang % 12 = 0 THEN m.created_at + v_duree * 0.65 END,
                    CASE WHEN k = 2 AND m.rang % 12 = 0 THEN m.email END)
            RETURNING id INTO v_vehicule;

            IF m.statut = 'SUPPRIME' THEN
                UPDATE vehicule
                   SET plaque = 'ANON-' || v_vehicule, numero_chassis = NULL, kilometrage = NULL, actif = FALSE,
                       updated_at = m.anonymise_le
                 WHERE id = v_vehicule;
            END IF;
        END LOOP;

        INSERT INTO panier (reference, membre_id, created_at, updated_at, created_by, updated_by)
        VALUES (md5(v_marque || '-panier-' || m.rang)::uuid, m.id,
                m.created_at + make_interval(days => 3 + m.rang % 6, hours => 5),
                m.created_at + make_interval(days => 3 + m.rang % 6, hours => 5), v_marque, v_marque)
        RETURNING id INTO v_panier;

        IF m.statut = 'ACTIF' AND m.rang % 7 = 0 THEN
            SELECT id, libelle, prix_htva, taux_tva INTO STRICT v_piece
              FROM piece
             WHERE actif AND deleted_at IS NULL AND quantite_stock > 0
             ORDER BY id
             OFFSET (m.rang * 5) % 40
             LIMIT 1;

            INSERT INTO ligne_panier (panier_id, piece_id, libelle_fige, quantite, prix_unitaire_htva, taux_tva,
                                      created_at, updated_at, created_by, updated_by)
            VALUES (v_panier, v_piece.id, v_piece.libelle, 1 + m.rang % 2, v_piece.prix_htva, v_piece.taux_tva,
                    now() - make_interval(days => 1 + m.rang % 9), now() - make_interval(days => 1 + m.rang % 9),
                    v_marque, v_marque);
        END IF;
    END LOOP;

    -- Membres de V915 : panier ouvert le lendemain de leur avis.
    INSERT INTO panier (reference, membre_id, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-panier-v915-' || a.membre_id)::uuid, a.membre_id,
           a.date_depot + interval '1 day', a.date_depot + interval '1 day', v_marque, v_marque
      FROM avis a
      JOIN utilisateur u ON u.id = a.membre_id
     WHERE u.email <> 'marie.dupont@demo.test'
       AND NOT EXISTS (SELECT 1 FROM panier p WHERE p.membre_id = a.membre_id AND p.deleted_at IS NULL);
END $$;
