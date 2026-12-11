package be.autoservplus.identite.repository;

import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Accès aux comptes de la plateforme.
 *
 * <p>Spring Data construit les requêtes à partir du nom des méthodes. Le filtre sur la
 * suppression logique est appliqué automatiquement par l'annotation SQLRestriction posée
 * sur l'entité : aucune méthode n'a besoin de le répéter.</p>
 */
public interface UtilisateurRepository extends JpaRepository<Utilisateur, Long> {

    Optional<Utilisateur> findByEmail(String email);

    /**
     * Le compte, verrou de ligne pose jusqu'à la fin de la transaction, pour vérifier un
     * second facteur. Sans lui, deux vérifications simultanées lisent le même état : le
     * même code passe deux fois, et des échecs paralleles s'ecrasent au lieu de s'ajouter,
     * ce qui permettrait d'essayer des codes sans jamais atteindre le seuil.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Utilisateur> findForUpdateByEmail(String email);

    /**
     * Anti-rejeu atomique : le pas n'est enregistré que s'il dépasse strictement le
     * dernier accepte. Zéro ligne modifiée signifie qu'une autre vérification l'a
     * déjà consomme.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
           update Utilisateur u set u.mfaDernierPas = :pas
           where u.id = :compte and (u.mfaDernierPas is null or u.mfaDernierPas < :pas)
           """)
    int accepterPasSiNouveau(@Param("compte") Long compte, @Param("pas") long pas);

    Optional<Utilisateur> findByReference(UUID reference);

    boolean existsByEmail(String email);

    // Recherches par EMPREINTE (JetonLien.empreinte) : aucun jeton n'est stocké en clair.

    Optional<Utilisateur> findByJetonVerificationHache(String empreinte);

    Optional<Utilisateur> findByJetonReinitialisationHache(String empreinte);

    Optional<Utilisateur> findByJetonChangementEmailHache(String empreinte);

    Optional<Utilisateur> findByJetonDefinitionHache(String empreinte);

    /**
     * Une demande de changement vise-t-elle déjà cette adresse ?
     *
     * <p>Distinct de {@link #existsByEmail(String)} : une adresse peut
     * n'appartenir a personne et être pourtant réservée par une demande en cours. Les
     * deux contrôles sont nécessaires, et l'index partiel
     * {@code uq_utilisateur_email_en_attente} reprend celui-ci en base.</p>
     */
    boolean existsByEmailEnAttente(String emailEnAttente);

    List<Utilisateur> findByTypeUtilisateurAndStatut(TypeUtilisateur type, StatutUtilisateur statut);

    long countByStatut(StatutUtilisateur statut);

    /** Comptes du back-office, pour l'écran de gestion des administrateurs. */
    List<Utilisateur> findByTypeUtilisateurInOrderByNomAscPrenomAsc(
            Collection<TypeUtilisateur> types);

    /**
     * Combien de super-administrateurs ACTIFS, en excluant un compte donné ?
     *
     * <p>Sert l'invariant  il doit rester un super-administrateur actif  : la question
     * posée avant de suspendre est  combien en resterait-il ? , donc le compte vise
     * doit sortir du décompte. L'exclusion est faite ICI plutôt que par une
     * soustraction côté service : soustraire un supposerait que le compte visé est
     * lui-même actif, ce qui est vrai à la suspension et faux partout ailleurs.</p>
     */
    @Query("""
           select count(u) from Utilisateur u
           where u.typeUtilisateur = be.autoservplus.identite.domain.TypeUtilisateur.SUPER_ADMINISTRATEUR
             and u.statut = be.autoservplus.identite.domain.StatutUtilisateur.ACTIF
             and u.id <> :exclu
           """)
    long compterSuperAdministrateursActifsSauf(@Param("exclu") Long exclu);

    /**
     * Recherche des membres par nom, prénom ou adresse, pour l'écran de gestion.
     *
     * <p><b>Le motif est un MOTIF, jamais un terme, et jamais nul.</b> La version
     * précédente testait {@code :filtre is null} pour rendre tout le monde quand rien
     * n'était cherché : PostgreSQL ne sait pas inférer le type d'un paramètre nul et
     * échouait sur {@code function lower(bytea) does not exist}. L'écran répondait
     * 500 dès son ouverture. Même piège que celui déjà consigné pour le journal
     * d'audit (BL-7).
     *
     * <p>Plutôt que de caster le paramètre, l'appelant compose le motif et passe
     * {@code %} quand il n'y a pas de recherche : la requête n'a plus de branche
     * nulle du tout, donc plus rien à inferer. Une condition en moins vaut mieux
     * qu'une condition rendue correcte.</p>
     *
     * @param motif motif SQL déjà borne par des {@code %}, en minuscules
     */
    @Query("""
           select u from Utilisateur u
           where u.typeUtilisateur = be.autoservplus.identite.domain.TypeUtilisateur.MEMBRE
             and (lower(u.nom) like :motif
                  or lower(u.prenom) like :motif
                  or u.email like :motif)
             and u.statut in :statuts
           order by u.nom asc, u.prenom asc, u.id asc
           """)
    Page<Utilisateur> rechercherMembres(@Param("motif") String motif,
                                        @Param("statuts") Collection<StatutUtilisateur> statuts,
                                        Pageable pagination);
}