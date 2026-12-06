package be.autoservplus.intervention.domain;

/**
 * Moyen par lequel le client a répondu au garage, hors du site, sur des travaux ajoutés à son
 * dossier (RM-15). Le garage l'enregistre avec la réponse : la chronologie et le journal
 * gardent qui l'a saisie, quand, et comment le client l'a donnée, et le client en reçoit la
 * trace écrite dans son espace. C'est au garage de prouver l'accord en cas de litige.
 */
public enum MoyenDeReponse {
    TELEPHONE,
    COMPTOIR
}
