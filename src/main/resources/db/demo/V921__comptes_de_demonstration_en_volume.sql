-- Comptes de démonstration en volume : 95 membres de plus, inscrits sur quinze mois.
--
-- Pourquoi : quinze comptes ne montraient ni la recherche du back-office, ni la pagination,
-- ni un journal de compte qui ait vécu. Le volume de démonstration porte chaque table
-- métier à cent lignes au moins sur quinze mois, et les comptes viennent en premier :
-- véhicules, rendez-vous, commandes et avis des migrations suivantes s'y rattachent.
--
-- Méthode : tout dérive du rang du membre (1 à 95), sans random(). Prénom, nom, langue,
-- adresse et statut sortent de tableaux fixes indexés par le rang, et chaque ligne de
-- journal d'une règle sur le rang. GraineDemonstrationIT refait le compte en Java à
-- partir des mêmes règles. Les dates sont relatives à now(), comme dans V900 et V915.
-- L'origine est minuit à Bruxelles, quinze mois avant le jour du lancement, et le membre
-- de rang r s'inscrit 4 (r - 1) jours plus tard. Les événements suivants sont placés à
-- une fraction fixe du temps écoulé entre l'inscription et la fin de l'activité du
-- compte (now(), la suspension ou l'anonymisation).
--
-- Ce que chaque ligne imite, et quel code l'écrit dans l'application :
--   consentement : acceptation des CGV à l'inscription (InscriptionService), choix des
--     cookies de mesure et de marketing (PreferencesCookiesService), version en vigueur
--     à la date de la preuve.
--   historique_statut_utilisateur : suspensions et réactivations par l'administrateur
--     (GestionComptesService), motif obligatoire à la suspension seulement.
--   historique_modification_compte : adresse complétée au profil après l'inscription,
--     qui ne la demande pas (ProfilService), changement de téléphone, de langue et
--     d'adresse de courriel par le titulaire, correction du nom par l'administrateur
--     avec son motif (GestionComptesService.modifierMembre).
--   evenement_securite_compte : mots de passe changés ou réinitialisés, connexions et
--     changements de mot de passe bloqués. Aucun second facteur : seul le back-office
--     l'exige, et son secret se chiffre par une clé que la graine ne connaît pas.
--
-- Cinq comptes anonymisés suivent SuppressionCompteService : adresse
-- anonyme-<id>@supprime.invalid (domaine réservé, RFC 2606), valeurs de l'historique
-- vidées, motif remplacé par le marqueur ANONYMISE, preuves de consentement gardées.
-- Trois comptes suspendus, trois inscriptions jamais confirmées dont le lien a expiré.
-- Adresses de courriel en .test, adresses IP de documentation (RFC 5737), empreinte BCrypt
-- de coût 12 d'un secret jeté, la même que V915 : ces comptes ne se connectent pas.
--
-- Textes légaux (Q-V-5) : CGV-2026-01, COOKIES-2026-01 et VI53-2026-01 prennent effet le
-- 2026-08-24 (V33), alors que l'historique commence quinze mois avant le lancement. Leur
-- date d'effet est avancée au début de l'historique, pour qu'un compte inscrit avant
-- cette date accepte un texte qui existe. Texte, empreinte et version en vigueur ne
-- changent pas. Ce fichier n'est chargé que sous le profil demo : sous prod, les dates
-- restent celles de V33.

DO $$
DECLARE
    v_zone        CONSTANT text        := 'Europe/Brussels';
    v_maintenant  CONSTANT timestamptz := now();
    v_origine     CONSTANT timestamptz :=
        ((date_trunc('day', v_maintenant AT TIME ZONE v_zone) - interval '15 months') AT TIME ZONE v_zone);
    v_empreinte   CONSTANT text := '$2a$12$961JgZHdN4jNeOMupQP3Muk9JMKquj8RTs1e.xP8X8R8V5vjah3US';
    v_marque      CONSTANT text := 'demo-v921';

    -- Vingt prénoms et dix-neuf noms : le couple (r mod 20, r mod 19) ne se répète pas
    -- avant le rang 380, chaque adresse de courriel est donc unique. Aucun nom de V900
    -- ni de V915.
    c_prenoms CONSTANT text[] := ARRAY['Camille', 'Lars', 'Inès', 'Bram', 'Chloé', 'Youssef', 'Emma',
        'Arthur', 'Fatima', 'Noah', 'Léa', 'Wout', 'Manon', 'Rayan', 'Charlotte', 'Jonas', 'Amira',
        'Louis', 'Zoé', 'Pieter'];
    c_langues CONSTANT text[] := ARRAY['fr', 'nl', 'fr', 'nl', 'fr', 'fr', 'nl', 'fr', 'fr', 'en',
        'fr', 'nl', 'fr', 'fr', 'en', 'nl', 'fr', 'fr', 'fr', 'nl'];
    c_noms CONSTANT text[] := ARRAY['Lambert', 'Maes', 'Jacobs', 'Willems', 'Goossens', 'Lejeune',
        'Leclercq', 'Simon', 'Laurent', 'Martin', 'Vermeulen', 'De Smet', 'Hermans', 'Bertrand',
        'El Idrissi', 'Renard', 'Michiels', 'Collard', 'Delvaux'];
    c_rues CONSTANT text[] := ARRAY['Rue de la Station', 'Avenue des Tilleuls', 'Chaussée de Mons',
        'Rue du Moulin', 'Kerkstraat', 'Stationsstraat', 'Rue des Écoles', 'Avenue de la Gare',
        'Rue Haute', 'Dorpsstraat', 'Rue des Fleurs', 'Avenue du Parc'];
    c_codes CONSTANT text[] := ARRAY['1000', '1030', '1040', '1050', '1060', '1070', '1080', '1090',
        '1140', '1150', '1180', '1190', '1200', '1700', '1930'];
    c_localites CONSTANT text[] := ARRAY['Bruxelles', 'Schaerbeek', 'Etterbeek', 'Ixelles',
        'Saint-Gilles', 'Anderlecht', 'Molenbeek-Saint-Jean', 'Jette', 'Evere', 'Woluwe-Saint-Pierre',
        'Uccle', 'Forest', 'Woluwe-Saint-Lambert', 'Dilbeek', 'Zaventem'];
    c_motifs CONSTANT text[] := ARRAY[
        'Trois rendez-vous manqués sans prévenir.',
        'Paiement d''une commande contesté auprès de la banque, en attente de clarification.',
        'Propos injurieux envers le personnel dans la messagerie.',
        'Le membre signale une connexion à son compte qu''il n''a pas faite.',
        'Demande du membre, absent du pays pour plusieurs mois.'];

    c_anonymises CONSTANT int[] := ARRAY[12, 27, 44, 61, 78];
    c_suspendus  CONSTANT int[] := ARRAY[20, 53, 86];
    c_en_attente CONSTANT int[] := ARRAY[93, 94, 95];

    v_admin       bigint;
    v_id          bigint;
    v_prenom      text;
    v_nom         text;
    v_langue      text;
    v_identifiant text;
    v_email       text;
    v_statut      text;
    v_cree        timestamptz;
    v_fin         timestamptz;
    v_duree       interval;
    v_anonyme     boolean;
    v_actif_un_jour boolean;
    v_avait_adresse boolean;
    v_avait_tel   boolean;
    v_rue         text;
    v_numero      text;
    v_code        text;
    v_localite    text;
    v_tel         text;
    v_tel_initial text;
    v_ip          text;
    v_profil      timestamptz;
BEGIN
    UPDATE version_document
       SET date_effet = v_origine - interval '1 day', updated_at = v_maintenant, updated_by = v_marque
     WHERE version IN ('CGV-2026-01', 'COOKIES-2026-01', 'VI53-2026-01')
       AND date_effet > v_origine - interval '1 day';

    SELECT id INTO STRICT v_admin FROM utilisateur WHERE email = 'admin@bielle-bleue.test';

    FOR r IN 1..95 LOOP
        v_prenom := c_prenoms[1 + r % 20];
        v_nom    := c_noms[1 + r % 19];
        v_langue := c_langues[1 + r % 20];
        v_identifiant := lower(translate(v_prenom || '.' || replace(v_nom, ' ', '-'),
                                         'ÉéèêëÏïÎîÖöÔôÜüÛûÇç', 'EeeeeIiIiOoOoUuUuCc'));
        v_statut := CASE
                        WHEN r = ANY (c_anonymises) THEN 'SUPPRIME'
                        WHEN r = ANY (c_suspendus)  THEN 'SUSPENDU'
                        WHEN r = ANY (c_en_attente) THEN 'EN_ATTENTE_VALIDATION'
                        ELSE 'ACTIF'
                    END;
        v_anonyme := v_statut = 'SUPPRIME';
        v_actif_un_jour := v_statut <> 'EN_ATTENTE_VALIDATION';

        v_cree  := v_origine + make_interval(days => (r - 1) * 4, hours => 8 + r % 11, mins => (r * 7) % 60);
        v_duree := v_maintenant - v_cree;
        v_fin   := CASE v_statut
                       WHEN 'SUPPRIME' THEN v_cree + v_duree * 0.9
                       WHEN 'SUSPENDU' THEN v_cree + v_duree * 0.85
                       ELSE v_maintenant
                   END;

        v_avait_adresse := v_actif_un_jour AND r % 3 <> 0;
        v_avait_tel     := v_avait_adresse AND r % 2 = 0;
        v_rue      := c_rues[1 + r % 12];
        v_numero   := ((r * 7) % 120 + 1)::text;
        v_code     := c_codes[1 + r % 15];
        v_localite := c_localites[1 + r % 15];
        v_tel      := '+32 470 01 ' || lpad(r::text, 2, '0') || ' ' || lpad(((r * 37) % 100)::text, 2, '0');
        -- Le numéro donné au profil reste le numéro actuel, sauf pour le membre qui l'a
        -- changé ensuite (r multiple de 5).
        v_tel_initial := CASE WHEN r % 5 = 0
                              THEN '+32 470 02 ' || lpad(r::text, 2, '0') || ' ' || lpad(((r * 53) % 100)::text, 2, '0')
                              ELSE v_tel END;
        v_ip       := '203.0.113.' || (1 + r % 254);
        v_profil   := v_cree + make_interval(days => 1 + r % 5, hours => 2);

        v_id := nextval('utilisateur_id_seq');
        v_email := CASE WHEN v_anonyme THEN 'anonyme-' || v_id || '@supprime.invalid'
                        ELSE v_identifiant || '@demo.test' END;

        INSERT INTO utilisateur (id, reference, type_utilisateur, email, mot_de_passe_hache, nom, prenom,
                                 telephone, rue, numero_rue, code_postal, localite, pays, langue, statut,
                                 email_verifie, email_verifie_le, jeton_verification_hache, jeton_expiration,
                                 derniere_connexion, anonymise_le,
                                 created_at, updated_at, created_by, updated_by)
        VALUES (v_id, md5(v_marque || '-utilisateur-' || r)::uuid, 'MEMBRE', v_email, v_empreinte,
                CASE WHEN v_anonyme THEN 'supprimé' ELSE v_nom END,
                CASE WHEN v_anonyme THEN 'Client' ELSE v_prenom END,
                CASE WHEN v_avait_tel AND NOT v_anonyme THEN v_tel END,
                CASE WHEN v_avait_adresse AND NOT v_anonyme THEN v_rue END,
                CASE WHEN v_avait_adresse AND NOT v_anonyme THEN v_numero END,
                CASE WHEN v_avait_adresse AND NOT v_anonyme THEN v_code END,
                CASE WHEN v_avait_adresse AND NOT v_anonyme THEN v_localite END,
                CASE WHEN v_anonyme THEN U&'\2014' ELSE 'Belgique' END,
                v_langue, v_statut,
                v_statut IN ('ACTIF', 'SUSPENDU'),
                CASE WHEN v_actif_un_jour THEN v_cree + make_interval(mins => 5 + r % 40) END,
                CASE WHEN NOT v_actif_un_jour
                     THEN encode(sha256(convert_to(v_marque || '-jeton-' || r, 'UTF8')), 'hex') END,
                CASE WHEN NOT v_actif_un_jour THEN v_cree + interval '24 hours' END,
                CASE v_statut
                    WHEN 'ACTIF'    THEN v_maintenant - make_interval(days => 1 + r % 20, hours => r % 9)
                    WHEN 'SUSPENDU' THEN v_cree + v_duree * 0.8
                END,
                CASE WHEN v_anonyme THEN v_fin END,
                v_cree,
                CASE WHEN v_statut = 'EN_ATTENTE_VALIDATION' THEN v_cree ELSE v_fin END,
                v_marque, v_marque);

        -- Consentements : CGV à l'inscription, cookies choisis au premier passage pour un
        -- membre sur deux, refus écrits comme les accords.
        INSERT INTO consentement (utilisateur_id, type_document, version_acceptee, accorde,
                                  date_consentement, adresse_ip, created_at, updated_at, created_by, updated_by)
        SELECT v_id, 'CGV', v.version, TRUE, v_cree, v_ip, v_cree, v_cree, v_marque, v_marque
          FROM version_document v
         WHERE v.type_document = 'CGV' AND v.langue = 'fr' AND v.date_effet <= v_cree
         ORDER BY v.date_effet DESC, v.version DESC
         LIMIT 1;

        IF v_actif_un_jour AND r % 2 = 1 THEN
            INSERT INTO consentement (utilisateur_id, type_document, version_acceptee, accorde,
                                      date_consentement, adresse_ip, created_at, updated_at, created_by, updated_by)
            SELECT v_id, t.type_document, v.version, t.accorde, v_cree + interval '2 minutes', v_ip,
                   v_cree + interval '2 minutes', v_cree + interval '2 minutes', v_marque, v_marque
              FROM (VALUES ('COOKIES_ANALYTIQUE', r % 4 = 1), ('COOKIES_MARKETING', r % 8 = 1))
                       AS t(type_document, accorde)
             CROSS JOIN LATERAL (
                 SELECT version FROM version_document
                  WHERE type_document = 'COOKIES' AND langue = 'fr' AND date_effet <= v_cree
                  ORDER BY date_effet DESC, version DESC
                  LIMIT 1) v;
        END IF;

        -- Statuts : une suspension levée pour un membre sur deux, une seconde pour un sur
        -- dix, la suspension en cours des trois comptes suspendus. Aucune ligne pour la
        -- confirmation de l'adresse ni pour l'anonymisation, que l'application ne journalise
        -- pas dans cette table.
        IF v_actif_un_jour AND r % 2 = 0 THEN
            INSERT INTO historique_statut_utilisateur (utilisateur_id, statut_avant, statut_apres, horodatage,
                                                       auteur_id, motif, created_at, updated_at, created_by, updated_by)
            VALUES (v_id, 'ACTIF', 'SUSPENDU', v_cree + v_duree * 0.3, v_admin, c_motifs[1 + (r / 2) % 5],
                    v_cree + v_duree * 0.3, v_cree + v_duree * 0.3, v_marque, v_marque),
                   (v_id, 'SUSPENDU', 'ACTIF', v_cree + v_duree * 0.4, v_admin, NULL,
                    v_cree + v_duree * 0.4, v_cree + v_duree * 0.4, v_marque, v_marque);
        END IF;
        IF v_actif_un_jour AND r % 10 = 0 THEN
            INSERT INTO historique_statut_utilisateur (utilisateur_id, statut_avant, statut_apres, horodatage,
                                                       auteur_id, motif, created_at, updated_at, created_by, updated_by)
            VALUES (v_id, 'ACTIF', 'SUSPENDU', v_cree + v_duree * 0.55, v_admin, c_motifs[1 + (r / 10) % 5],
                    v_cree + v_duree * 0.55, v_cree + v_duree * 0.55, v_marque, v_marque),
                   (v_id, 'SUSPENDU', 'ACTIF', v_cree + v_duree * 0.6, v_admin, NULL,
                    v_cree + v_duree * 0.6, v_cree + v_duree * 0.6, v_marque, v_marque);
        END IF;
        IF v_statut = 'SUSPENDU' THEN
            INSERT INTO historique_statut_utilisateur (utilisateur_id, statut_avant, statut_apres, horodatage,
                                                       auteur_id, motif, created_at, updated_at, created_by, updated_by)
            VALUES (v_id, 'ACTIF', 'SUSPENDU', v_fin, v_admin, c_motifs[1 + r % 5],
                    v_fin, v_fin, v_marque, v_marque);
        END IF;

        -- Modifications du compte. Les valeurs d'un compte anonymisé sont vidées et son
        -- motif remplacé par le marqueur, comme ModificationCompteRepository.effacerValeurs.
        IF v_avait_adresse THEN
            INSERT INTO historique_modification_compte (utilisateur_id, champ, valeur_avant, valeur_apres,
                                                        horodatage, auteur_id, motif,
                                                        created_at, updated_at, created_by, updated_by)
            SELECT v_id, m.champ, NULL, CASE WHEN NOT v_anonyme THEN m.valeur END, v_profil, v_id, NULL,
                   v_profil, v_profil, v_marque, v_marque
              FROM (VALUES (1, 'TELEPHONE', v_tel_initial),
                           (2, 'RUE', v_rue), (3, 'NUMERO_RUE', v_numero),
                           (4, 'CODE_POSTAL', v_code), (5, 'LOCALITE', v_localite)) AS m(ordre, champ, valeur)
             WHERE m.champ <> 'TELEPHONE' OR v_avait_tel
             ORDER BY m.ordre;
        END IF;
        IF v_avait_tel AND r % 5 = 0 THEN
            INSERT INTO historique_modification_compte (utilisateur_id, champ, valeur_avant, valeur_apres,
                                                        horodatage, auteur_id, motif,
                                                        created_at, updated_at, created_by, updated_by)
            VALUES (v_id, 'TELEPHONE',
                    CASE WHEN NOT v_anonyme THEN v_tel_initial END,
                    CASE WHEN NOT v_anonyme THEN v_tel END,
                    v_cree + v_duree * 0.75, v_id, NULL,
                    v_cree + v_duree * 0.75, v_cree + v_duree * 0.75, v_marque, v_marque);
        END IF;
        IF v_actif_un_jour AND r % 11 = 0 THEN
            INSERT INTO historique_modification_compte (utilisateur_id, champ, valeur_avant, valeur_apres,
                                                        horodatage, auteur_id, motif,
                                                        created_at, updated_at, created_by, updated_by)
            VALUES (v_id, 'LANGUE',
                    CASE WHEN NOT v_anonyme THEN CASE WHEN v_langue = 'fr' THEN 'nl' ELSE 'fr' END END,
                    CASE WHEN NOT v_anonyme THEN v_langue END,
                    v_cree + v_duree * 0.5, v_id, NULL,
                    v_cree + v_duree * 0.5, v_cree + v_duree * 0.5, v_marque, v_marque);
        END IF;
        IF v_actif_un_jour AND r % 13 = 0 THEN
            INSERT INTO historique_modification_compte (utilisateur_id, champ, valeur_avant, valeur_apres,
                                                        horodatage, auteur_id, motif,
                                                        created_at, updated_at, created_by, updated_by)
            VALUES (v_id, 'EMAIL',
                    CASE WHEN NOT v_anonyme THEN v_identifiant || '@ancienne-adresse.test' END,
                    CASE WHEN NOT v_anonyme THEN v_email END,
                    v_cree + v_duree * 0.7, v_id, NULL,
                    v_cree + v_duree * 0.7, v_cree + v_duree * 0.7, v_marque, v_marque);
        END IF;
        IF v_actif_un_jour AND r % 23 = 0 THEN
            INSERT INTO historique_modification_compte (utilisateur_id, champ, valeur_avant, valeur_apres,
                                                        horodatage, auteur_id, motif,
                                                        created_at, updated_at, created_by, updated_by)
            VALUES (v_id, 'NOM',
                    CASE WHEN NOT v_anonyme THEN lower(v_nom) END,
                    CASE WHEN NOT v_anonyme THEN v_nom END,
                    v_cree + v_duree * 0.2, v_admin,
                    CASE WHEN v_anonyme THEN 'ANONYMISE'
                         ELSE 'Nom saisi en minuscules à l''inscription, corrigé à la demande du membre au comptoir.' END,
                    v_cree + v_duree * 0.2, v_cree + v_duree * 0.2, v_marque, v_marque);
        END IF;

        -- Journal de sécurité, hors des périodes de suspension (0,3 à 0,4 et 0,55 à 0,6 du
        -- temps écoulé) et avant la fin de l'activité du compte.
        IF v_actif_un_jour THEN
            INSERT INTO evenement_securite_compte (utilisateur_id, type, horodatage, auteur_id,
                                                   created_at, updated_at, created_by, updated_by)
            SELECT v_id, e.type, e.horodatage, CASE WHEN e.par_le_titulaire THEN v_id END,
                   e.horodatage, e.horodatage, v_marque, v_marque
              FROM (VALUES
                    ('CONNEXION_VERROUILLAGE',         FALSE, v_cree + v_duree * 0.2,  r % 3 = 0),
                    ('MOT_DE_PASSE_REINITIALISE',      TRUE,  v_cree + v_duree * 0.2 + interval '1 hour', r % 6 = 0),
                    ('MOT_DE_PASSE_CHANGE',            TRUE,  v_cree + v_duree * 0.45, r % 2 = 1),
                    ('CONNEXION_VERROUILLAGE',         FALSE, v_cree + v_duree * 0.5,  r % 7 = 0),
                    ('CHANGEMENT_MOT_DE_PASSE_BLOQUE', FALSE, v_cree + v_duree * 0.65, r % 17 = 0),
                    ('MOT_DE_PASSE_REINITIALISE',      TRUE,  v_cree + v_duree * 0.7,  r % 4 = 0),
                    ('MOT_DE_PASSE_CHANGE',            TRUE,  v_cree + v_duree * 0.8,  r % 5 = 0)
                   ) AS e(type, par_le_titulaire, horodatage, retenu)
             WHERE e.retenu
             ORDER BY e.horodatage;
        END IF;
    END LOOP;
END $$;
