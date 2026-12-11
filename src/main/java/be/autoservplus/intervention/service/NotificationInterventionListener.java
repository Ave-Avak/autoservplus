package be.autoservplus.intervention.service;

import be.autoservplus.communication.service.DetailsInterventionTerminee;
import be.autoservplus.communication.service.PieceJointeCourriel;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.repository.FactureRepository;
import be.autoservplus.i18n.LanguesSupportees;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.service.support.FormatageRdv;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Envoie le courriel de clôture (F17) quand une intervention passe à TERMINEE.
 *
 * <p>{@code AFTER_COMMIT} : le courriel n'annonce jamais un état non acquis, si la
 * transaction de {@code terminer} est rollbackee, l'événement meurt avec elle. C'est
 * la lecon tirée de {@code AdminRdvService.notifierSansEchouer} (envoi inline, protege
 * seulement tant que l'envoi ne touche pas la base) : ici le découplage est structurel,
 * pas seulement défensif. {@code REQUIRES_NEW} ouvre la transaction de lecture : la
 * transaction d'origine est terminée, on ne peut pas s'y joindre.</p>
 *
 * <p>Le listener vit dans le module {@code intervention}, pas {@code communication} :
 * ce dernier ne dépend d'aucun module métier (principe des records Détails*), alors
 * que l'intervention dépend déjà du courriel.</p>
 */
@Component
public class NotificationInterventionListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationInterventionListener.class);

    private final InterventionRepository interventions;
    private final FactureRepository factures;
    private final ServiceCourriel courriel;
    private final DocumentClotureService documents;

    public NotificationInterventionListener(InterventionRepository interventions,
                                            FactureRepository factures,
                                            ServiceCourriel courriel,
                                            DocumentClotureService documents) {
        this.interventions = interventions;
        this.factures = factures;
        this.courriel = courriel;
        this.documents = documents;
    }

    /**
     * Document de fin de travaux à joindre. Un PDF qui ne se compose pas ne retient pas le
     * courriel : le membre doit savoir que son véhicule est prêt, et retrouve le document
     * dans le suivi de son dossier.
     */
    private PieceJointeCourriel documentAJoindre(Intervention it) {
        try {
            return documents.de(it)
                    .map(document -> new PieceJointeCourriel(document.nomFichier(), "application/pdf",
                            document.pdf()))
                    .orElse(null);
        } catch (RuntimeException e) {
            log.warn("Document de fin de travaux de l'intervention {} non joint au courriel de clôture.",
                    it.getNumero(), e);
            return null;
        }
    }

    /**
     * Recharge l'intervention par sa référence (l'événement ne transporte pas l'entité) et
     * prévient le membre. Toute {@link RuntimeException} est attrapée et journalisée avec sa
     * trace : la clôture est validée, rien ne doit plus la faire paraître échouée.
     *
     * <p>Ce qui est attrapé est une erreur de relecture ou de rédaction, donc un défaut du
     * code : la panne du relais est attrapée plus bas, par le transport. Sans ce catch,
     * Spring journaliserait lui-même l'exception d'un écouteur d'après validation. Il est
     * gardé pour la référence du dossier, que Spring ne donnerait pas.</p>
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public void surInterventionTerminee(InterventionTermineeEvent evenement) {
        try {
            Intervention it = interventions.findByReference(evenement.referenceIntervention())
                    .orElse(null);
            if (it == null) {
                log.warn("Intervention {} introuvable apres commit : courriel de cloture non envoye.",
                        evenement.referenceIntervention());
                return;
            }
            // titulaire() couvre les deux origines depuis F12-b, un service acheté en ligne
            // ayant un titulaire même sans rendez-vous, et l'entrée directe au garage, dont
            // le titulaire est le propriétaire du véhicule.
            Utilisateur membre = it.titulaire();
            if (membre == null) {
                log.warn("Intervention {} terminee sans titulaire : aucun membre a notifier.",
                        it.getNumero());
                return;
            }
            Vehicule vehicule = it.getVehicule();
            // Facture d'atelier émise à la clôture (A15, RM-17), s'il y en a une.
            Facture facture = factures.findByIntervention(it).orElse(null);
            courriel.envoyerInterventionTerminee(new DetailsInterventionTerminee(
                    membre.getEmail(),
                    membre.getPrenom(),
                    membre.getLangue(),
                    it.getNumero(),
                    vehicule.getMarque() + " " + vehicule.getModele(),
                    vehicule.getPlaque(),
                    // BL-4 : le courriel invitait à déposer un avis alors qu'aucun
                    // écran ne le permettait. Il porte désormais le chemin réel.
                    "/mes-avis/" + it.getReference() + "/nouveau",
                    // Montant rédigé dans la langue du compte, comme les autres courriels au membre.
                    facture == null ? null : FormatageRdv.euros(facture.getMontantTvac(),
                            LanguesSupportees.duCompte(membre.getLangue())),
                    facture == null ? null : "/factures/" + facture.getReference() + "/pdf",
                    documentAJoindre(it),
                    "/mes-interventions/" + it.getReference()));
        } catch (RuntimeException e) {
            log.warn("Courriel de clôture non rédigé pour l'intervention {}",
                    evenement.referenceIntervention(), e);
        }
    }
}
