package be.autoservplus.rgpd.repository;

import be.autoservplus.reservation.domain.Rdv;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * Lecture des rendez-vous d'un membre pour l'export (F22).
 *
 * <p>{@code open-in-view} est désactivé : les lignes de prestation sont chargées
 * par {@code JOIN FETCH}, faute de quoi la conversion en objet de transfert (qui
 * a lieu hors session) lèverait une {@code LazyInitializationException}. Le
 * {@code DISTINCT} neutralise la demultiplication du produit cartésien.
 *
 * <p><b>Le véhicule n'est volontairement pas joint.</b> Il porte un
 * {@code @SQLRestriction} sur la suppression logique : une jointure interne aurait
 * fait disparaître de l'export tous les rendez-vous d'un véhicule que le membre a
 * retire de son parc, alors que ces rendez-vous restent détenus. La suppression
 * d'un véhicule est logique justement pour préserver son historique. La plaque est
 * donc rapprochée par le service depuis la liste complete des véhicules, celle qui
 * inclut les supprimés.
 *
 * <p>Le poste d'atelier n'est pas chargé non plus : il ne figure pas dans l'export
 * (ressource d'organisation du garage, pas donnée de la personne).
 */
public interface RdvExportRepository extends Repository<Rdv, Long> {

    @Query("""
            SELECT DISTINCT r FROM Rdv r
            LEFT JOIN FETCH r.lignes l LEFT JOIN FETCH l.prestation
            WHERE r.membre.email = :email
            ORDER BY r.debut
            """)
    List<Rdv> pourMembre(@Param("email") String email);
}
