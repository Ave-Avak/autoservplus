package be.autoservplus.vente.repository;

import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.StatutCommande;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CommandeRepository extends JpaRepository<Commande, Long> {

    /** La commande est adressée par sa référence publique, jamais par sa clé primaire. */
    @Query("""
            SELECT c FROM Commande c
            JOIN FETCH c.membre
            WHERE c.reference = :reference
            """)
    Optional<Commande> findByReference(@Param("reference") UUID reference);

    /**
     * Verrou pessimiste (SELECT FOR UPDATE) : la table commande n'a pas de colonne
     * version, et la course webhook / job d'expiration se résout en sérialisant les
     * deux écritures. Le second lecteur voit le statut déjà changé et sa garde
     * d'entité tranche, au lieu d'écraser silencieusement l'état de l'autre.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Commande c WHERE c.id = :id")
    Optional<Commande> verrouillerParId(@Param("id") Long id);

    /**
     * Historique des commandes d'un membre, de la plus récente à la plus ancienne
     * (F32). Le membre est identifié par son courriel, comme partout ailleurs à
     * partir du contexte de sécurité : jamais par un identifiant de requête.
     */
    @Query("""
            SELECT c FROM Commande c
            WHERE c.membre.email = :email
            ORDER BY c.dateCommande DESC, c.id DESC
            """)
    List<Commande> historiqueDuMembre(@Param("email") String email);

    /** Candidates du job RM-21 : en attente de paiement depuis avant la limite. */
    @Query("""
            SELECT c FROM Commande c
            WHERE c.statut = :statut AND c.dateCommande < :limite
            """)
    List<Commande> parStatutAnterieuresA(@Param("statut") StatutCommande statut,
                                         @Param("limite") Instant limite);

    /**
     * Lignes de PIECE d'une commande, pièces chargées, triées par id de pièce : l'ordre
     * de verrouillage au décrément est ainsi déterministe (anti-interblocage).
     *
     * <p><b>Ne rend QUE les lignes de pièce.</b> Le {@code JOIN FETCH} est une jointure
     * interne : une ligne de service, dont {@code piece} est nul, en est exclue. C'est
     * voulu : cette requête sert le décrément de stock, qui ne concerne que des pièces,
     * et son tri par identifiant de pièce n'aurait pas de sens autrement. Pour les
     * prestations, voir {@link #lignesServiceDe}. Pour un document qui doit porter chaque
     * ligne (facture, note de crédit, détail de la commande), voir {@link #toutesLesLignesDe}.</p>
     */
    @Query("""
            SELECT l FROM LignePanier l
            JOIN FETCH l.piece p
            WHERE l.commande = :commande
            ORDER BY p.id
            """)
    List<LignePanier> lignesDe(@Param("commande") Commande commande);

    /**
     * Lignes de SERVICE d'une commande (F12-b), prestations chargées.
     *
     * <p>Requête distincte plutôt qu'un élargissement de {@link #lignesDe} : cette
     * dernière trie par identifiant de pièce pour garantir un ordre de verrouillage
     * déterministe au décrément de stock, propriété qu'un {@code LEFT JOIN} mêlant les
     * deux natures ferait perdre pour un besoin qui n'en a pas.</p>
     */
    @Query("""
            SELECT l FROM LignePanier l
            JOIN FETCH l.prestation
            WHERE l.commande = :commande
            ORDER BY l.id
            """)
    List<LignePanier> lignesServiceDe(@Param("commande") Commande commande);

    /**
     * Toutes les lignes d'une commande, pièces et prestations, dans l'ordre d'ajout.
     *
     * <p>C'est la requête des documents : une facture doit décrire chaque bien et chaque
     * service avec son prix unitaire hors TVA et sa base par taux. {@link #lignesDe}, qui ne
     * rend que les pièces, laissait sans ligne ni ventilation la facture d'une commande de
     * prestations. Jointures externes, puisqu'une ligne porte soit une pièce, soit une
     * prestation.</p>
     */
    @Query("""
            SELECT l FROM LignePanier l
            LEFT JOIN FETCH l.piece
            LEFT JOIN FETCH l.prestation
            WHERE l.commande = :commande
            ORDER BY l.id
            """)
    List<LignePanier> toutesLesLignesDe(@Param("commande") Commande commande);

    /**
     * Commandes payées comportant au moins une ligne de service (F12-b).
     *
     * <p>{@code DISTINCT} : une commande de plusieurs prestations remonterait autant de
     * fois qu'elle a de lignes.</p>
     */
    @Query("""
            SELECT DISTINCT c FROM Commande c
            JOIN LignePanier l ON l.commande = c
            WHERE c.statut = be.autoservplus.vente.domain.StatutCommande.PAYEE
              AND l.prestation IS NOT NULL
            ORDER BY c.dateCommande DESC
            """)
    List<Commande> payeesAvecService();

    /**
     * Commandes du back-office sur une période, filtrées par statut et par numéro ou
     * adresse du membre. Le motif vaut {@code %} sans recherche et la liste des statuts
     * les contient tous sans filtre : aucun paramètre nul n'a à être typé par la base.
     */
    @Query(value = """
            SELECT c FROM Commande c
            JOIN FETCH c.membre m
            WHERE c.dateCommande >= :debut AND c.dateCommande < :fin
              AND c.statut IN :statuts
              AND (lower(c.numero) LIKE :motif OR lower(m.email) LIKE :motif)
            ORDER BY c.dateCommande DESC, c.id DESC
            """, countQuery = """
            SELECT count(c) FROM Commande c
            JOIN c.membre m
            WHERE c.dateCommande >= :debut AND c.dateCommande < :fin
              AND c.statut IN :statuts
              AND (lower(c.numero) LIKE :motif OR lower(m.email) LIKE :motif)
            """)
    Page<Commande> rechercherAdmin(@Param("debut") Instant debut, @Param("fin") Instant fin,
                                   @Param("statuts") Collection<StatutCommande> statuts,
                                   @Param("motif") String motif, Pageable pagination);

    /**
     * Une demande de rétractation existe-t-elle pour la commande, quel que soit son statut ?
     * Requête native : le module de rétractation dépend de la vente, l'inverse créerait un
     * cycle entre les deux.
     */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM demande_annulation WHERE commande_id = :commande)",
            nativeQuery = true)
    boolean aUneDemandeDeRetractation(@Param("commande") Long commande);

    /** Le membre a-t-il une commande dans ce statut ? Sert la garde de l'adresse. */
    boolean existsByMembreIdAndStatut(Long membreId, StatutCommande statut);

    /** Commandes d'un membre pour sa fiche du back-office (A12), sans limite de période. */
    @Query("""
            SELECT c FROM Commande c
            WHERE c.membre.reference = :membre
            ORDER BY c.dateCommande DESC, c.id DESC
            """)
    List<Commande> commandesDuMembre(@Param("membre") UUID membre);

    /**
     * Lignes de service de la commande qu'aucun rendez-vous en cours ni aucun dossier
     * d'atelier n'exécute (V82). Un rendez-vous refusé, annulé, expiré ou manqué ne compte
     * plus, un rendez-vous honoré compte encore. Un dossier né de la commande au
     * back-office exécute toutes ses lignes, sauf s'il est annulé.
     *
     * <p>Un rendez-vous manqué rend la ligne : l'absence n'éteint pas le contrat, la
     * prestation payée reste due par le garage. La retenir sur le rendez-vous manqué la
     * laissait sans issue, ni exécutée ni replanifiable.</p>
     *
     * <p>En SQL : le statut du rendez-vous et la ligne exécutée vivent dans deux modules,
     * et la vente ne lit pas les entités de l'atelier.</p>
     */
    @Query(value = """
            SELECT lp.* FROM ligne_panier lp
            WHERE lp.commande_id = :commandeId
              AND lp.service_id IS NOT NULL
              AND NOT EXISTS (
                    SELECT 1 FROM rdv_service rs JOIN rdv r ON r.id = rs.rdv_id
                    WHERE rs.ligne_panier_id = lp.id
                      AND r.deleted_at IS NULL
                      AND r.statut IN ('EN_ATTENTE', 'CONFIRME', 'HONORE'))
              AND NOT EXISTS (
                    SELECT 1 FROM intervention i
                    WHERE i.commande_id = lp.commande_id
                      AND i.deleted_at IS NULL
                      AND i.statut <> 'ANNULEE')
            ORDER BY lp.id
            """, nativeQuery = true)
    List<LignePanier> lignesAPlanifier(@Param("commandeId") Long commandeId);

    /**
     * Rendez-vous manqués de la commande, comptés par véhicule : une ligne par véhicule, son
     * identifiant puis le nombre. Un comptage et non les rendez-vous eux-mêmes : lus avant le
     * calcul des créneaux, ils entreraient dans le contexte de persistance avec leur poste en
     * mandataire, que {@code PosteAtelier.equals} ne reconnaît pas (il lit l'identifiant de
     * l'autre objet par son champ, nul sur un mandataire). {@code DisponibiliteService} ne les
     * compterait plus parmi les occupants.
     */
    @Query(value = """
            SELECT r.vehicule_id, count(DISTINCT r.id)
            FROM rdv r
            JOIN rdv_service rs ON rs.rdv_id = r.id
            JOIN ligne_panier lp ON lp.id = rs.ligne_panier_id
            WHERE lp.commande_id = :commandeId
              AND r.deleted_at IS NULL
              AND r.statut = 'ABSENT'
            GROUP BY r.vehicule_id
            """, nativeQuery = true)
    List<Object[]> absencesParVehicule(@Param("commandeId") Long commandeId);

    /**
     * Identifiant d'une commande sans la charger : qui veut la verrouiller ne doit pas l'avoir
     * déjà lue, sinon il garde l'état d'avant le verrou.
     */
    @Query("SELECT c.id FROM Commande c WHERE c.reference = :reference")
    Optional<Long> idParReference(@Param("reference") UUID reference);

    /** Commande dont ce rendez-vous manqué exécutait au moins une ligne payée, s'il y en a une. */
    @Query(value = """
            SELECT DISTINCT lp.commande_id
            FROM rdv r
            JOIN rdv_service rs ON rs.rdv_id = r.id
            JOIN ligne_panier lp ON lp.id = rs.ligne_panier_id
            WHERE r.reference = :rdv AND r.statut = 'ABSENT' AND r.deleted_at IS NULL
            """, nativeQuery = true)
    List<Long> commandeDuRendezVousManque(@Param("rdv") UUID rdv);

    /**
     * La commande est-elle entamée : une pièce remise, un dossier d'atelier démarré sur elle ou
     * sur une de ses lignes, ou un rendez-vous honoré pour une de ses lignes ? Une commande
     * entamée ne s'annule plus en entier, et son remboursement serait partiel, ce que la
     * version ne fait pas : une facture n'a qu'une note de crédit.
     *
     * <p>Un dossier seulement planifié n'entame pas la commande : la part exécutée d'une
     * prestation (CDE, art. VI.51, § 3) commence avec les travaux, pas avec l'ouverture du
     * dossier. Règle d'avant, écartée : tout dossier non annulé entamait la commande, si bien
     * qu'un dossier ouvert dès le rendez-vous fixé aurait interdit au garage d'annuler une
     * commande où rien n'était fait. La rétractation acceptée et l'annulation par le garage
     * annulent ces dossiers planifiés avec la commande.</p>
     */
    @Query(value = """
            SELECT c.date_remise IS NOT NULL
                OR EXISTS (SELECT 1 FROM intervention i
                           WHERE i.commande_id = c.id AND i.deleted_at IS NULL
                             AND i.statut NOT IN ('ANNULEE', 'PLANIFIEE'))
                OR EXISTS (SELECT 1 FROM ligne_panier lp
                           JOIN ligne_intervention li ON li.ligne_panier_id = lp.id
                           JOIN intervention i ON i.id = li.intervention_id
                           WHERE lp.commande_id = c.id AND i.deleted_at IS NULL
                             AND i.statut NOT IN ('ANNULEE', 'PLANIFIEE'))
                OR EXISTS (SELECT 1 FROM ligne_panier lp
                           JOIN rdv_service rs ON rs.ligne_panier_id = lp.id
                           JOIN rdv r ON r.id = rs.rdv_id
                           WHERE lp.commande_id = c.id AND r.deleted_at IS NULL AND r.statut = 'HONORE')
            FROM commande c WHERE c.id = :commandeId
            """, nativeQuery = true)
    boolean enPartieExecuteeOuRemise(@Param("commandeId") Long commandeId);

    /** Commandes de ces lignes payées en ligne, en pratique une seule. */
    @Query("SELECT DISTINCT lp.commande FROM LignePanier lp WHERE lp.id IN :lignes")
    List<Commande> commandesDesLignes(@Param("lignes") java.util.Collection<Long> lignes);

    /** Rendez-vous qui exécutent au moins une ligne de la commande, du plus ancien au plus récent. */
    @Query("""
            SELECT DISTINCT r FROM Rdv r JOIN r.lignes l
            WHERE l.ligneCommandeId IN (SELECT lp.id FROM LignePanier lp WHERE lp.commande = :commande)
            ORDER BY r.debut
            """)
    List<Rdv> rendezVousQuiExecutent(@Param("commande") Commande commande);

    /**
     * Commandes payées du membre dont au moins une prestation n'est pas encore exécutée :
     * aucun dossier terminé ne l'exécute, qu'il soit né de la commande ou d'un rendez-vous.
     * Une commande remboursée n'est plus payée et n'y figure pas.
     */
    @Query(value = """
            SELECT DISTINCT c.* FROM commande c
            JOIN ligne_panier lp ON lp.commande_id = c.id
            WHERE c.membre_id = :membreId
              AND c.deleted_at IS NULL
              AND c.statut = 'PAYEE'
              AND lp.service_id IS NOT NULL
              AND NOT EXISTS (
                    SELECT 1 FROM intervention i
                    WHERE i.commande_id = c.id AND i.deleted_at IS NULL AND i.statut = 'TERMINEE')
              AND NOT EXISTS (
                    SELECT 1 FROM ligne_intervention li JOIN intervention i ON i.id = li.intervention_id
                    WHERE li.ligne_panier_id = lp.id AND i.deleted_at IS NULL AND i.statut = 'TERMINEE')
            ORDER BY c.numero
            """, nativeQuery = true)
    List<Commande> avecPrestationPayeeNonExecutee(@Param("membreId") Long membreId);
}
