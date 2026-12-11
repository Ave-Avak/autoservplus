package be.autoservplus.retractation.service;

/**
 * Raison pour laquelle le contrôle automatique refuse une demande de rétractation
 * (F30, RM-23).
 *
 * <p>Un enum plutôt qu'un message : la couche web le traduit en clé i18n, si bien
 * que le service ne fabrique aucune chaîne destinée à l'utilisateur. C'est aussi ce
 * qui permet aux tests d'assertar la <b>raison</b> du refus et pas seulement le fait
 * qu'il y en ait eu un : deux gardes différentes qui rendraient le même message
 * passeraient l'une pour l'autre.</p>
 *
 * <p>Cette liste ne couvre que ce que le système <b>sait</b>. Les exceptions légales
 * qui dépendent de l'état physique de la pièce (montée, déballée, abîmée) n'y
 * figurent pas : elles sont constatées par l'atelier et opposées à la validation,
 * avec motif libre. C'est toute la raison d'être du flux en deux temps.</p>
 */
public enum MotifRefusRetractation {

    /** Rien à rembourser : le paiement n'a pas abouti, la commande n'a pas été encaissée. */
    COMMANDE_NON_PAYEE,

    /**
     * Les quatorze jours légaux sont ecoules (CDE, art. VI.47). Le délai court depuis
     * la conclusion de la commande : voir {@code RetractationService}.
     */
    DELAI_EXPIRE,

    /** Une demande est déjà pendante sur cette commande : rien à ajouter, il faut attendre. */
    DEMANDE_DEJA_EN_COURS,

    /** La commande a déjà été remboursée, ou annulée faute de paiement : plus rien à rétracter. */
    COMMANDE_CLOTUREE,

    /**
     * Service pleinement exécuté après renonciation VI.53 (F12-b).
     *
     * <p>Les DEUX conditions sont requises, et c'est tout l'objet de ce motif :
     * l'article VI.53, 1° du Code de droit économique fait perdre le droit de
     * rétractation seulement quand le service a été <b>pleinement exécuté</b> ET que le
     * consommateur avait donné son accord préalable exprès. Une renonciation cochée sur
     * un service pas encore exécuté ne suffit pas : le client garde son droit tant que
     * rien n'a été fait.</p>
     */
    SERVICE_EXECUTE_APRES_RENONCIATION
}
