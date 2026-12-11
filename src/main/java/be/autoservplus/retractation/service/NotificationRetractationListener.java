package be.autoservplus.retractation.service;

import be.autoservplus.retractation.domain.OrigineAnnulation;
import be.autoservplus.communication.service.DetailsRetractationCourriel;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.i18n.LanguesSupportees;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.retractation.domain.DemandeAnnulation;
import be.autoservplus.retractation.domain.StatutDemandeAnnulation;
import be.autoservplus.retractation.repository.DemandeAnnulationRepository;
import be.autoservplus.vente.domain.ModeRemboursement;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.repository.PaiementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/**
 * Prévient le membre de la décision prise sur sa demande de rétractation (F30).
 *
 * <p>{@code AFTER_COMMIT}, comme {@code NotificationPaiementListener} et
 * {@code FacturationPaiementListener} : un courriel n'annonce jamais un remboursement
 * qui pourrait encore être annule par un rollback. C'est d'autant plus vrai ici que
 * la validation appelle un prestataire externe, si ce dernier refuse le Refund, la
 * transaction entière tombe, et l'événement meurt avec elle plutôt que d'annoncer au
 * membre un argent qu'il ne recevra pas.</p>
 *
 * <p>Ce patron, et non l'envoi inline d'{@code AdminRdvService} : l'administrateur
 * doit voir sa validation reussir même si le fournisseur de courriel est en panne,
 * et cette transaction-ci écrit beaucoup (avoir, commande, demande, paiement). Un
 * envoi inline qui échouerait dans la transaction risquerait de l'emporter avec lui.
 * La divergence entre les deux patrons est documentée au projet. C'est le cas
 * ecrivant qui justifie AFTER_COMMIT.</p>
 *
 * <p>Exceptions attrapées et journalisées avec leur trace : le remboursement est fait, la
 * note de crédit est émise, et le membre retrouve les deux dans « Mes commandes ». Un
 * courriel manquant ne doit pas laisser croire que la décision a échoué. Ce qui est
 * attrapé est une erreur de relecture ou de rédaction, donc un défaut du code : la panne
 * du relais est attrapée plus bas, par le transport.</p>
 */
@Component
public class NotificationRetractationListener {

    private static final Logger log =
            LoggerFactory.getLogger(NotificationRetractationListener.class);

    private final DemandeAnnulationRepository demandes;
    private final PaiementRepository paiements;
    private final ServiceCourriel courriel;

    public NotificationRetractationListener(DemandeAnnulationRepository demandes,
                                            PaiementRepository paiements,
                                            ServiceCourriel courriel) {
        this.demandes = demandes;
        this.paiements = paiements;
        this.courriel = courriel;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public void surDecision(DecisionRetractationEvent evenement) {
        try {
            DemandeAnnulation demande = demandes.findByReference(evenement.referenceDemande())
                    .orElse(null);
            if (demande == null) {
                log.warn("Demande {} introuvable apres commit : decision non notifiee.",
                        evenement.referenceDemande());
                return;
            }
            Utilisateur membre = demande.getCommande().getMembre();
            boolean acceptee = demande.getStatut() == StatutDemandeAnnulation.VALIDEE;
            // Décision prise après un refus de Mollie : le garage a remboursé par virement, et le
            // courriel le dit avec les dates du virement et de l'accord (V1003).
            Paiement virement = acceptee
                    ? paiements.findByCommandeAndStatutIn(demande.getCommande(), List.of(StatutPaiement.REMBOURSE))
                            .stream().filter(p -> p.getModeRemboursement() == ModeRemboursement.VIREMENT)
                            .findFirst().orElse(null)
                    : null;
            DetailsRetractationCourriel details = new DetailsRetractationCourriel(
                    membre.getEmail(),
                    membre.getPrenom(),
                    membre.getLangue(),
                    demande.getCommande().getNumero(),
                    acceptee ? FormatageRdv.euros(demande.getCommande().getMontantTvac(),
                            LanguesSupportees.duCompte(membre.getLangue())) : null,
                    acceptee,
                    acceptee ? demande.getAvoir().getNumero() : null,
                    demande.getMotifDecision(),
                    virement == null ? null : virement.getVirementLe(),
                    virement == null ? null : virement.getAccordVirementLe());
            // Une annulation décidée par le garage ne répond à aucune demande du membre : le
            // courriel l'en informe et lui donne le motif, au lieu d'accepter une demande.
            if (demande.getOrigine() == OrigineAnnulation.GARAGE) {
                courriel.envoyerCommandeAnnuleeParLeGarage(details);
            } else {
                courriel.envoyerDecisionRetractation(details);
            }
        } catch (RuntimeException e) {
            log.warn("Décision de rétractation {} non notifiée", evenement.referenceDemande(), e);
        }
    }
}
