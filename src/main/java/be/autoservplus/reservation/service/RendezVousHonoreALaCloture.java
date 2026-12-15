package be.autoservplus.reservation.service;

import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.intervention.service.InterventionTermineeEvent;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.repository.RdvRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Un dossier clos avant la date de son rendez-vous laissait ce rendez-vous « confirmé » dans
 * le futur, son créneau occupé. À la clôture, chaque rendez-vous à venir qui exécute ce
 * dossier (le sien, et ceux des mêmes prestations payées en ligne) passe à honoré au moment
 * réel des travaux ({@link Rdv#honorerALaCloture}).
 *
 * <p>Écouteur synchrone : dans la transaction de la clôture, qui le défait si elle échoue.
 * Aucun avis ne part : le client a reçu « votre véhicule est prêt », un courriel
 * d'annulation ou « rendez-vous honoré » le contredirait. Un rendez-vous dont l'heure est
 * passée reste au garage, qui le marque honoré ou absent comme avant.</p>
 */
@Component
public class RendezVousHonoreALaCloture {

    private static final Logger log = LoggerFactory.getLogger(RendezVousHonoreALaCloture.class);

    private final InterventionRepository interventions;
    private final RdvRepository rendezVous;

    public RendezVousHonoreALaCloture(InterventionRepository interventions, RdvRepository rendezVous) {
        this.interventions = interventions;
        this.rendezVous = rendezVous;
    }

    @EventListener
    public void surDossierTermine(InterventionTermineeEvent evenement) {
        Intervention dossier = interventions.findByReference(evenement.referenceIntervention()).orElse(null);
        if (dossier == null || dossier.getFinReelle() == null) {
            return;
        }
        Instant fin = dossier.getFinReelle();
        Instant debut = dossier.getDebutReel() != null ? dossier.getDebutReel() : fin;
        Set<Rdv> candidats = new LinkedHashSet<>();
        if (dossier.getRdv() != null) {
            candidats.add(dossier.getRdv());
        }
        if (!dossier.lignesDeCommandeExecutees().isEmpty()) {
            candidats.addAll(rendezVous.aVenirQuiExecutent(dossier.lignesDeCommandeExecutees()));
        }
        for (Rdv rdv : candidats) {
            boolean aVenir = rdv.getStatut().estEnCours() && rdv.getDebut().isAfter(fin);
            if (aVenir && rdv.getVehicule().getId().equals(dossier.getVehicule().getId())) {
                rdv.honorerALaCloture(debut, fin);
                rendezVous.save(rdv);
                log.info("Rendez-vous {} honoré à la clôture du dossier {}, avant sa date.",
                        rdv.getNumero(), dossier.getNumero());
            }
        }
    }
}
