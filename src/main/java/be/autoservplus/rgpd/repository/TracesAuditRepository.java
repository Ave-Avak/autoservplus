package be.autoservplus.rgpd.repository;

import be.autoservplus.identite.domain.Utilisateur;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Balayage des colonnes d'audit lors de la suppression d'un compte (F23).
 *
 * <p><b>Pourquoi ce balayage existe.</b> {@code JpaAuditingConfig} alimente
 * {@code created_by} et {@code updated_by} avec {@code auth.getName()}, c'est-à-dire
 * l'adresse de courriel en clair. Anonymiser la seule table {@code utilisateur}
 * laisserait donc l'adresse réelle, lisible, dans une dizaine de tables : véhicule,
 * rdv, panier, ligne_panier, commande, consentement, paiement, demande_annulation.
 * Un effacement qui laisse l'identifiant de connexion en clair n'en est pas un.</p>
 *
 * <p><b>Pourquoi une fonction en base et non une boucle en Java.</b> Le balayage
 * touche soixante-trois colonnes. Le faire depuis Java demanderait soit autant de
 * requêtes, soit du SQL assemblé côté applicatif. La fonction {@code
 * fn_anonymiser_traces_audit} (V28) le fait en une transaction, sur une liste
 * <b>enumeree</b> par {@code fn_tables_traces_audit()}.</p>
 *
 * <p><b>Liste enumeree, pas calculée.</b> Une première version la derivait
 * d'{@code information_schema} au moment de l'appel. C'était commode et
 * indéfendable : un effacement légal doit pouvoir enoncer exactement quelles
 * colonnes de quelles tables sont ecrasées, et une liste calculée au runtime ne
 * s'énonce pas, elle dépend de l'état de la base à cet instant. Le risque que la
 * liste figée se perime est repris par {@code SchemaIT}, qui la confronte au schéma
 * réel et fait <b>échouer la build</b> si une colonne d'audit n'y figure pas : une
 * table ajoutée demain casse le test au lieu de fuiter en silence.</p>
 *
 * <p><b>Ordre d'appel impose</b> : l'anonymisation de l'entité doit avoir été
 * <b>écrite</b> (flush) avant ce balayage. Sinon l'audit JPA pose
 * {@code updated_by} = adresse du membre au flush suivant, après le passage du
 * balayage, et l'adresse reapparait sur la ligne même qu'on vient de vider. Le
 * service s'en charge par {@code saveAndFlush}. C'est aussi ce que vérifie le test
 * d'intégration, sans quoi l'erreur serait invisible à l'œil nu.</p>
 */
public interface TracesAuditRepository extends Repository<Utilisateur, Long> {

    /**
     * Remplace l'adresse par le jeton anonyme dans toutes les colonnes d'audit.
     *
     * @return le nombre de colonnes réellement modifiées, journalise comme preuve
     *         que le balayage a bien porté
     */
    @Query(value = "SELECT fn_anonymiser_traces_audit(:ancienne, :jeton)", nativeQuery = true)
    Integer anonymiser(@Param("ancienne") String ancienneAdresse, @Param("jeton") String jeton);
}
