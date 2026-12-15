-- =====================================================================================
-- Jeu de données de démonstration (seed data) : dossiers crédibles, gestes du garage dans
-- ses heures, champs d'audit à la date métier, et un paiement arrivé sur incident.
--
-- Pourquoi, constaté à la deuxième répétition de la bascule :
--   - l'historique des dossiers montrait le garage à l'œuvre le dimanche, à 6 h ou à 20 h :
--     V927 ouvre ses dossiers de commande à l'heure du paiement, le soir comme le dimanche,
--     et V900 date ses dossiers à quelques heures du déploiement.
--   - les dossiers de V900 et quarante-quatre lignes de leur historique gardaient l'instant
--     du déploiement comme date de création, et la liste des dossiers ouverts, triée par
--     cette date, sortait dans le désordre.
--   - Marie avait deux dossiers ouverts sur chaque voiture, dont un « planifié » sans
--     rendez-vous : la Golf en cours et en attente de son accord pour le même remplacement
--     de plaquettes, la Clio planifiée pour une vidange et suspendue pour une batterie.
--
-- Ce qu'elle fait, sans rien renuméroter : elle s'applique à la suite de V993 sur une base
-- qui porte déjà le jeu de données.
--   1. Dossiers de Marie : sur chaque voiture, le dossier le plus avancé reste ouvert, les
--      autres sont annulés par le garage avec leur raison. La vidange de la Clio passe sur
--      le rendez-vous qu'elle a demandé pour cette voiture.
--   2. Historique des dossiers : chaque geste du garage tombe dans une plage d'ouverture
--      (plage_ouverture), chaque geste du client entre 7 h et 22 h. Un geste hors de ces
--      heures passe à la première heure permise, et repousse les suivants du même dossier.
--      Un dossier facturé ne bouge pas : sa clôture fixe la date de sa facture.
--   3. Champs d'audit à la date métier : création d'un dossier à sa première ligne
--      d'historique, création d'une ligne d'historique, d'une notification, d'un message, d'un
--      consentement, d'un avis ou d'un événement de compte à l'instant qu'il décrit. Les
--      numéros de dossier ne changent pas : ceux de V900, attribués au déploiement, ne
--      suivent plus l'ordre des dates. Un numéro de dossier n'est pas une suite légale.
--   4. Un paiement arrivé sur incident : la commande d'une cliente, payée par Bancontact
--      trente-cinq minutes après qu'un autre client a réservé le créneau qu'elle avait
--      choisi, alors que la retenue de ce créneau (V993) avait expiré. La notification du
--      prestataire, en retard, est la seule façon d'arriver là quand la retenue couvre la
--      vie d'un paiement chez Mollie. La prestation reste payée et à planifier, la cliente
--      est prévenue, le garage voit le badge « Créneau choisi perdu ».
--
-- Sous le seul profil demo, sur une base vierge (docs/deploiement.md), ou à la suite de V993.
-- =====================================================================================

CREATE FUNCTION pg_temp.v994_ouvert(t timestamptz) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS (SELECT 1 FROM plage_ouverture p
                    WHERE p.actif AND p.deleted_at IS NULL
                      AND p.jour_semaine = EXTRACT(ISODOW FROM t AT TIME ZONE 'Europe/Brussels')
                      AND (t AT TIME ZONE 'Europe/Brussels')::time >= p.heure_debut
                      AND (t AT TIME ZONE 'Europe/Brussels')::time < p.heure_fin)
$$;

CREATE FUNCTION pg_temp.v994_heure_du_client(t timestamptz) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT (t AT TIME ZONE 'Europe/Brussels')::time BETWEEN time '07:00' AND time '22:00'
$$;

-- Première heure d'ouverture à partir de t, plus quelques minutes tirées du rang.
CREATE FUNCTION pg_temp.v994_ouverture_suivante(t timestamptz, minutes int) RETURNS timestamptz
LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_jour date := (t AT TIME ZONE 'Europe/Brussels')::date;
    p      record;
    c      timestamptz;
