package be.autoservplus.journal.repository;

import be.autoservplus.journal.service.dto.EntreeJournal;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Lecture du journal d audit (BL-7).
 *
 * <p><b>UNION native plutot que deux requetes fusionnees en memoire.</b> Les deux
 * tables historisees n ont ni les memes colonnes ni la meme entite racine. Les lire
 * separement obligerait a charger l integralite de chacune avant de trier et de
 * tronquer, ce qui rend le cout du filtre proportionnel a tout l historique. En SQL,
 * le tri et la limite s appliquent au resultat fusionne.</p>
 *
 * <p><b>Aucune ecriture, aucun {@code @Modifying}.</b> Un journal d audit qui pourrait
 * etre modifie depuis l application ne prouverait plus rien : la seule facon d y
 * ajouter une ligne reste la transaction metier qui l a produite.</p>
 */
@Repository
public class JournalRepository {

    @PersistenceContext
    private EntityManager em;

    /**
     * Entrees du journal, de la plus recente a la plus ancienne.
     *
     * <p>La colonne {@code clef} porte le début de la clé d'API qui a écrit, quand l'auteur
     * est un logiciel et non un compte : la clé signe ses écritures dans {@code created_by}
     * ({@code AuteurLogiciel}). La dernière, {@code lien}, mène à la page de la cible (règle 10
     * des écrans), nulle pour un article supprimé du catalogue depuis.</p>
     *
     * <p>Les trois filtres sont facultatifs et se combinent. {@code acteur} est
     * rapproche du nom et du prenom, jamais de l adresse de courriel : le garage
     * cherche « Dupont », et exposer un filtre par adresse ferait du journal un moyen
     * de retrouver des courriels.</p>
     *
     * <p>Les parametres sont <b>castes explicitement</b> : un filtre absent est lie a
     * {@code NULL}, et PostgreSQL refuse alors d inferer le type
     * (« could not determine data type of parameter »). Le cast rend le filtre
     * facultatif sans avoir a construire une variante de requete par combinaison.</p>
     *
     * @param type   {@code CATALOGUE}, {@code INTERVENTION}, {@code REMBOURSEMENT},
     *               {@code ENCAISSEMENT}, {@code PIECE_INCLUSE}, {@code CLEF_API}, ou
     *               {@code null} pour tout
     * @param limite plafond de lignes rendues
     */
    public List<Object[]> rechercher(String type, String acteur, Instant depuis, Instant jusqua,
                                     int limite) {
        boolean tousTypes = type == null || type.isBlank();
        boolean catalogue = tousTypes || EntreeJournal.TYPE_CATALOGUE.equals(type);
        boolean intervention = tousTypes || EntreeJournal.TYPE_INTERVENTION.equals(type);

        List<String> morceaux = new ArrayList<>();
        if (catalogue) {
            // La cible est la référence du fabricant de la pièce ou le code de la prestation :
            // « actif : true, puis false » ne dit rien sans l'article. Le type de l'entité reste
            // le repli pour un article supprimé définitivement depuis.
            morceaux.add("""
                    SELECT h.horodatage AS horodatage,
                           'CATALOGUE' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           COALESCE(pi.reference_fabricant, se.code, h.type_entite) AS cible,
                           h.champ_modifie AS champ,
                           h.valeur_avant AS avant,
                           h.valeur_apres AS apres,
                           NULL AS motif,
                           CASE WHEN h.created_by LIKE 'clef-api:%' THEN substring(h.created_by FROM 10) END AS clef,
                           CASE WHEN pi.id IS NOT NULL AND pi.deleted_at IS NULL THEN '/admin/catalogue/pieces/' || pi.reference || '/modifier'
                                WHEN se.id IS NOT NULL AND se.deleted_at IS NULL THEN '/admin/catalogue/prestations/' || se.reference || '/modifier' END AS lien
                    FROM historique_modification_catalogue h
                    LEFT JOIN utilisateur u ON u.id = h.auteur_id
                    LEFT JOIN piece pi ON h.type_entite = 'PIECE' AND pi.id = h.entite_id
                    LEFT JOIN service se ON h.type_entite = 'PRESTATION' AND se.id = h.entite_id
                    WHERE (CAST(:depuis AS timestamptz) IS NULL OR h.horodatage >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR h.horodatage < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
        }
        if (intervention) {
            morceaux.add("""
                    SELECT h.horodatage AS horodatage,
                           'INTERVENTION' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           i.numero AS cible,
                           NULL AS champ,
                           h.statut_avant AS avant,
                           h.statut_apres AS apres,
                           h.motif AS motif,
                           CAST(NULL AS text) AS clef,
                           '/admin/interventions/' || i.reference AS lien
                    FROM historique_statut_intervention h
                    JOIN intervention i ON i.id = h.intervention_id
                    LEFT JOIN utilisateur u ON u.id = h.auteur_id
                    WHERE (CAST(:depuis AS timestamptz) IS NULL OR h.horodatage >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR h.horodatage < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
        }
        if (tousTypes || EntreeJournal.TYPE_REMBOURSEMENT.equals(type)) {
            // Le remboursement d'un paiement reçu sur une commande annulée n'a pas de
            // table d'historique : son auteur et sa date sont sur le paiement (V64).
            // Le montant voyage dans « avant », la référence du remboursement chez le
            // prestataire dans « apres ».
            morceaux.add("""
                    SELECT p.rembourse_le AS horodatage,
                           'REMBOURSEMENT' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           c.numero AS cible,
                           NULL AS champ,
                           CAST(p.montant AS text) AS avant,
                           p.reference_remboursement AS apres,
                           NULL AS motif,
                           CAST(NULL AS text) AS clef,
                           '/admin/commandes/' || c.reference AS lien
                    FROM paiement p
                    JOIN commande c ON c.id = p.commande_id
                    LEFT JOIN utilisateur u ON u.email = p.rembourse_par
                    WHERE p.rembourse_le IS NOT NULL
                      AND (CAST(:depuis AS timestamptz) IS NULL OR p.rembourse_le >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR p.rembourse_le < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
            // Remboursement par virement noté par le garage (V1003) : la référence du virement
            // dans « apres », son jour dans « motif ».
            morceaux.add("""
                    SELECT p.virement_note_le AS horodatage,
                           'REMBOURSEMENT' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           c.numero AS cible,
                           'VIREMENT' AS champ,
                           CAST(p.montant AS text) AS avant,
                           p.reference_virement AS apres,
                           CAST(p.virement_le AS text) AS motif,
                           CAST(NULL AS text) AS clef,
                           '/admin/commandes/' || c.reference AS lien
                    FROM paiement p
                    JOIN commande c ON c.id = p.commande_id
                    LEFT JOIN utilisateur u ON u.email = p.virement_note_par
                    WHERE p.virement_note_le IS NOT NULL
                      AND (CAST(:depuis AS timestamptz) IS NULL OR p.virement_note_le >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR p.virement_note_le < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
            // Refus ou échec du remboursement chez le prestataire (V1003), constat du système :
            // sans auteur, il disparaît d'une recherche par personne. Un refus ne laisse aucune
            // référence de remboursement, un échec garde celle du remboursement accepté.
            morceaux.add("""
                    SELECT p.echec_remboursement_le AS horodatage,
                           'REMBOURSEMENT' AS type,
                           CAST(NULL AS text) AS prenom, CAST(NULL AS text) AS nom,
                           c.numero AS cible,
                           CASE WHEN p.reference_remboursement IS NULL THEN 'REFUS' ELSE 'ECHEC' END AS champ,
                           CAST(p.montant AS text) AS avant,
                           p.reference_remboursement AS apres,
                           NULL AS motif,
                           CAST(NULL AS text) AS clef,
                           '/admin/commandes/' || c.reference AS lien
                    FROM paiement p
                    JOIN commande c ON c.id = p.commande_id
                    WHERE p.echec_remboursement_le IS NOT NULL
                      AND (CAST(:depuis AS timestamptz) IS NULL OR p.echec_remboursement_le >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR p.echec_remboursement_le < CAST(:jusqua AS timestamptz))
                      AND CAST(:acteur AS text) IS NULL
                    """);
        }
        if (tousTypes || EntreeJournal.TYPE_ENCAISSEMENT.equals(type)) {
            // Un encaissement donne deux entrées : son enregistrement, puis son annulation
            // s'il y en a une. « champ » les distingue, le montant voyage dans « avant », le
            // moyen dans « apres ».
            morceaux.add("""
                    SELECT e.created_at AS horodatage,
                           'ENCAISSEMENT' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           f.numero AS cible,
                           'ENREGISTRE' AS champ,
                           CAST(e.montant AS text) AS avant,
                           e.moyen AS apres,
                           NULL AS motif,
                           CAST(NULL AS text) AS clef,
                           '/admin/factures/' || f.reference || '/pdf' AS lien
                    FROM encaissement e
                    JOIN facture f ON f.id = e.facture_id
                    LEFT JOIN utilisateur u ON u.email = e.created_by
                    WHERE (CAST(:depuis AS timestamptz) IS NULL OR e.created_at >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR e.created_at < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
            morceaux.add("""
                    SELECT e.annule_le AS horodatage,
                           'ENCAISSEMENT' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           f.numero AS cible,
                           'ANNULE' AS champ,
                           CAST(e.montant AS text) AS avant,
                           e.moyen AS apres,
                           e.motif_annulation AS motif,
                           CAST(NULL AS text) AS clef,
                           '/admin/factures/' || f.reference || '/pdf' AS lien
                    FROM encaissement e
                    JOIN facture f ON f.id = e.facture_id
                    LEFT JOIN utilisateur u ON u.email = e.annule_par
                    WHERE e.annule_le IS NOT NULL
                      AND (CAST(:depuis AS timestamptz) IS NULL OR e.annule_le >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR e.annule_le < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
        }
        if (tousTypes || EntreeJournal.TYPE_PIECE_INCLUSE.equals(type)) {
            // Une pièce incluse a sa propre trace (V77). L'événement voyage dans « champ », les
            // quantités dans « avant » et « apres », la pièce dans « motif ».
            morceaux.add("""
                    SELECT h.horodatage AS horodatage,
                           'PIECE_INCLUSE' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           i.numero AS cible,
                           h.evenement AS champ,
                           CAST(h.quantite_avant AS text) AS avant,
                           CAST(h.quantite_apres AS text) AS apres,
                           p.libelle AS motif,
                           CAST(NULL AS text) AS clef,
                           '/admin/interventions/' || i.reference AS lien
                    FROM historique_piece_incluse h
                    JOIN intervention i ON i.id = h.intervention_id
                    JOIN piece p ON p.id = h.piece_id
                    LEFT JOIN utilisateur u ON u.id = h.auteur_id
                    WHERE (CAST(:depuis AS timestamptz) IS NULL OR h.horodatage >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR h.horodatage < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
        }
        if (tousTypes || EntreeJournal.TYPE_CLEF_API.equals(type)) {
            // Une clé d'API donne deux entrées, comme un encaissement : sa création, puis sa
            // révocation s'il y en a une. Le début de la clé est la cible, « champ » distingue
            // les deux, les portées voyagent dans « avant », le libellé dans « motif ».
            // L'empreinte n'est pas lue : rien de la clé ne passe par le journal.
            morceaux.add("""
                    SELECT c.created_at AS horodatage,
                           'CLEF_API' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           c.prefixe || '...' AS cible,
                           'CREEE' AS champ,
                           concat_ws(',', CASE WHEN c.portee_ecriture THEN 'ecriture' END,
                                          CASE WHEN c.portee_suppression THEN 'suppression' END) AS avant,
                           NULL AS apres,
                           c.libelle AS motif,
                           CAST(NULL AS text) AS clef,
                           CAST('/admin/cles-api' AS text) AS lien
                    FROM clef_api c
                    LEFT JOIN utilisateur u ON u.email = c.created_by
                    WHERE (CAST(:depuis AS timestamptz) IS NULL OR c.created_at >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR c.created_at < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
            morceaux.add("""
                    SELECT c.revoquee_le AS horodatage,
                           'CLEF_API' AS type,
                           u.prenom AS prenom, u.nom AS nom,
                           c.prefixe || '...' AS cible,
                           'REVOQUEE' AS champ,
                           concat_ws(',', CASE WHEN c.portee_ecriture THEN 'ecriture' END,
                                          CASE WHEN c.portee_suppression THEN 'suppression' END) AS avant,
                           NULL AS apres,
                           c.libelle AS motif,
                           CAST(NULL AS text) AS clef,
                           CAST('/admin/cles-api' AS text) AS lien
                    FROM clef_api c
                    LEFT JOIN utilisateur u ON u.email = c.revoquee_par
                    WHERE c.revoquee_le IS NOT NULL
                      AND (CAST(:depuis AS timestamptz) IS NULL OR c.revoquee_le >= CAST(:depuis AS timestamptz))
                      AND (CAST(:jusqua AS timestamptz) IS NULL OR c.revoquee_le < CAST(:jusqua AS timestamptz))
                      AND (CAST(:acteur AS text) IS NULL
                           OR u.nom ILIKE CAST(:motif AS text)
                           OR u.prenom ILIKE CAST(:motif AS text))
                    """);
        }
        if (morceaux.isEmpty()) {
            return List.of();
        }

        var requete = em.createNativeQuery(
                String.join(" UNION ALL ", morceaux) + " ORDER BY horodatage DESC");
        requete.setParameter("depuis", depuis);
        requete.setParameter("jusqua", jusqua);
        requete.setParameter("acteur", acteur == null || acteur.isBlank() ? null : acteur);
        requete.setParameter("motif", acteur == null || acteur.isBlank() ? null : "%" + acteur + "%");
        requete.setMaxResults(limite);

        @SuppressWarnings("unchecked")
        List<Object[]> lignes = requete.getResultList();
        return lignes;
    }
}
