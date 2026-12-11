package be.autoservplus.reservation.domain;

/**
 * Cycle de vie d'un rendez-vous.
 *
 * <p>EN_ATTENTE : demande par le membre, pas encore validée par le garage.
 * CONFIRME : accepté par le garage. REFUSE : décliné avec motif.
 * ANNULE : retire par le membre, ou par le garage qui ne peut plus tenir le créneau
 * (depuis EN_ATTENTE comme depuis CONFIRME). HONORE : le membre s'est présenté.
 * ABSENT : le membre ne s'est pas présente. EXPIRE : demande restée sans réponse du
 * garage à son échéance, en mode de confirmation manuelle.</p>
 */
public enum StatutRdv {
    EN_ATTENTE,
    CONFIRME,
    REFUSE,
    ANNULE,
    HONORE,
    ABSENT,
    EXPIRE;

    /** Un rendez-vous encore modifiable par le membre. */
    public boolean estEnCours() {
        return this == EN_ATTENTE || this == CONFIRME;
    }

    /** Un rendez-vous dont le créneau doit être libéré. */
    public boolean libereLeCreneau() {
        return this == REFUSE || this == ANNULE || this == EXPIRE;
    }

    /** Transitions autorisees (RM-10, version implementee a sept états). */
    public boolean peutPasserA(StatutRdv cible) {
        return switch (this) {
            case EN_ATTENTE -> cible == CONFIRME || cible == REFUSE || cible == ANNULE || cible == EXPIRE;
            case CONFIRME   -> cible == HONORE || cible == ABSENT || cible == ANNULE;
            case REFUSE, ANNULE, HONORE, ABSENT, EXPIRE -> false;
        };
    }
}