BEGIN
    IF pg_temp.v994_ouvert(t) THEN
        RETURN t;
    END IF;
    FOR k IN 0..14 LOOP
        FOR p IN SELECT heure_debut FROM plage_ouverture
                  WHERE actif AND deleted_at IS NULL AND jour_semaine = EXTRACT(ISODOW FROM v_jour + k)
                  ORDER BY heure_debut LOOP
            c := ((v_jour + k) + p.heure_debut) AT TIME ZONE 'Europe/Brussels';
            IF c > t THEN
                RETURN c + make_interval(mins => minutes);
            END IF;
        END LOOP;
    END LOOP;
    RAISE EXCEPTION 'aucune heure d''ouverture après %', t;
END $$;

-- Dernière heure d'ouverture jusqu'à t, quelques minutes avant la fermeture.
CREATE FUNCTION pg_temp.v994_ouverture_precedente(t timestamptz, minutes int) RETURNS timestamptz
LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_jour date := (t AT TIME ZONE 'Europe/Brussels')::date;
    p      record;
    c      timestamptz;
BEGIN
    IF pg_temp.v994_ouvert(t) THEN
        RETURN t;
    END IF;
    FOR k IN 0..14 LOOP
        FOR p IN SELECT heure_fin FROM plage_ouverture
                  WHERE actif AND deleted_at IS NULL AND jour_semaine = EXTRACT(ISODOW FROM v_jour - k)
                  ORDER BY heure_fin DESC LOOP
            c := ((v_jour - k) + p.heure_fin) AT TIME ZONE 'Europe/Brussels';
            IF c <= t THEN
                RETURN c - make_interval(mins => 1 + minutes);
            END IF;
        END LOOP;
    END LOOP;
    RAISE EXCEPTION 'aucune heure d''ouverture avant %', t;
END $$;

DO $$
DECLARE
    v_zone       CONSTANT text := 'Europe/Brussels';
    v_marque     CONSTANT text := 'demo-v994';
    v_maintenant CONSTANT timestamptz := now();
    v_admin      bigint;
    d            record;
    h            record;
    g            record;
    v_garde      record;
    v_t          timestamptz;
    v_precedent  timestamptz;
    v_motif      text;
    v_rdv        bigint;
    v_r          record;
    v_membre     record;
    v_service    record;
    v_cmd        bigint;
    v_commande   timestamptz;
    v_paye       timestamptz;
    v_exercice   smallint;
    v_numero     int;
    v_langue     text;
    v_tvac       numeric;
    v_htva       numeric;
