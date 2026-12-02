package be.autoservplus.api.domain;

/**
 * Ce qu'une clé d'API autorise sur le catalogue, choisi à la création (Q-S-8). Deux portées
 * et non une : une clé sans suppression qui tente un DELETE reçoit un 403, refus démontrable.
 */
public enum PorteeClefApi {

    /** POST et PUT. */
    ECRITURE,

    /** DELETE. */
    SUPPRESSION
}
