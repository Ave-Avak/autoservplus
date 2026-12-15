-- =====================================================================================
-- Véhicule figé sur la facture d'atelier : plaque, numéro de châssis, kilométrage relevé.
--
-- 1) POURQUOI
--
--    Toute facture établie pour des travaux sur un véhicule mentionne son numéro de
--    châssis et le kilométrage affiché au moment des travaux (arrêté royal du 30
--    septembre 2004, art. 1, pris pour l'art. 5 de la loi du 11 juin 2004 réprimant la
--    fraude relative au kilométrage des véhicules). La facture d'atelier ne nommait que
--    le dossier d'intervention. Le kilométrage se saisit désormais à la clôture, dans
--    intervention.kilometrage_releve, colonne présente depuis V5 et jamais lue.
--
-- 2) POURQUOI UNE COPIE SUR LA FACTURE
--
--    Le véhicule change après l'émission : sa plaque peut être réattribuée, son compteur
--    avance, et l'effacement du compte lui retire plaque, châssis et kilométrage. Une
--    facture relue du véhicule changerait avec lui. Les trois valeurs sont donc figées à
--    l'émission, comme le nom et l'adresse du client depuis V61, et entrent dans le
--    déclencheur qui rend la facture immuable. La note de crédit lit sa facture : elle
--    n'a pas de colonnes à elle.
--
-- 3) FACTURES EXISTANTES
--
--    Les factures d'atelier déjà émises reprennent la plaque et le châssis du véhicule
--    de leur dossier, et le kilométrage relevé s'il y en a un. Un véhicule déjà anonymisé
--    porte une plaque de substitution (« ANON- » suivi de son identifiant) : rien n'en
--    est repris. Pour ces factures, châssis et kilométrage peuvent donc manquer : la
--    base ne les exige pas, l'application les exige de toute facture qu'elle émet
--    (Facture.pourIntervention). Les PDF déjà archivés ne sont pas refaits.
--
--    La reprise passe avant le remplacement de la fonction du déclencheur, qui ne
--    surveille pas encore ces colonnes : aucune désactivation n'est nécessaire.
-- =====================================================================================

ALTER TABLE facture
    ADD COLUMN vehicule_plaque      VARCHAR(15),
    ADD COLUMN vehicule_chassis     VARCHAR(20),
    ADD COLUMN vehicule_kilometrage INTEGER;

UPDATE facture f
SET vehicule_plaque      = v.plaque,
    vehicule_chassis     = v.numero_chassis,
    vehicule_kilometrage = i.kilometrage_releve
FROM intervention i
         JOIN vehicule v ON v.id = i.vehicule_id
WHERE i.id = f.intervention_id
  AND v.plaque NOT LIKE 'ANON-%';

-- La facture d'une commande ne porte pas de véhicule ici : ses prestations nomment
-- chacune le leur, sur leur ligne (V89_1). Châssis et kilométrage ne vont pas sans plaque.
ALTER TABLE facture
    ADD CONSTRAINT ck_facture_vehicule CHECK (
        (vehicule_plaque IS NULL AND vehicule_chassis IS NULL AND vehicule_kilometrage IS NULL)
        OR (vehicule_plaque IS NOT NULL AND intervention_id IS NOT NULL)),
    ADD CONSTRAINT ck_facture_kilometrage CHECK (vehicule_kilometrage IS NULL OR vehicule_kilometrage >= 0);

CREATE OR REPLACE FUNCTION fn_facture_immuable() RETURNS TRIGGER AS $$
BEGIN
    IF OLD.numero                  IS DISTINCT FROM NEW.numero
       OR OLD.montant_htva         IS DISTINCT FROM NEW.montant_htva
       OR OLD.montant_tva          IS DISTINCT FROM NEW.montant_tva
       OR OLD.montant_tvac         IS DISTINCT FROM NEW.montant_tvac
       OR OLD.taux_tva_applique    IS DISTINCT FROM NEW.taux_tva_applique
       OR OLD.date_emission        IS DISTINCT FROM NEW.date_emission
       OR OLD.client_prenom        IS DISTINCT FROM NEW.client_prenom
       OR OLD.client_nom           IS DISTINCT FROM NEW.client_nom
       OR OLD.client_rue           IS DISTINCT FROM NEW.client_rue
       OR OLD.client_numero_rue    IS DISTINCT FROM NEW.client_numero_rue
       OR OLD.client_code_postal   IS DISTINCT FROM NEW.client_code_postal
       OR OLD.client_localite      IS DISTINCT FROM NEW.client_localite
       OR OLD.client_pays          IS DISTINCT FROM NEW.client_pays
       OR OLD.langue_document      IS DISTINCT FROM NEW.langue_document
       OR OLD.vehicule_plaque      IS DISTINCT FROM NEW.vehicule_plaque
       OR OLD.vehicule_chassis     IS DISTINCT FROM NEW.vehicule_chassis
       OR OLD.vehicule_kilometrage IS DISTINCT FROM NEW.vehicule_kilometrage THEN
        RAISE EXCEPTION 'Une facture émise est immuable. Émettez une note de crédit.';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

COMMENT ON COLUMN facture.vehicule_plaque IS
    'Plaque du véhicule d''une facture d''atelier, figée à l''émission. Nulle pour la facture '
    'd''une commande, dont chaque ligne de prestation nomme son véhicule.';
COMMENT ON COLUMN facture.vehicule_chassis IS
    'Numéro de châssis à l''émission (arrêté royal du 30 septembre 2004, art. 1).';
COMMENT ON COLUMN facture.vehicule_kilometrage IS
    'Kilométrage relevé à la clôture du dossier (arrêté royal du 30 septembre 2004, art. 1).';
