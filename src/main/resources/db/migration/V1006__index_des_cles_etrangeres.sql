-- Index des clés étrangères qui n'en avaient pas (audit du 13/12, requête sur pg_constraint et
-- pg_index) : vingt-trois colonnes, première colonne d'aucun index. Purement additive, aucune
-- donnée ne change.
--
-- Partiels WHERE deleted_at IS NULL là où la table a cette colonne : les entités la filtrent
-- par défaut (@SQLRestriction), et les lignes supprimées ne sont plus lues. Complets ailleurs.
--
-- Pas d'index sur les sept colonnes auteur_id des historiques et du journal de sécurité
-- (historique_statut_intervention, historique_modification_catalogue,
-- historique_statut_utilisateur, evenement_securite_compte, historique_modification_compte,
-- historique_modification_commande, historique_piece_incluse). Aucune requête ne les lit : un
-- historique se lit depuis son objet, jamais depuis son auteur. Leur ON DELETE SET NULL ne
-- parcourrait la table qu'à la suppression physique d'un utilisateur, que l'application ne
-- fait pas : un compte supprimé est anonymisé, sa ligne reste. Un index n'y coûterait qu'en
-- écriture, à chaque ligne d'historique.

CREATE INDEX ix_rdv_vehicule ON rdv (vehicule_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_rdv_service_service ON rdv_service (service_id);
CREATE INDEX ix_ligne_panier_piece ON ligne_panier (piece_id);
CREATE INDEX ix_ligne_panier_service ON ligne_panier (service_id);
CREATE INDEX ix_ligne_interv_piece ON ligne_intervention (piece_id);
CREATE INDEX ix_ligne_interv_service ON ligne_intervention (service_id);
CREATE INDEX ix_conversation_intervention ON conversation (intervention_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_message_expediteur ON message (expediteur_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_avis_membre ON avis (membre_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_resa_parking_paiement ON reservation_parking (paiement_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_resa_parking_vehicule ON reservation_parking (vehicule_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_indisponibilite_poste ON indisponibilite (poste_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_demande_annulation_avoir ON demande_annulation (avoir_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_demande_annulation_decideur ON demande_annulation (decide_par) WHERE deleted_at IS NULL;
CREATE INDEX ix_histo_incluse_ligne ON historique_piece_incluse (ligne_intervention_id);
CREATE INDEX ix_retenue_creneau_vehicule ON retenue_creneau (vehicule_id) WHERE deleted_at IS NULL;
