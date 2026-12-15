package be.autoservplus.intervention.service;

import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.vente.service.RendezVousPayeFixeEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Ouvre le dossier d'atelier d'un rendez-vous de prestations payées en ligne dès qu'il est
 * fixé (décision du 2026-12-03, refonte du back-office). Écouteur synchrone et non après
 * validation : le dossier naît dans la transaction du rendez-vous, et un échec de l'un
 * défait l'autre. Le garage n'ouvre plus ce dossier à la main. « Ouvrir sans rendez-vous »
 * reste pour un client venu au comptoir.
 *
 * <p>Ouvrir n'est pas démarrer : la commande n'est entamée qu'au démarrage du dossier, et
 * un démarrage pendant le délai de rétractation demande toujours la confirmation du garage
 * ({@link ExecutionPendantRetractation}).</p>
 */
@Component
public class OuvertureDuDossierAuRendezVous {

    private final InterventionService dossiers;
    private final RdvRepository rendezVous;

    public OuvertureDuDossierAuRendezVous(InterventionService dossiers, RdvRepository rendezVous) {
        this.dossiers = dossiers;
        this.rendezVous = rendezVous;
    }

    @EventListener
    public void surRendezVousPayeFixe(RendezVousPayeFixeEvent evenement) {
        dossiers.ouvrirPourLeRendezVousPaye(rendezVous.findByReference(evenement.referenceRdv())
                .orElseThrow(() -> new RessourceIntrouvableException("Rdv", evenement.referenceRdv())));
    }
}
