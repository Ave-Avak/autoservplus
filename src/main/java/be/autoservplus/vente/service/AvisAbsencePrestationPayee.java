package be.autoservplus.vente.service;

import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.communication.service.DetailsAbsenceCourriel;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Courriel au membre quand le garage note son absence à un rendez-vous qui exécutait une
 * prestation payée en ligne. La notification de son espace part par
 * {@code NotificationEvenementListener}, sur le même événement.
 *
 * <p>Après le commit, comme tous les avis : un courriel annonce un fait acquis. Son échec
 * est journalisé et n'atteint pas le marquage du rendez-vous, déjà enregistré.</p>
 */
@Component
public class AvisAbsencePrestationPayee {

    private static final Logger log = LoggerFactory.getLogger(AvisAbsencePrestationPayee.class);

    private final RendezVousCommandeService rendezVousCommande;
    private final ServiceCourriel courriel;
    private final FuseauGarage fuseau;

    public AvisAbsencePrestationPayee(RendezVousCommandeService rendezVousCommande, ServiceCourriel courriel,
                                      FuseauGarage fuseau) {
        this.rendezVousCommande = rendezVousCommande;
        this.courriel = courriel;
        this.fuseau = fuseau;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void surStatutRdv(RdvStatutModifieEvent evenement) {
        try {
            rendezVousCommande.absencePayee(evenement.referenceRdv()).ifPresent(absence ->
                    courriel.envoyerAbsencePrestationPayee(absence.membre(), new DetailsAbsenceCourriel(
                            absence.numeroRdv(), absence.debut().atZone(fuseau.zone()), absence.vehicule(),
                            absence.numeroCommande(), absence.commande(), absence.choixEnLigne(),
                            absence.remboursementPossible(), absence.retractationJusquAu())));
        } catch (RuntimeException e) {
            log.warn("Courriel d'absence non envoyé pour le rendez-vous {}.", evenement.referenceRdv(), e);
        }
    }
}
