package be.autoservplus.rgpd.repository;

import be.autoservplus.reservation.domain.Vehicule;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * Lecture des véhicules d'un membre pour l'export du droit d'accès (F22),
 * <b>suppressions logiques comprises</b>.
 *
 * <p>Repository propre au module rgpd plutôt qu'une méthode ajoutee a
 * {@code VehiculeRepository} : le périmètre n'est pas le même.
 * {@code VehiculeRepository.findByMembre} alimente le formulaire de réservation et
 * ne rend que les véhicules actifs et non supprimés. L'article 15 porte sur les
 * données <i>detenues</i>, pas sur celles qui restent utilisables.
 *
 * <p><b>Requête native, et pourquoi.</b> Le {@code @SQLRestriction} de l'entité
 * ajoute {@code deleted_at IS NULL} à toute requête HQL et à tout chargement par
 * identifiant. Il ne se desactive pas à la demande, contrairement à un
 * {@code @Filter} Hibernate. Passer l'entité en {@code @Filter} aurait exigé de
 * l'activer dans <i>chaque</i> session du reste de l'application, sous peine de
 * faire réapparaître les véhicules supprimés dans le parc du membre et dans la
 * réservation : un risque disproportionne pour un besoin de lecture. Une requête
 * native écrit son propre SQL, la restriction ne s'y applique pas, et le
 * changement reste confiné à ce fichier : le filtrage normal de l'application est
 * intact.
 *
 * <p>La lecture reste sans danger : {@link Repository} n'hérite d'aucune méthode
 * d'écriture et le service est {@code readOnly}. Les entités rendues sont bien
 * gérées par la session, mais rien ne les modifie et aucun {@code flush} n'a lieu.
 *
 * <p>Le filtre porte sur {@code membre_id} et non sur l'adresse de courriel : le
 * SQL natif éviterait sinon une jointure vers {@code utilisateur}, elle-même
 * soumise à sa propre suppression logique.
 */
public interface VehiculeExportRepository extends Repository<Vehicule, Long> {

    @Query(value = """
            SELECT v.* FROM vehicule v
            WHERE v.membre_id = :membreId
            ORDER BY v.id
            """, nativeQuery = true)
    List<Vehicule> pourMembre(@Param("membreId") Long membreId);
}
