-- Retenue du créneau choisi pendant le paiement d'une prestation.
--
-- Pourquoi : le créneau choisi au récapitulatif n'était réservé qu'à la réception du
-- paiement. Entre le clic sur « Commande avec obligation de paiement » et le retour de
-- Mollie, un autre client pouvait le prendre, et le premier payait pour rien ce qu'il
-- croyait avoir réservé. Le créneau est désormais retenu dès le clic, le temps que le
-- paiement puisse aboutir chez Mollie, puis devient le rendez-vous au paiement reçu.
--
-- Un numéro de rendez-vous n'est pas consommé par une retenue : une table à part, et non
-- un statut de plus du rendez-vous. Deux retenues actives ne se chevauchent jamais sur un
-- poste, garanti par le moteur comme ex_rdv_poste_intervalle pour les rendez-vous. Une
-- contrainte ne peut pas lire l'heure : une retenue expirée garde sa ligne active jusqu'à
-- ce qu'une nouvelle retenue la libère, et le calcul des disponibilités l'ignore dès son
-- expiration. Entre retenues et rendez-vous, qui vivent dans deux tables, l'ordre vient
-- d'un verrou consultatif pris avant d'attribuer un poste (RetenueCreneauRepository).

CREATE TABLE retenue_creneau (
    id                BIGSERIAL    PRIMARY KEY,
    reference         UUID         NOT NULL DEFAULT gen_random_uuid(),
    commande_id       BIGINT       NOT NULL,
    vehicule_id       BIGINT       NOT NULL,
    membre_id         BIGINT       NOT NULL,
    poste_id          BIGINT       NOT NULL,
    debut             TIMESTAMPTZ  NOT NULL,
    fin               TIMESTAMPTZ  NOT NULL,
    expire_le         TIMESTAMPTZ  NOT NULL,
    liberee_le        TIMESTAMPTZ,
    motif_liberation  VARCHAR(20),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by        VARCHAR(120),
    updated_by        VARCHAR(120),
    deleted_at        TIMESTAMPTZ,
    deleted_by        VARCHAR(120),
    CONSTRAINT uq_retenue_creneau_reference UNIQUE (reference),
    CONSTRAINT fk_retenue_creneau_commande FOREIGN KEY (commande_id)
        REFERENCES commande (id) ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_retenue_creneau_vehicule FOREIGN KEY (vehicule_id)
        REFERENCES vehicule (id) ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_retenue_creneau_membre FOREIGN KEY (membre_id)
        REFERENCES utilisateur (id) ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT fk_retenue_creneau_poste FOREIGN KEY (poste_id)
        REFERENCES poste_atelier (id) ON UPDATE CASCADE ON DELETE RESTRICT,
    CONSTRAINT ck_retenue_creneau_intervalle CHECK (fin > debut),
    CONSTRAINT ck_retenue_creneau_expiration CHECK (expire_le > created_at),
    CONSTRAINT ck_retenue_creneau_liberation CHECK ((liberee_le IS NULL) = (motif_liberation IS NULL)),
    CONSTRAINT ck_retenue_creneau_motif CHECK (motif_liberation IN ('PAYEE', 'EXPIREE', 'REMPLACEE', 'ECHOUEE')),
    CONSTRAINT ex_retenue_creneau_poste_intervalle
        EXCLUDE USING gist (poste_id WITH =, tstzrange(debut, fin, '[)') WITH &&)
        WHERE (liberee_le IS NULL AND deleted_at IS NULL)
);

-- Une retenue active par véhicule de la commande : le paiement la retrouve par cette paire.
CREATE UNIQUE INDEX uq_retenue_creneau_commande_vehicule_active ON retenue_creneau (commande_id, vehicule_id)
    WHERE liberee_le IS NULL AND deleted_at IS NULL;

CREATE INDEX ix_retenue_creneau_actives ON retenue_creneau (debut, fin)
    WHERE liberee_le IS NULL AND deleted_at IS NULL;

CREATE INDEX ix_retenue_creneau_membre ON retenue_creneau (membre_id)
    WHERE liberee_le IS NULL AND deleted_at IS NULL;

