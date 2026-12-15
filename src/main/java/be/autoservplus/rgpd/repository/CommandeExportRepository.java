package be.autoservplus.rgpd.repository;

import be.autoservplus.reservation.domain.RetenueCreneau;
import be.autoservplus.retractation.domain.DemandeAnnulation;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.ModificationCommande;
import be.autoservplus.vente.domain.Paiement;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/**
 * Lecture des commandes d'un membre pour l'export (F22), avec leurs lignes et ce qui s'y rattache :
 * paiements, rétractations, corrections du garage, créneaux retenus.
 *
 * <p>Une requête par nature de ligne plutôt qu'un {@code JOIN FETCH} : chacune ramène
 * en un seul appel les lignes de <b>toutes</b> les commandes du membre, que le
 * service regroupe ensuite en mémoire. Le nombre de requêtes ne dépend pas du nombre
 * de commandes : ni N+1, ni produit cartésien à dédupliquer.
 *
 * <p>La pièce du catalogue n'est pas jointe : le libellé et les montants sont
 * <b>figés sur la ligne</b> à l'ajout au panier (RM-30), l'export n'a donc rien à
 * lire du catalogue courant. C'est aussi ce qui évite le piège de
 * {@code CommandeRepository.lignesDe}, dont le {@code JOIN FETCH l.piece} est une
 * jointure interne : une ligne de service (colonne {@code service_id}, F12 à
 * venir) y serait silencieusement absente.
 */
public interface CommandeExportRepository extends Repository<Commande, Long> {

    @Query("""
            SELECT c FROM Commande c
            WHERE c.membre.email = :email
            ORDER BY c.dateCommande
            """)
    List<Commande> pourMembre(@Param("email") String email);

    /** Lignes de plusieurs commandes d'un coup. L'appelant garantit une liste non vide. */
    @Query("""
            SELECT l FROM LignePanier l
            WHERE l.commande IN :commandes
            ORDER BY l.id
            """)
    List<LignePanier> lignesDe(@Param("commandes") Collection<Commande> commandes);

    /** Tentatives de paiement et leurs remboursements. L'appelant garantit une liste non vide. */
    @Query("""
            SELECT p FROM Paiement p
            WHERE p.commande IN :commandes
            ORDER BY p.dateInitiation, p.id
            """)
    List<Paiement> paiementsDe(@Param("commandes") Collection<Commande> commandes);

    /** Demandes de rétractation ou d'annulation, avec leur note de crédit. Liste non vide. */
    @Query("""
            SELECT d FROM DemandeAnnulation d
            LEFT JOIN FETCH d.avoir
            WHERE d.commande IN :commandes
            ORDER BY d.dateDemande, d.id
            """)
    List<DemandeAnnulation> retractationsDe(@Param("commandes") Collection<Commande> commandes);

    /** Corrections de la commande par le garage (V60). Liste non vide. */
    @Query("""
            SELECT m FROM ModificationCommande m
            WHERE m.commande IN :commandes
            ORDER BY m.horodatage, m.id
            """)
    List<ModificationCommande> modificationsDe(@Param("commandes") Collection<Commande> commandes);

    /**
     * Créneaux retenus le temps du paiement (V993), libérés compris : la retenue porte
     * l'identifiant de sa commande, sans association. Liste non vide.
     */
    @Query("""
            SELECT r FROM RetenueCreneau r
            WHERE r.commandeId IN :idsCommandes
            ORDER BY r.debut, r.id
            """)
    List<RetenueCreneau> creneauxChoisisDe(@Param("idsCommandes") Collection<Long> idsCommandes);
}
