package be.autoservplus.notification.repository;

import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.notification.domain.CibleNotification;
import be.autoservplus.notification.domain.Notification;
import be.autoservplus.notification.domain.StatutNotification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    /** Notifications du membre, la plus récente d'abord. */
    List<Notification> findByMembreOrderByDateEnvoiDescIdDesc(Utilisateur membre);

    /** Notifications du membre, par page, la plus récente d'abord. */
    Page<Notification> findByMembreOrderByDateEnvoiDescIdDesc(Utilisateur membre, Pageable page);

    long countByMembreAndStatut(Utilisateur membre, StatutNotification statut);

    /**
     * Charge une notification <b>par son identifiant et son propriétaire à la fois</b>.
     * Le membre n'est pas un filtre de confort : sans lui, l'identifiant numérique
     * séquentiel de la table suffirait à lire ou marquer la notification d'autrui.
     */
    Optional<Notification> findByIdAndMembre(Long id, Utilisateur membre);

    List<Notification> findByMembreAndStatut(Utilisateur membre, StatutNotification statut);

    /** Notifications du membre, dans un statut, qui mènent à un objet donné. */
    List<Notification> findByMembreAndStatutAndCibleTypeAndCibleReference(
            Utilisateur membre, StatutNotification statut, CibleNotification.Objet cibleType, UUID cibleReference);
}