-- Les colonnes d'audit de la retenue portent l'adresse du client qui a commandé :
-- l'anonymisation d'un compte les efface, comme celles des autres tables (V28).
CREATE OR REPLACE FUNCTION fn_tables_traces_audit()
    RETURNS TABLE (nom_table TEXT, nom_colonne TEXT) AS $$
    VALUES
        ('avis'::TEXT, 'created_by'::TEXT),
        ('avis', 'updated_by'),
        ('avoir', 'created_by'),
        ('avoir', 'updated_by'),
        ('categorie', 'created_by'),
        ('categorie', 'updated_by'),
        ('clef_api', 'created_by'),
        ('clef_api', 'updated_by'),
        ('code_secours', 'created_by'),
        ('code_secours', 'updated_by'),
        ('commande', 'created_by'),
        ('commande', 'updated_by'),
        ('compteur_avoir', 'updated_by'),
        ('compteur_facture', 'updated_by'),
        ('composition_prestation', 'created_by'),
        ('composition_prestation', 'updated_by'),
        ('consentement', 'created_by'),
        ('consentement', 'updated_by'),
        ('conversation', 'created_by'),
        ('conversation', 'updated_by'),
        ('demande_annulation', 'created_by'),
        ('demande_annulation', 'updated_by'),
        ('devis', 'created_by'),
        ('devis', 'updated_by'),
        ('encaissement', 'created_by'),
        ('encaissement', 'updated_by'),
        ('evenement_securite_compte', 'created_by'),
        ('evenement_securite_compte', 'updated_by'),
        ('facture', 'created_by'),
        ('facture', 'updated_by'),
        ('historique_modification_catalogue', 'created_by'),
        ('historique_modification_catalogue', 'updated_by'),
        ('historique_modification_commande', 'created_by'),
        ('historique_modification_commande', 'updated_by'),
        ('historique_modification_compte', 'created_by'),
        ('historique_modification_compte', 'updated_by'),
        ('historique_piece_incluse', 'created_by'),
        ('historique_piece_incluse', 'updated_by'),
        ('historique_statut_intervention', 'created_by'),
        ('historique_statut_intervention', 'updated_by'),
        ('historique_statut_utilisateur', 'created_by'),
        ('historique_statut_utilisateur', 'updated_by'),
        ('indisponibilite', 'created_by'),
        ('indisponibilite', 'updated_by'),
        ('intervention', 'created_by'),
        ('intervention', 'updated_by'),
        ('ligne_intervention', 'created_by'),
        ('ligne_intervention', 'updated_by'),
        ('ligne_panier', 'created_by'),
        ('ligne_panier', 'updated_by'),
        ('message', 'created_by'),
        ('message', 'updated_by'),
        ('notification', 'created_by'),
        ('notification', 'updated_by'),
        ('paiement', 'created_by'),
        ('paiement', 'updated_by'),
        ('panier', 'created_by'),
        ('panier', 'updated_by'),
        ('parametre_atelier', 'updated_by'),
        ('photo', 'created_by'),
        ('photo', 'updated_by'),
        ('piece', 'created_by'),
        ('piece', 'updated_by'),
        ('piece_incluse', 'created_by'),
        ('piece_incluse', 'updated_by'),
        ('place_parking', 'created_by'),
        ('place_parking', 'updated_by'),
        ('plage_ouverture', 'created_by'),
        ('plage_ouverture', 'updated_by'),
        ('poste_atelier', 'created_by'),
        ('poste_atelier', 'updated_by'),
        ('rdv', 'created_by'),
        ('rdv', 'updated_by'),
        ('rdv_service', 'created_by'),
        ('rdv_service', 'updated_by'),
        ('reservation_parking', 'created_by'),
        ('reservation_parking', 'updated_by'),
        ('retenue_creneau', 'created_by'),
        ('retenue_creneau', 'updated_by'),
        ('service', 'created_by'),
        ('service', 'updated_by'),
        ('utilisateur', 'created_by'),
        ('utilisateur', 'updated_by'),
        ('vehicule', 'created_by'),
        ('vehicule', 'updated_by'),
        ('version_document', 'created_by'),
        ('version_document', 'updated_by');
$$ LANGUAGE sql IMMUTABLE;
