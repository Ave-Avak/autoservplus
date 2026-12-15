package be.autoservplus.reservation.service;

import java.util.UUID;

/**
 * Événement applicatif publie à chaque transition de statut d'un rendez-vous décidée
 * par le garage (F16).
 *
 * <p>Même modèle que {@code CommandePayeeEvent} : la référence seule, jamais l'entité.
 * Le listener s'exécute après commit, hors de la session Hibernate d'origine, et lit
 * alors le statut <b>réellement committe</b> plutôt qu'une valeur figée au moment de la
 * publication.</p>
 *
 * <p><b>Un seul événement pour les cinq transitions</b> (confirme, refuse, annule,
 * honore, absent), et non cinq événements : elles déclenchent toutes le même geste,
 * prévenir le membre que son dossier a bougé. Le listener lit le statut d'arrivée pour
 * choisir le libellé. Scinder l'événement obligerait à le republier à chaque nouvelle
 * transition ajoutée à la machine à états.</p>
 *
 * <p>Publie depuis le point d'écriture unique {@code AdminRdvService.ecrire} : aucune
 * transition ne peut lui échapper, y compris celles ajoutées plus tard.</p>
 */
public record RdvStatutModifieEvent(UUID referenceRdv, Origine origine, UUID referenceCommande) {

    /**
     * Ce qui a décidé la transition. Une annulation n'a pas le même auteur selon qu'elle vient
     * du garage sur ce rendez-vous, de la rétractation du membre ou de l'annulation de la
     * commande par le garage, et la notification le dit (même événement, mêmes mots).
     */
    public enum Origine {
        GARAGE,
        RETRACTATION,
        ANNULATION_DE_LA_COMMANDE,
        /** Rendez-vous annulé parce que son client a supprimé son compte : seul le garage est averti. */
        SUPPRESSION_DU_COMPTE
    }

    /** Transition décidée par le garage sur ce rendez-vous, ou par la tâche planifiée. */
    public RdvStatutModifieEvent(UUID referenceRdv) {
        this(referenceRdv, Origine.GARAGE, null);
    }
}
