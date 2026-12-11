package be.autoservplus.notification.service;

import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.intervention.service.DepassementRetireEvent;
import be.autoservplus.intervention.service.DepassementSoumisEvent;
import be.autoservplus.intervention.service.ReponseAuDepassementEnregistreeEvent;
import be.autoservplus.intervention.service.InterventionTermineeEvent;
import be.autoservplus.notification.domain.CibleNotification;
import be.autoservplus.notification.domain.TypeNotification;
import be.autoservplus.reservation.domain.StatutRdv;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.service.RdvDeplaceEvent;
import be.autoservplus.reservation.service.RdvStatutModifieEvent;
import be.autoservplus.retractation.domain.OrigineAnnulation;
import be.autoservplus.retractation.domain.StatutDemandeAnnulation;
import be.autoservplus.retractation.repository.DemandeAnnulationRepository;
import be.autoservplus.retractation.service.DecisionRetractationEvent;
import be.autoservplus.retractation.service.RetractationDemandeeEvent;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import be.autoservplus.vente.service.CommandePayeeEvent;
import be.autoservplus.vente.service.RendezVousCommandeService;
import be.autoservplus.vente.service.CommandeExpireeEvent;
import be.autoservplus.vente.service.PaiementApresAnnulationEvent;
import be.autoservplus.vente.service.RemboursementNonAboutiEvent;
import be.autoservplus.vente.service.RemboursementParVirementEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Transforme les événements métier en notifications in-app (BL-6).
 *
 * <p><b>AFTER_COMMIT, comme tous les listeners du projet.</b> Une notification annonce
 * un fait acquis : un rollback doit l'emporter avec lui, sans quoi le membre verrait
 * « commande payée » pour un encaissement annule.</p>
 *
 * <p><b>Toute exception est absorbée après une ligne ERROR au journal.</b> La transaction
 * métier est déjà validée et ne peut plus être défaite, faire remonter l'échec ne rendrait
 * service à personne : une notification manquante est un désagrément, une transition de
 * rendez-vous perdue serait un incident. Le courriel part par son propre chemin et n'est pas
 * affecté. Le dépôt s'exécute dans sa propre transaction, ouverte par {@code deposer}.</p>
 *
 * <p><b>Journalisation sans donnée personnelle</b> : seules les références techniques
 * et les numéros métier sont traces, jamais l'adresse ni le nom du membre.</p>
 */
