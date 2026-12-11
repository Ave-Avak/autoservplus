package be.autoservplus.identite.domain;

/** Cycle de vie d'un compte, de l'inscription à la suppression. */
public enum StatutUtilisateur {
    EN_ATTENTE_VALIDATION,
    ACTIF,
    SUSPENDU,
    SUPPRIME
}