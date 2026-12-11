package be.autoservplus.reservation.repository;

import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.StatutRdv;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RdvRepository extends JpaRepository<Rdv, Long> {

    /** Verrou du rendez-vous, pris le temps d'un choix qui ne doit pas se faire deux fois. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Rdv r WHERE r.id = :id")
    Optional<Rdv> verrouillerParId(@Param("id") Long id);

    /** Rendez-vous à venir (en attente ou confirmés) qui exécutent au moins une de ces lignes de commande. */
    @Query("""
            SELECT DISTINCT r FROM Rdv r JOIN r.lignes l
            WHERE l.ligneCommandeId IN :lignes
              AND r.statut IN (be.autoservplus.reservation.domain.StatutRdv.EN_ATTENTE,
                               be.autoservplus.reservation.domain.StatutRdv.CONFIRME)
            """)
    List<Rdv> aVenirQuiExecutent(@Param("lignes") Collection<Long> lignes);


    @Query("""
            SELECT DISTINCT r FROM Rdv r
            JOIN FETCH r.membre JOIN FETCH r.vehicule JOIN FETCH r.poste
            LEFT JOIN FETCH r.lignes l LEFT JOIN FETCH l.prestation
            WHERE r.reference = :reference
            """)
    Optional<Rdv> findByReference(@Param("reference") UUID reference);

    @Query("""
            SELECT DISTINCT r FROM Rdv r
            JOIN FETCH r.vehicule JOIN FETCH r.poste
            LEFT JOIN FETCH r.lignes l LEFT JOIN FETCH l.prestation
            WHERE r.membre.email = :email
            ORDER BY r.debut DESC
            """)
    List<Rdv> findByMembre(@Param("email") String email);
    /**
     * Rendez-vous actifs chevauchant la fenêtre [debut, fin), tous postes confondus.
     * Sert au calcul des disponibilités : une seule requête pour toute la fenêtre
     * affichee, le filtrage par poste se faisant ensuite en mémoire.
     */
    @Query("""
            SELECT r FROM Rdv r JOIN FETCH r.poste
            WHERE r.statut IN :statutsActifs
              AND r.debut < :fin AND r.fin > :debut
            ORDER BY r.debut
            """)
    List<Rdv> actifsChevauchant(@Param("debut") Instant debut,
                                @Param("fin") Instant fin,
                                @Param("statutsActifs") Collection<StatutRdv> statutsActifs);

    /**
     * Rendez-vous d'un membre commencés depuis un instant, tous statuts, avec véhicule et
     * prestations. Sert au calendrier d'abonnement (F38), qui publie aussi les annulés.
     */
    @Query("""
            SELECT DISTINCT r FROM Rdv r
            JOIN FETCH r.vehicule
            LEFT JOIN FETCH r.lignes l LEFT JOIN FETCH l.prestation
            WHERE r.membre.id = :membre AND r.debut >= :depuis
            ORDER BY r.debut
            """)
    List<Rdv> duMembreDepuis(@Param("membre") Long membreId, @Param("depuis") Instant depuis);

    /**
     * Rendez-vous en attente ou confirmés d'un membre dont le début est à venir : ceux que la
     * suppression de son compte annule (AUD-389).
     */
    @Query("""
            SELECT r FROM Rdv r
            WHERE r.membre.id = :membre AND r.debut > :maintenant
              AND r.statut IN (be.autoservplus.reservation.domain.StatutRdv.EN_ATTENTE,
                               be.autoservplus.reservation.domain.StatutRdv.CONFIRME)
            ORDER BY r.debut
            """)
    List<Rdv> aVenirDuMembre(@Param("membre") Long membreId, @Param("maintenant") Instant maintenant);

    long countByMembreEmailAndStatut(String email, StatutRdv statut);

    /**
     * Rendez-vous d'un des statuts donnés qui ne sont pas encore terminés, avec membre,
     * poste et prestations. Sert à la liste des conflits du planning (A24), qui les
     * filtre ensuite en mémoire selon la plage, le poste ou l'indisponibilité touchés.
     */
    @Query("""
            SELECT DISTINCT r FROM Rdv r
            JOIN FETCH r.membre JOIN FETCH r.poste
            LEFT JOIN FETCH r.lignes l LEFT JOIN FETCH l.prestation
            WHERE r.statut IN :statuts AND r.fin > :apres
            ORDER BY r.debut
            """)
    List<Rdv> nonTerminesAvecDetails(@Param("apres") Instant apres,
                                     @Param("statuts") Collection<StatutRdv> statuts);

    @Query("""
            SELECT r FROM Rdv r
            JOIN FETCH r.membre JOIN FETCH r.vehicule JOIN FETCH r.poste
            WHERE r.statut = :statut
            ORDER BY r.debut
            """)
    List<Rdv> findByStatutOrderByDebut(@Param("statut") StatutRdv statut);

    /**
     * Rendez-vous d'un statut donné dont le début tombe dans [depuis, jusqua], bornes
     * comprises. Sert à la section « du jour » de l'écran de traitement : depuis minuit,
     * dans le fuseau de l'atelier, jusqu'à maintenant.
     *
     * <p>Le prédicat porte sur le début et non sur la fin : le garage marque le client
     * honoré dès qu'il se présente, pas après la fin du créneau. Le temps réel du
     * travail est capturé à part par l'intervention créée au marquage.</p>
     */
    @Query("""
            SELECT r FROM Rdv r
            JOIN FETCH r.membre JOIN FETCH r.vehicule JOIN FETCH r.poste
            WHERE r.statut = :statut AND r.debut >= :depuis AND r.debut <= :jusqua
            ORDER BY r.debut
            """)
    List<Rdv> commencesEntre(@Param("statut") StatutRdv statut,
                             @Param("depuis") Instant depuis,
                             @Param("jusqua") Instant jusqua);

    /** Rendez-vous d'un statut donné commencés avant un instant, du plus ancien au plus récent. */
    @Query("""
            SELECT r FROM Rdv r
            JOIN FETCH r.membre JOIN FETCH r.vehicule JOIN FETCH r.poste
            WHERE r.statut = :statut AND r.debut < :avant
            ORDER BY r.debut
            """)
    List<Rdv> commencesAvant(@Param("statut") StatutRdv statut, @Param("avant") Instant avant);

    /**
     * Agenda du back-office : tous les rendez-vous, quel que soit leur statut, dont le
     * début tombe dans [depuis, avant). Les prestations sont chargées avec, la page
     * les affiche toutes.
     */
    @Query("""
            SELECT DISTINCT r FROM Rdv r
            JOIN FETCH r.membre JOIN FETCH r.vehicule JOIN FETCH r.poste
            LEFT JOIN FETCH r.lignes l LEFT JOIN FETCH l.prestation
            WHERE r.debut >= :depuis AND r.debut < :avant
            ORDER BY r.debut
            """)
    List<Rdv> agenda(@Param("depuis") Instant depuis, @Param("avant") Instant avant);

    /**
     * Historique du back-office : rendez-vous des statuts demandés dont le début tombe dans
     * [depuis, avant), du plus récent au plus ancien, par page. Les prestations ne sont pas
     * chargées ici : une jointure de collection dans une requête paginée ferait paginer
     * Hibernate en mémoire, sur toutes les lignes. {@link #chargerLignes} les lit ensuite
     * pour la seule page.
     */
    @Query(value = """
            SELECT r FROM Rdv r
            JOIN FETCH r.membre JOIN FETCH r.vehicule JOIN FETCH r.poste
            WHERE r.statut IN :statuts AND r.debut >= :depuis AND r.debut < :avant
            ORDER BY r.debut DESC, r.id DESC
            """,
            countQuery = """
            SELECT count(r) FROM Rdv r JOIN r.membre JOIN r.vehicule JOIN r.poste
            WHERE r.statut IN :statuts AND r.debut >= :depuis AND r.debut < :avant
            """)
    Page<Rdv> historique(@Param("statuts") Collection<StatutRdv> statuts,
                         @Param("depuis") Instant depuis, @Param("avant") Instant avant,
                         Pageable pagination);

    /**
     * Charge les lignes et leurs prestations des rendez-vous donnés, déjà présents dans la
     * transaction : une seule requête pour toute la page au lieu d'une par rendez-vous.
     */
    @Query("""
            SELECT DISTINCT r FROM Rdv r
            LEFT JOIN FETCH r.lignes l LEFT JOIN FETCH l.prestation
            WHERE r IN :rdvs
            """)
    List<Rdv> chargerLignes(@Param("rdvs") Collection<Rdv> rdvs);

    /**
     * Rendez-vous confirmés dont le rappel est dû : début dans l'avenir, au plus tard à
     * {@code limite}, rappel pas encore réservé.
     */
    @Query("""
            SELECT r FROM Rdv r JOIN FETCH r.membre
            WHERE r.statut = be.autoservplus.reservation.domain.StatutRdv.CONFIRME
              AND r.rappelEnvoyeLe IS NULL
              AND r.debut > :maintenant AND r.debut <= :limite
            ORDER BY r.debut
            """)
    List<Rdv> rappelsDus(@Param("maintenant") Instant maintenant, @Param("limite") Instant limite);

    /**
     * Réserve le rappel avant de l'envoyer, ou à la confirmation qui en tient lieu. Rend 1
     * au seul passage qui l'obtient : un second passage, concurrent ou repris, lit la
     * colonne déjà remplie et rend 0. Le contexte n'est pas vidé : la colonne n'est
     * jamais écrite par l'entité, et une confirmation appelle cette méthode avec un
     * rendez-vous encore attaché.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE rdv SET rappel_envoye_le = :maintenant
            WHERE id = :id AND rappel_envoye_le IS NULL AND statut = 'CONFIRME' AND deleted_at IS NULL
            """, nativeQuery = true)
    int reserverRappel(@Param("id") Long id, @Param("maintenant") Instant maintenant);

    /** Demandes en attente dont l'échéance de réponse est atteinte. */
    @Query("""
            SELECT r FROM Rdv r JOIN FETCH r.membre
            WHERE r.statut = be.autoservplus.reservation.domain.StatutRdv.EN_ATTENTE
              AND r.echeanceReponse IS NOT NULL AND r.echeanceReponse <= :maintenant
            ORDER BY r.echeanceReponse
            """)
    List<Rdv> demandesEchues(@Param("maintenant") Instant maintenant);

    /**
     * Demandes en attente arrivées à mi-chemin entre le début de leur attente et leur
     * échéance, échéance non atteinte et relance pas encore réservée. Le début de
     * l'attente est la création, ou le dernier déplacement qui a remis la demande en
     * attente avec une échéance neuve.
     */
    @Query(value = """
            SELECT * FROM rdv
            WHERE deleted_at IS NULL AND statut = 'EN_ATTENTE'
              AND echeance_reponse IS NOT NULL AND relance_envoyee_le IS NULL
              AND echeance_reponse > :maintenant
              AND en_attente_depuis + (echeance_reponse - en_attente_depuis) / 2 <= :maintenant
            ORDER BY echeance_reponse
            """, nativeQuery = true)
    List<Rdv> relancesDues(@Param("maintenant") Instant maintenant);

    /** Réserve la relance au garage, sur le patron de {@link #reserverRappel}. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE rdv SET relance_envoyee_le = :maintenant
            WHERE id = :id AND relance_envoyee_le IS NULL AND statut = 'EN_ATTENTE' AND deleted_at IS NULL
            """, nativeQuery = true)
    int reserverRelance(@Param("id") Long id, @Param("maintenant") Instant maintenant);

    /**
     * Rendez-vous non terminés (en attente ou confirmés) à partir d'un instant, sans
     * borne de fin, dans l'ordre chronologique. Sert à repérer ceux qu'un jour férié
     * empêche de tenir, quelle que soit leur date.
     */
    @Query("""
            SELECT r FROM Rdv r JOIN FETCH r.membre JOIN FETCH r.vehicule JOIN FETCH r.poste
            WHERE r.statut IN (be.autoservplus.reservation.domain.StatutRdv.EN_ATTENTE,
                               be.autoservplus.reservation.domain.StatutRdv.CONFIRME)
              AND r.debut >= :depuis
            ORDER BY r.debut
            """)
    List<Rdv> nonTerminesDepuis(@Param("depuis") Instant depuis);

    /**
     * Rend le rappel et la relance de nouveau dus après un changement de créneau : ils
     * portaient sur l'ancien. Écriture explicite, les deux colonnes n'étant jamais écrites
     * par l'entité. Le contexte n'est pas vidé, sur le patron de {@link #reserverRappel}.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE rdv SET rappel_envoye_le = NULL, relance_envoyee_le = NULL
            WHERE id = :id AND deleted_at IS NULL
            """, nativeQuery = true)
    int remettreRappelEtRelanceAZero(@Param("id") Long id);
}