BEGIN
    SELECT id INTO STRICT v_admin FROM utilisateur WHERE email = 'admin@bielle-bleue.test';

    -- 1. Dossiers de Marie : le plus avancé de chaque voiture reste ouvert, les autres sont
    --    annulés par le garage, dans ses heures, après leur dernier geste.
    FOR d IN
        SELECT i.id, i.numero, i.statut, i.vehicule_id, v.plaque,
               (SELECT max(x.horodatage) FROM historique_statut_intervention x WHERE x.intervention_id = i.id) AS dernier,
               i.created_at
          FROM intervention i JOIN vehicule v ON v.id = i.vehicule_id
         WHERE i.created_by = 'demo' AND i.statut NOT IN ('TERMINEE', 'ANNULEE')
         ORDER BY i.vehicule_id, i.id
    LOOP
        SELECT i.id, i.numero INTO v_garde
          FROM intervention i
         WHERE i.created_by = 'demo' AND i.vehicule_id = d.vehicule_id AND i.statut NOT IN ('TERMINEE', 'ANNULEE')
         ORDER BY CASE i.statut WHEN 'ATTENTE_VALIDATION_MEMBRE' THEN 1 WHEN 'SUSPENDUE' THEN 2
                                WHEN 'EN_COURS' THEN 3 ELSE 4 END, i.id
         LIMIT 1;
        CONTINUE WHEN v_garde.id = d.id;

        v_motif := CASE d.statut
            WHEN 'PLANIFIEE' THEN 'Prestation reportée au rendez-vous demandé par la cliente pour ce véhicule, '
                                  || 'le dossier ' || v_garde.numero || ' restant ouvert en attendant.'
            ELSE 'Dossier ouvert en double pour les mêmes travaux, suivis dans le dossier ' || v_garde.numero || '.'
        END;
        v_t := pg_temp.v994_ouverture_suivante(greatest(coalesce(d.dernier, d.created_at), d.created_at)
                                               + interval '10 minutes', 5);
        IF v_t >= v_maintenant THEN
            v_t := pg_temp.v994_ouverture_precedente(v_maintenant, 5);
        END IF;
        IF v_t <= coalesce(d.dernier, d.created_at) THEN
            RAISE EXCEPTION 'dossier % : aucune heure d''ouverture pour l''annuler', d.numero;
        END IF;

        INSERT INTO historique_statut_intervention (intervention_id, statut_avant, statut_apres, horodatage, auteur_id,
                                                    motif, created_at, updated_at, created_by, updated_by)
        VALUES (d.id, d.statut, 'ANNULEE', v_t, v_admin, v_motif, v_t, v_t, v_marque, v_marque);
        UPDATE intervention i
           SET statut = 'ANNULEE', commentaire_admin = v_motif,
               version = (SELECT count(*) - 1 FROM historique_statut_intervention x WHERE x.intervention_id = i.id),
               updated_at = v_t, updated_by = v_marque
         WHERE i.id = d.id;

        -- La prestation reportée passe sur le rendez-vous demandé pour ce véhicule, s'il n'en
        -- porte encore aucune.
        IF d.statut = 'PLANIFIEE' THEN
            SELECT r.id INTO v_rdv
              FROM rdv r
             WHERE r.created_by = 'demo' AND r.vehicule_id = d.vehicule_id AND r.statut IN ('EN_ATTENTE', 'CONFIRME')
               AND NOT EXISTS (SELECT 1 FROM rdv_service s WHERE s.rdv_id = r.id)
             ORDER BY r.debut
             LIMIT 1;
            IF v_rdv IS NOT NULL THEN
                INSERT INTO rdv_service (rdv_id, service_id, quantite, prix_unitaire_htva, taux_tva,
                                         created_at, updated_at, created_by, updated_by)
                SELECT v_rdv, l.service_id, l.quantite, l.prix_unitaire_htva, l.taux_tva,
                       r.created_at, r.created_at, v_marque, v_marque
                  FROM ligne_intervention l JOIN rdv r ON r.id = v_rdv
                 WHERE l.intervention_id = d.id AND l.service_id IS NOT NULL AND NOT l.ajoutee_en_cours;
            END IF;
        END IF;
    END LOOP;

    -- 2. Historique des dossiers : gestes du garage dans ses heures d'ouverture, gestes du
    --    client entre 7 h et 22 h, chaque ligne au moins une minute après la précédente.
    CREATE TEMP TABLE v994_historique (id bigint, intervention bigint, ancien timestamptz, nouveau timestamptz)
        ON COMMIT DROP;
    FOR d IN
        SELECT DISTINCT i.id, i.numero, EXISTS (SELECT 1 FROM facture f WHERE f.intervention_id = i.id) AS facture
          FROM intervention i
          JOIN historique_statut_intervention x ON x.intervention_id = i.id
          JOIN utilisateur u ON u.id = x.auteur_id
         WHERE (u.type_utilisateur = 'ADMINISTRATEUR' AND NOT pg_temp.v994_ouvert(x.horodatage))
            OR (u.type_utilisateur = 'MEMBRE' AND NOT pg_temp.v994_heure_du_client(x.horodatage))
    LOOP
        v_precedent := NULL;
        FOR h IN
            SELECT x.id, x.horodatage, x.statut_apres, u.type_utilisateur
              FROM historique_statut_intervention x JOIN utilisateur u ON u.id = x.auteur_id
             WHERE x.intervention_id = d.id
             ORDER BY x.horodatage, x.id
        LOOP
            v_t := greatest(h.horodatage, v_precedent + interval '1 minute');
            IF h.type_utilisateur = 'ADMINISTRATEUR' AND NOT pg_temp.v994_ouvert(v_t) THEN
                -- Un dossier ouvert hors des heures l'est à l'ouverture même : le dossier
                -- suivant, né d'un rendez-vous, s'ouvre cinq minutes après son début, et
                -- l'ordre des numéros, attribués à l'ouverture, ne bouge pas.
                v_t := pg_temp.v994_ouverture_suivante(v_t,
                        CASE WHEN h.statut_apres = 'PLANIFIEE' THEN 0 ELSE (h.id % 30)::int END);
            ELSIF h.type_utilisateur = 'MEMBRE' AND NOT pg_temp.v994_heure_du_client(v_t) THEN
                v_t := CASE WHEN (v_t AT TIME ZONE v_zone)::time < time '07:00'
                            THEN (((v_t AT TIME ZONE v_zone)::date + time '07:00') AT TIME ZONE v_zone)
                            ELSE ((((v_t AT TIME ZONE v_zone)::date + 1) + time '07:00') AT TIME ZONE v_zone) END
                       + make_interval(mins => (h.id % 30)::int);
            END IF;
            IF v_t <> h.horodatage THEN
                IF d.facture AND h.statut_apres = 'TERMINEE' THEN
                    RAISE EXCEPTION 'dossier facturé % : sa clôture tomberait hors des heures', d.numero;
                END IF;
                IF v_t >= v_maintenant THEN
                    RAISE EXCEPTION 'dossier % : le geste du % passerait après le déploiement', d.numero, h.horodatage;
                END IF;
                INSERT INTO v994_historique VALUES (h.id, d.id, h.horodatage, v_t);
            END IF;
            v_precedent := v_t;
        END LOOP;
    END LOOP;

    UPDATE historique_statut_intervention x
       SET horodatage = n.nouveau, updated_by = v_marque
      FROM v994_historique n WHERE n.id = x.id;
    -- Début et fin réels suivent la première mise en cours et la clôture déplacées.
    UPDATE intervention i
       SET debut_reel = (SELECT min(x.horodatage) FROM historique_statut_intervention x
                          WHERE x.intervention_id = i.id AND x.statut_apres = 'EN_COURS'),
           fin_reelle = CASE WHEN i.statut = 'TERMINEE'
                             THEN (SELECT max(x.horodatage) FROM historique_statut_intervention x
                                    WHERE x.intervention_id = i.id AND x.statut_apres = 'TERMINEE') END,
           updated_by = v_marque
     WHERE i.id IN (SELECT intervention FROM v994_historique) AND i.debut_reel IS NOT NULL;
    UPDATE notification n
       SET date_envoi = i.fin_reelle, created_at = i.fin_reelle,
           date_lecture = CASE WHEN n.date_lecture IS NOT NULL
                               THEN least(greatest(n.date_lecture, i.fin_reelle + interval '10 minutes'), v_maintenant) END,
           updated_by = v_marque
      FROM intervention i
     WHERE i.id IN (SELECT intervention FROM v994_historique) AND n.type = 'INTERVENTION_TERMINEE'
       AND n.corps = i.numero AND i.fin_reelle IS NOT NULL AND n.date_envoi <> i.fin_reelle;

    -- 3. Champs d'audit à la date métier.
    UPDATE historique_statut_intervention
       SET created_at = horodatage, updated_at = horodatage
     WHERE created_at <> horodatage OR updated_at <> horodatage;

    UPDATE intervention i
       SET created_at = x.premier,
           updated_at = greatest(x.dernier, x.premier),
           updated_by = v_marque
      FROM (SELECT intervention_id, min(horodatage) AS premier, max(horodatage) AS dernier
              FROM historique_statut_intervention GROUP BY intervention_id) x
     WHERE x.intervention_id = i.id AND (i.created_at <> x.premier OR i.updated_at < x.dernier);

    -- Lignes d'un dossier créées après sa clôture, à l'instant du déploiement : celles du
    -- devis à l'ouverture du dossier, les ajouts à leur soumission au client.
    UPDATE ligne_intervention l
       SET created_at = coalesce(CASE WHEN l.ajoutee_en_cours THEN
                            (SELECT min(x.horodatage) FROM historique_statut_intervention x
                              WHERE x.intervention_id = i.id AND x.statut_apres = 'ATTENTE_VALIDATION_MEMBRE') END,
                            coalesce(i.debut_reel, i.created_at)),
           updated_at = coalesce(CASE WHEN l.ajoutee_en_cours THEN
                            (SELECT min(x.horodatage) FROM historique_statut_intervention x
                              WHERE x.intervention_id = i.id AND x.statut_apres = 'ATTENTE_VALIDATION_MEMBRE') END,
                            coalesce(i.debut_reel, i.created_at)),
           updated_by = v_marque
      FROM intervention i
     WHERE i.id = l.intervention_id AND l.created_at > coalesce(i.fin_reelle, i.updated_at) + interval '1 minute';

    UPDATE notification SET created_at = date_envoi WHERE date_envoi IS NOT NULL AND created_at <> date_envoi;
    UPDATE notification SET updated_at = greatest(created_at, coalesce(date_lecture, created_at))
     WHERE updated_at <> greatest(created_at, coalesce(date_lecture, created_at));
    UPDATE message SET created_at = date_envoi WHERE created_at <> date_envoi;
    UPDATE consentement SET created_at = date_consentement, updated_at = date_consentement
     WHERE created_at <> date_consentement;
    UPDATE avis SET created_at = date_depot WHERE created_at <> date_depot;
    UPDATE historique_modification_compte SET created_at = horodatage, updated_at = horodatage
     WHERE created_at <> horodatage;
    UPDATE historique_statut_utilisateur SET created_at = horodatage, updated_at = horodatage
     WHERE created_at <> horodatage;
    UPDATE evenement_securite_compte SET created_at = horodatage, updated_at = horodatage
     WHERE created_at <> horodatage;
    UPDATE rdv_service s SET created_at = r.created_at, updated_at = r.created_at
      FROM rdv r WHERE r.id = s.rdv_id AND s.created_at > r.created_at + interval '1 minute' AND s.ligne_panier_id IS NULL;

    -- 4. Paiement arrivé sur incident. Le créneau perdu est celui d'un rendez-vous à venir pris
    --    par un autre client dans la journée, entre 10 h et 21 h, après la dernière facture :
    --    la commande se place deux heures avant, sa facture trente-cinq minutes après, et les
    --    deux numéros suivent les derniers de leur suite, sans rien renuméroter.
    SELECT r.id, r.debut, r.poste_id, r.created_at, r.membre_id INTO v_r
      FROM rdv r
     WHERE r.statut IN ('EN_ATTENTE', 'CONFIRME') AND r.debut > v_maintenant + interval '2 days'
       AND (r.created_at AT TIME ZONE v_zone)::time BETWEEN time '10:00' AND time '21:00'
       AND r.created_at > (SELECT max(date_emission) FROM facture) + interval '2 hours'
       AND r.created_at > (SELECT max(date_commande) FROM commande) + interval '2 hours 5 minutes'
       AND r.created_at < v_maintenant - interval '1 hour'
     ORDER BY r.created_at DESC, r.id
     LIMIT 1;
    IF v_r.id IS NULL THEN
        RAISE EXCEPTION 'aucun rendez-vous pour le paiement arrivé sur incident';
    END IF;

    SELECT u.id, u.langue, u.prenom, u.nom, u.rue, u.numero_rue, u.code_postal, u.localite, u.pays,
           v.id AS vehicule, v.plaque, v.numero_chassis
      INTO STRICT v_membre
      FROM utilisateur u JOIN vehicule v ON v.membre_id = u.id AND v.actif AND v.deleted_at IS NULL
     WHERE u.created_by = 'demo-v921' AND u.statut = 'ACTIF' AND u.anonymise_le IS NULL AND u.rue IS NOT NULL
       AND u.id <> v_r.membre_id AND v.numero_chassis IS NOT NULL
     ORDER BY u.id, v.id
     LIMIT 1;
    SELECT * INTO STRICT v_service FROM service WHERE code = 'VIDANGE_STD';

    -- Montants comme V927 : TVAC arrondi au cent, base tirée du TVAC, TVA la différence.
    v_tvac := round(v_service.prix_htva * (1 + round(v_service.taux_tva / 100, 4)), 2);
    v_htva := round(v_tvac / (1 + round(v_service.taux_tva / 100, 4)), 2);
    v_commande := v_r.created_at - interval '2 hours';
    v_paye := v_r.created_at + interval '35 minutes';
    v_langue := CASE WHEN v_membre.langue = 'nl' THEN 'nl' ELSE 'fr' END;
    v_exercice := EXTRACT(YEAR FROM v_commande AT TIME ZONE v_zone)::smallint;
    SELECT coalesce(max(substring(numero FROM 10)::int), 0) + 1 INTO v_numero
      FROM commande WHERE substring(numero FROM 5 FOR 4)::smallint = v_exercice;

    INSERT INTO commande (reference, numero, membre_id, statut, montant_htva, montant_tva, montant_tvac,
                          date_commande, date_paiement, rupture_a_honorer, renonciation_vi53, langue_document,
                          created_at, updated_at, created_by, updated_by)
    VALUES (md5(v_marque || '-commande')::uuid, 'CMD-' || v_exercice || '-' || lpad(v_numero::text, 4, '0'),
            v_membre.id, 'PAYEE', v_htva, v_tvac - v_htva, v_tvac,
            v_commande, v_paye, FALSE, TRUE, v_langue, v_commande, v_paye, v_marque, v_marque)
    RETURNING id INTO v_cmd;
    INSERT INTO compteur_commande (exercice, dernier_numero) VALUES (v_exercice, v_numero)
    ON CONFLICT (exercice) DO UPDATE SET dernier_numero = greatest(compteur_commande.dernier_numero, excluded.dernier_numero);

    INSERT INTO ligne_panier (commande_id, service_id, libelle_fige, quantite, prix_unitaire_htva, taux_tva,
                              vehicule_id, vehicule_plaque, vehicule_chassis, creneau_choisi,
                              created_at, updated_at, created_by, updated_by)
    VALUES (v_cmd, v_service.id,
            CASE WHEN v_langue = 'nl' THEN coalesce(v_service.libelle_nl, v_service.libelle) ELSE v_service.libelle END,
            1, v_service.prix_htva, v_service.taux_tva, v_membre.vehicule, v_membre.plaque, v_membre.numero_chassis,
            v_r.debut, v_commande - interval '12 minutes', v_commande, v_marque, v_marque);

    INSERT INTO consentement (utilisateur_id, type_document, version_acceptee, accorde, date_consentement,
                              adresse_ip, commande_id, created_at, updated_at, created_by, updated_by)
    SELECT v_membre.id, t.type_document, v.version, TRUE, v_commande, '198.51.100.99', v_cmd,
           v_commande, v_commande, v_marque, v_marque
      FROM (VALUES ('CGV'), ('RENONCIATION_RETRACTATION')) AS t(type_document)
      CROSS JOIN LATERAL (SELECT version FROM version_document
                           WHERE type_document = t.type_document AND langue = 'fr' AND date_effet <= v_commande
                           ORDER BY date_effet DESC, version DESC LIMIT 1) v;

    -- La retenue du clic, expirée avant que l'autre client ne prenne le créneau.
    INSERT INTO retenue_creneau (commande_id, vehicule_id, membre_id, poste_id, debut, fin, expire_le,
                                 liberee_le, motif_liberation, created_at, updated_at, created_by, updated_by)
    VALUES (v_cmd, v_membre.vehicule, v_membre.id, v_r.poste_id, v_r.debut,
            v_r.debut + make_interval(mins => v_service.duree_minutes),
            v_commande + interval '65 minutes', v_r.created_at, 'EXPIREE',
            v_commande, v_r.created_at, v_marque, v_marque);

    INSERT INTO paiement (reference, commande_id, reference_mollie, cle_idempotence, montant, devise, methode, statut,
                          date_initiation, date_finalisation, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-paiement')::uuid, v_cmd, 'demo_tr_v994_1', md5(v_marque || '-idem'), montant_tvac, 'EUR',
           'bancontact', 'REUSSI', v_commande + interval '1 minute', v_paye,
           v_commande + interval '1 minute', v_paye, v_marque, v_marque
      FROM commande WHERE id = v_cmd;

    v_exercice := EXTRACT(YEAR FROM v_paye AT TIME ZONE v_zone)::smallint;
    INSERT INTO facture (reference, numero, exercice, sequence_annuelle, commande_id, membre_id, montant_htva,
                         montant_tva, montant_tvac, taux_tva_applique, date_emission, client_prenom, client_nom,
                         client_rue, client_numero_rue, client_code_postal, client_localite, client_pays,
                         langue_document, created_at, updated_at, created_by, updated_by)
    SELECT md5(v_marque || '-facture')::uuid,
           v_exercice || '-' || lpad((coalesce(cf.dernier_numero, 0) + 1)::text, 4, '0'), v_exercice,
           coalesce(cf.dernier_numero, 0) + 1, c.id, v_membre.id, c.montant_htva, c.montant_tva, c.montant_tvac,
           v_service.taux_tva, v_paye, v_membre.prenom, v_membre.nom, v_membre.rue, v_membre.numero_rue,
           v_membre.code_postal, v_membre.localite, coalesce(v_membre.pays, 'Belgique'), v_langue,
           v_paye, v_paye, v_marque, v_marque
      FROM commande c LEFT JOIN compteur_facture cf ON cf.exercice = v_exercice
     WHERE c.id = v_cmd;
    INSERT INTO compteur_facture (exercice, dernier_numero, updated_at, updated_by)
    SELECT exercice, max(sequence_annuelle), v_maintenant, v_marque FROM facture GROUP BY exercice
    ON CONFLICT (exercice) DO UPDATE
        SET dernier_numero = greatest(compteur_facture.dernier_numero, excluded.dernier_numero),
            updated_at = excluded.updated_at, updated_by = excluded.updated_by;

    -- Notifications de la cliente, comme l'application les dépose : paiement reçu, puis
    -- créneau perdu, qui nomme le véhicule. Non lues : elles datent de la veille au plus.
    INSERT INTO notification (membre_id, type, titre, corps, valeur_2, statut, canal, date_envoi,
                              cible_type, cible_reference, created_at, updated_at, created_by, updated_by)
    SELECT v_membre.id, n.type, n.titre, c.numero, n.valeur_2, 'NON_LUE', 'APPLICATION', n.envoi,
           'COMMANDE', c.reference, n.envoi, n.envoi, v_marque, v_marque
      FROM commande c
      CROSS JOIN (VALUES ('COMMANDE_PAYEE', 'Commande payée', NULL, v_paye),
                         ('CRENEAU_CHOISI_PRIS', 'Créneau choisi indisponible',
                          (SELECT marque || ' ' || modele || ' (' || plaque || ')' FROM vehicule WHERE id = v_membre.vehicule),
                          v_paye + interval '1 minute')) AS n(type, titre, valeur_2, envoi)
     WHERE c.id = v_cmd;
END $$;

DROP FUNCTION pg_temp.v994_ouverture_precedente(timestamptz, int);
DROP FUNCTION pg_temp.v994_ouverture_suivante(timestamptz, int);
DROP FUNCTION pg_temp.v994_heure_du_client(timestamptz);
DROP FUNCTION pg_temp.v994_ouvert(timestamptz);
