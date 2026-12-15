package be.autoservplus.notification.domain;

/**
 * Cycle de vie d'une notification, aligné sur le CHECK {@code ck_notification_statut}
 * du socle V7.
 *
 * <p>{@code ARCHIVEE} est admis par la base mais n'est pas employé en V1 : l'écran
 * ne propose que « marquer comme lue ». La valeur reste déclarée pour que l'enum
 * couvre le CHECK : un statut présent en base et absent de l'enum ferait échouer la
 * lecture d'une ligne posée par une version ultérieure.</p>
 */
public enum StatutNotification {

    NON_LUE,
    LUE,
    ARCHIVEE
}