@Component
public class NotificationEvenementListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationEvenementListener.class);

    private final NotificationService notifications;
    private final RdvRepository rdvs;
    private final CommandeRepository commandes;
    private final InterventionRepository interventions;
    private final DemandeAnnulationRepository demandes;
    private final PaiementRepository paiements;
    private final RendezVousCommandeService rendezVousCommande;
    private final TransactionTemplate transactionDuDepot;

    public NotificationEvenementListener(NotificationService notifications,
                                         RdvRepository rdvs,
                                         CommandeRepository commandes,
                                         InterventionRepository interventions,
                                         DemandeAnnulationRepository demandes,
                                         PaiementRepository paiements,
                                         RendezVousCommandeService rendezVousCommande,
                                         PlatformTransactionManager transactions) {
        this.transactionDuDepot = new TransactionTemplate(transactions);
        this.transactionDuDepot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.rendezVousCommande = rendezVousCommande;
        this.notifications = notifications;
        this.rdvs = rdvs;
        this.commandes = commandes;
        this.interventions = interventions;
        this.demandes = demandes;
        this.paiements = paiements;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surStatutRdv(RdvStatutModifieEvent evenement) {
        deposer("rendez-vous", evenement.referenceRdv(), () -> {
            var rdv = rdvs.findByReference(evenement.referenceRdv()).orElse(null);
            if (rdv == null) {
                return false;
            }
            if (evenement.origine() == RdvStatutModifieEvent.Origine.SUPPRESSION_DU_COMPTE) {
                // Le compte du client vient d'être effacé : rien ne lui est déposé. Le garage
                // apprend que le créneau est libre et pourquoi.
                notifications.deposerAuxAdministrateurs(TypeNotification.RDV_ANNULE_COMPTE_SUPPRIME,
                        CibleNotification.rendezVous(rdv.getReference()), rdv.getNumero());
                return true;
            }
            TypeNotification type = typePour(rdv.getStatut(), evenement.origine());
            // EN_ATTENTE n'est pas une transition décidée par le garage mais l'état de
            // départ d'une demande : le membre vient de la déposer, lui notifier son
            // propre geste n'apprend rien.
            if (type == null) {
                return false;
            }
            if (rdv.getStatut() == StatutRdv.ABSENT) {
                // Une prestation payée en ligne n'est pas perdue avec le rendez-vous manqué :
                // la notification dit au membre ce qu'il peut faire, et nomme son véhicule.
                var payee = rendezVousCommande.absencePayee(rdv.getReference());
                if (payee.isPresent()) {
                    var absence = payee.get();
                    // La suite se décide sur la commande : la notification y mène.
                    var commande = CibleNotification.commande(absence.commande());
                    if (absence.choixEnLigne()) {
                        notifications.deposer(rdv.getMembre(), TypeNotification.ABSENCE_A_REPLANIFIER,
                                commande, rdv.getNumero() + ", " + absence.vehicule());
                    } else {
                        notifications.deposer(rdv.getMembre(), absence.remboursementPossible()
                                        ? TypeNotification.ABSENCE_DATE_AVEC_LE_GARAGE
                                        : TypeNotification.ABSENCE_DATE_SANS_REMBOURSEMENT,
                                commande, absence.numeroCommande() + ", " + absence.vehicule());
                    }
                    return true;
                }
            }
            var cible = CibleNotification.rendezVous(rdv.getReference());
            if (evenement.origine() != RdvStatutModifieEvent.Origine.GARAGE && evenement.referenceCommande() != null) {
                // Annulé avec sa commande : le texte nomme la commande, d'où vient l'annulation.
                String numeroCommande = commandes.findByReference(evenement.referenceCommande())
                        .map(c -> c.getNumero()).orElse("");
                notifications.deposer(rdv.getMembre(), type, cible, rdv.getNumero(), numeroCommande);
                return true;
            }
            notifications.deposer(rdv.getMembre(), type, cible, rdv.getNumero());
            return true;
        });
    }

    /**
     * Le garage a déplacé le rendez-vous : « rendez-vous déplacé », jamais « confirmé »,
     * même pour une demande que le déplacement a confirmée. Le numéro seul, comme toute
     * notification : les créneaux sont dans le courriel et sur le détail.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surDeplacementRdv(RdvDeplaceEvent evenement) {
        deposer("rendez-vous", evenement.referenceRdv(), () -> {
            var rdv = rdvs.findByReference(evenement.referenceRdv()).orElse(null);
            if (rdv == null) {
                return false;
            }
            notifications.deposer(rdv.getMembre(), TypeNotification.RDV_DEPLACE,
                    CibleNotification.rendezVous(rdv.getReference()), rdv.getNumero());
            return true;
        });
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surCommandePayee(CommandePayeeEvent evenement) {
        deposer("commande", evenement.referenceCommande(), () -> {
            var commande = commandes.findByReference(evenement.referenceCommande()).orElse(null);
            if (commande == null) {
                return false;
            }
            notifications.deposer(commande.getMembre(), TypeNotification.COMMANDE_PAYEE,
                    CibleNotification.commande(commande.getReference()), commande.getNumero());
            return true;
        });
        deposer("commande a preparer", evenement.referenceCommande(), () -> {
            var commande = commandes.findByReference(evenement.referenceCommande()).orElse(null);
            if (commande == null) {
                return false;
            }
            if (notifications.deposerAuxAdministrateurs(TypeNotification.COMMANDE_A_PREPARER,
                    CibleNotification.commande(commande.getReference()), commande.getNumero()) == 0) {
                log.warn("Commande {} payée : aucun administrateur actif à notifier.",
                        commande.getNumero());
            }
            return true;
        });
    }

    /** Commande annulée faute de paiement : le membre est prévenu dans son espace. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surCommandeExpiree(CommandeExpireeEvent evenement) {
        deposer("commande", evenement.referenceCommande(), () -> {
            var commande = commandes.findByReference(evenement.referenceCommande()).orElse(null);
            if (commande == null) {
                return false;
            }
            notifications.deposer(commande.getMembre(), TypeNotification.COMMANDE_EXPIREE,
                    CibleNotification.commande(commande.getReference()), commande.getNumero());
            return true;
        });
    }

    /** Paiement reçu sur une commande annulée : chaque administrateur actif est prévenu. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surPaiementApresAnnulation(PaiementApresAnnulationEvent evenement) {
        deposer("paiement a rembourser", evenement.referenceCommande(), () -> {
            var commande = commandes.findByReference(evenement.referenceCommande()).orElse(null);
            if (commande == null) {
                return false;
            }
            if (notifications.deposerAuxAdministrateurs(TypeNotification.PAIEMENT_A_REMBOURSER,
                    CibleNotification.commande(commande.getReference()), commande.getNumero()) == 0) {
                log.warn("Paiement à rembourser sur la commande {} : aucun administrateur "
                        + "actif à notifier.", commande.getNumero());
            }
            return true;
        });
    }

    /**
     * Remboursement non abouti chez le prestataire (V1003) : chaque administrateur actif est
     * prévenu, avec la commande, d'où il rejoint le paiement à rembourser, et le membre aussi.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surRemboursementNonAbouti(RemboursementNonAboutiEvent evenement) {
        deposer("remboursement non abouti", evenement.referencePaiement(), () -> {
            var paiement = paiements.findByReference(evenement.referencePaiement()).orElse(null);
            if (paiement == null) {
                return false;
            }
            var commande = paiement.getCommande();
            var cible = CibleNotification.commande(commande.getReference());
            if (notifications.deposerAuxAdministrateurs(TypeNotification.REMBOURSEMENT_A_REPRENDRE, cible,
                    commande.getNumero()) == 0) {
                log.warn("Remboursement non abouti sur la commande {} : aucun administrateur actif à notifier.",
                        commande.getNumero());
            }
            notifications.deposer(commande.getMembre(), TypeNotification.REMBOURSEMENT_NON_ABOUTI, cible,
                    commande.getNumero());
            return true;
        });
    }

    /** Remboursement par virement noté aux paiements à rembourser : le membre est prévenu. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surRemboursementParVirement(RemboursementParVirementEvent evenement) {
        deposer("remboursement par virement", evenement.referencePaiement(), () -> {
            var paiement = paiements.findByReference(evenement.referencePaiement()).orElse(null);
            if (paiement == null) {
                return false;
            }
            var commande = paiement.getCommande();
            notifications.deposer(commande.getMembre(), TypeNotification.REMBOURSE_PAR_VIREMENT,
                    CibleNotification.commande(commande.getReference()), commande.getNumero());
            return true;
        });
    }

    /**
     * Demande de rétractation déposée : chaque administrateur actif est prévenu, la décision
     * étant due dans le délai de remboursement (F30, CDE, art. VI.50).
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surRetractationDemandee(RetractationDemandeeEvent evenement) {
        deposer("demande de rétractation", evenement.referenceDemande(), () -> {
            var demande = demandes.findByReference(evenement.referenceDemande()).orElse(null);
            if (demande == null) {
                return false;
            }
            String numero = demande.getCommande().getNumero();
            if (notifications.deposerAuxAdministrateurs(TypeNotification.RETRACTATION_DEMANDEE,
                    CibleNotification.commande(demande.getCommande().getReference()), numero) == 0) {
                log.warn("Demande de rétractation sur la commande {} : aucun administrateur actif à notifier.",
                        numero);
            }
            return true;
        });
    }

    /**
     * Dépassement de devis soumis à l'accord du membre (RM-15) : son titulaire le lit dans
     * son espace, que l'intervention vienne d'un rendez-vous, d'une commande ou d'une
     * entrée directe au garage. Second canal à côté du courriel.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surDepassementSoumis(DepassementSoumisEvent evenement) {
        deposer("depassement", evenement.referenceIntervention(), () -> {
            var intervention = interventions.findByReference(evenement.referenceIntervention())
                    .orElse(null);
            if (intervention == null) {
                return false;
            }
            var titulaire = intervention.titulaire();
            if (titulaire == null) {
                return false;
            }
            notifications.deposer(titulaire, TypeNotification.DEPASSEMENT_A_VALIDER,
                    CibleNotification.intervention(intervention.getReference()), intervention.getNumero());
            return true;
        });
    }

    /** Travaux ajoutés retirés par le garage avant la réponse du titulaire (RM-15). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surDepassementRetire(DepassementRetireEvent evenement) {
        deposerAuTitulaire("depassement retire", evenement.referenceIntervention(), TypeNotification.DEPASSEMENT_RETIRE);
    }

    /** Réponse du titulaire donnée hors du site et enregistrée par le garage (RM-15). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surReponseAuDepassementEnregistree(ReponseAuDepassementEnregistreeEvent evenement) {
        TypeNotification type = switch (evenement.moyen()) {
            case TELEPHONE -> evenement.accord() ? TypeNotification.DEPASSEMENT_ACCEPTE_PAR_TELEPHONE
                    : TypeNotification.DEPASSEMENT_REFUSE_PAR_TELEPHONE;
            case COMPTOIR -> evenement.accord() ? TypeNotification.DEPASSEMENT_ACCEPTE_AU_COMPTOIR
                    : TypeNotification.DEPASSEMENT_REFUSE_AU_COMPTOIR;
        };
        deposerAuTitulaire("reponse enregistree", evenement.referenceIntervention(), type);
    }

    private void deposerAuTitulaire(String objet, UUID referenceIntervention, TypeNotification type) {
        deposer(objet, referenceIntervention, () -> {
            var intervention = interventions.findByReference(referenceIntervention).orElse(null);
            if (intervention == null || intervention.titulaire() == null) {
                return false;
            }
            notifications.deposer(intervention.titulaire(), type,
                    CibleNotification.intervention(intervention.getReference()), intervention.getNumero());
            return true;
        });
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surInterventionTerminee(InterventionTermineeEvent evenement) {
        deposer("intervention", evenement.referenceIntervention(), () -> {
            var intervention = interventions.findByReference(evenement.referenceIntervention())
                    .orElse(null);
            if (intervention == null) {
                return false;
            }
            // titulaire() et non getRdv().getMembre() : depuis F12-b une intervention
            // peut naître d'une commande de services, sans aucun rendez-vous.
            var titulaire = intervention.titulaire();
            if (titulaire == null) {
                return false;
            }
            notifications.deposer(titulaire, TypeNotification.INTERVENTION_TERMINEE,
                    CibleNotification.intervention(intervention.getReference()), intervention.getNumero());
            return true;
        });
    }

    /**
     * Décision sur une annulation de commande payée (F30). Trois événements, trois textes qui
     * nomment leur auteur : la rétractation du membre acceptée (commande et note de crédit),
     * la commande annulée par le garage (commande, motif saisi, note de crédit, les mots du
     * courriel et de la page de la commande), la rétractation refusée (commande). Le motif
     * d'un refus n'est pas notifié : il reste sur la page de la commande, où la notification
     * mène.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void surDecisionRetractation(DecisionRetractationEvent evenement) {
        deposer("retractation", evenement.referenceDemande(), () -> {
            var demande = demandes.findByReference(evenement.referenceDemande()).orElse(null);
            if (demande == null) {
                return false;
            }
            var membre = demande.getCommande().getMembre();
            var cible = CibleNotification.commande(demande.getCommande().getReference());
            String numero = demande.getCommande().getNumero();
            if (demande.getStatut() == StatutDemandeAnnulation.VALIDEE && demande.getAvoir() != null) {
                if (demande.getOrigine() == OrigineAnnulation.GARAGE) {
                    notifications.deposer(membre, TypeNotification.COMMANDE_ANNULEE_PAR_LE_GARAGE, cible,
                            numero, demande.getMotifDecision(), demande.getAvoir().getNumero());
                } else {
                    notifications.deposer(membre, TypeNotification.RETRACTATION_ACCEPTEE, cible,
                            numero, demande.getAvoir().getNumero());
                }
                return true;
            }
            if (demande.getStatut() == StatutDemandeAnnulation.REFUSEE) {
                notifications.deposer(membre, TypeNotification.RETRACTATION_REFUSEE, cible, numero);
                return true;
            }
            return false;
        });
    }

    private static TypeNotification typePour(StatutRdv statut, RdvStatutModifieEvent.Origine origine) {
        return switch (statut) {
            case CONFIRME -> TypeNotification.RDV_CONFIRME;
            case REFUSE -> TypeNotification.RDV_REFUSE;
            case ANNULE -> switch (origine) {
                case GARAGE -> TypeNotification.RDV_ANNULE;
                case RETRACTATION -> TypeNotification.RDV_ANNULE_PAR_RETRACTATION;
                case ANNULATION_DE_LA_COMMANDE -> TypeNotification.RDV_ANNULE_AVEC_LA_COMMANDE;
                // Traitée avant : le client n'a plus de compte à qui déposer quoi que ce soit.
                case SUPPRESSION_DU_COMPTE -> null;
            };
            case HONORE -> TypeNotification.RDV_HONORE;
            case ABSENT -> TypeNotification.RDV_ABSENT;
            case EXPIRE -> TypeNotification.RDV_EXPIRE;
            case EN_ATTENTE -> null;
        };
    }

    /**
     * Enveloppe commune : dépose dans une transaction neuve et absorbe tout échec après une
     * ligne ERROR. Le {@link Supplier} rend {@code false} quand il n'y avait rien à notifier,
     * ce qui se distingue d'un échec.
     *
     * <p>La transaction est ouverte ici, pas par une annotation sur chaque écouteur. Avec
     * l'annotation, un refus de la base était attrapé plus bas, en WARN et sans trace, puis la
     * validation d'une transaction marquée pour annulation échouait après ce bloc : Spring en
     * gardait une ligne ERROR qui ne nommait ni l'objet ni sa référence. Ouverte ici, la
     * transaction échoue dans le {@code try}, validation comprise.</p>
     *
     * <p>ERROR et non WARN : une notification refusée est un défaut du code ou du schéma, une
     * colonne trop courte par exemple, pas un aléa. La ligne porte la trace et, par le motif
     * du journal, l'identifiant de la requête qui a fait l'action. Rien n'est relancé :
     * l'action du client ou du garage est faite.</p>
     */
    private void deposer(String objet, UUID reference, Supplier<Boolean> depot) {
        try {
            if (Boolean.FALSE.equals(transactionDuDepot.execute(statut -> depot.get()))) {
                log.debug("Aucune notification a deposer pour {} {}.", objet, reference);
            }
        } catch (RuntimeException e) {
            log.error("Notification non enregistrée pour {} {} : l'action qui l'a déclenchée reste faite.",
                    objet, reference, e);
        }
    }
}
