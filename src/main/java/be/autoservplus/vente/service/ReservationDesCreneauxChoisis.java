package be.autoservplus.vente.service;

import be.autoservplus.notification.domain.CibleNotification;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.notification.service.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * Au paiement reçu, réserve le créneau choisi au récapitulatif pour chaque véhicule (V89_7).
 *
 * <p>AFTER_COMMIT, comme les autres écouteurs du paiement : le rendez-vous ne se crée que
 * pour un paiement acquis. Le retour du membre et la notification du prestataire mènent au
 * même passage à PAYEE, publié une seule fois, et c'est le premier des deux qui déclenche
 * la réservation.</p>
 *
 * <p>Une transaction par véhicule. Un créneau devenu indisponible depuis la commande lève un
 * refus dans sa propre transaction, qui s'annule seule : les autres véhicules gardent le leur. Le
 * membre l'apprend au retour du paiement, qui le mène au choix d'une autre date, et par une
 * notification qui nomme le véhicule. Rien n'est remboursé d'office : la prestation reste payée
 * et à planifier dans la fenêtre que le garage s'est engagé à tenir, et le membre qui le préfère
 * se rétracte de la commande tant que rien n'en est entamé (CGV, article 6).</p>
 */
@Component
public class ReservationDesCreneauxChoisis {

    private static final Logger log = LoggerFactory.getLogger(ReservationDesCreneauxChoisis.class);

    private final RendezVousCommandeService rendezVous;
    private final NotificationService notifications;
    private final TransactionTemplate transaction;

    public ReservationDesCreneauxChoisis(RendezVousCommandeService rendezVous, NotificationService notifications,
                                         PlatformTransactionManager transactions) {
        this.rendezVous = rendezVous;
        this.notifications = notifications;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surCommandePayee(CommandePayeeEvent evenement) {
        try {
            var aReserver = transaction.execute(statut -> rendezVous.creneauxAReserver(evenement.referenceCommande()));
            if (aReserver == null || aReserver.isEmpty()) {
                return;
            }
            List<String> perdus = new ArrayList<>();
            for (var vehicule : aReserver.get().vehicules()) {
                try {
                    transaction.executeWithoutResult(statut ->
                            rendezVous.reserverLeCreneauChoisi(evenement.referenceCommande(), vehicule.reference()));
                } catch (RuntimeException refus) {
                    log.info("Commande {} : le créneau choisi pour un véhicule n'a pas pu être réservé ({}).",
                            aReserver.get().numero(), refus.getMessage());
                    perdus.add(vehicule.libelle());
                    transaction.executeWithoutResult(statut ->
                            rendezVous.rendreLaRetenue(evenement.referenceCommande(), vehicule.reference()));
                }
            }
            if (!perdus.isEmpty()) {
                transaction.executeWithoutResult(statut -> notifierLaPerte(aReserver.get(), evenement, perdus));
            }
        } catch (RuntimeException e) {
            // Le paiement est acquis : la prestation reste à planifier, le membre la retrouve
            // dans « À planifier ». Rien n'est relancé.
            log.error("Réservation des créneaux choisis impossible pour la commande {}.",
                    evenement.referenceCommande(), e);
        }
    }

    /**
     * La rétractation de la commande entière n'est proposée que si rien n'en est entamé et que
     * le délai court encore (CDE, art. VI.47). Sinon la notification propose seulement une
     * autre date et mène à la commande.
     */
    private void notifierLaPerte(RendezVousCommandeService.CreneauxAReserver commande,
                                 CommandePayeeEvent evenement, List<String> perdus) {
        CibleNotification cible = CibleNotification.commande(evenement.referenceCommande());
        String vehicules = String.join(", ", perdus);
        rendezVous.retractationPossibleJusquAu(evenement.referenceCommande()).ifPresentOrElse(
                dernierJour -> notifications.deposer(commande.membre(), TypeNotification.CRENEAU_PRIS_AVEC_RETRACTATION,
                        cible, commande.numero(), vehicules, dernierJour.toString()),
                () -> notifications.deposer(commande.membre(), TypeNotification.CRENEAU_CHOISI_PRIS,
                        cible, commande.numero(), vehicules));
    }
}
