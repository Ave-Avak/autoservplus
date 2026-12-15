package be.autoservplus.notification.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Objet dont parle une notification : son type et sa référence publique (V89_6).
 *
 * <p>Aucune adresse n'est stockée. Le lien se construit à l'affichage, d'après le type et
 * le lecteur (membre ou garage) : une route qui change ne laisse pas de lien mort en base,
 * et une valeur stockée ne peut pas mener hors du site. La page ouverte garde son propre
 * contrôle d'accès.</p>
 */
public record CibleNotification(Objet objet, UUID reference) {

    /** Valeurs de la colonne {@code notification.cible_type}, contrainte {@code ck_notification_cible}. */
    public enum Objet {
        COMMANDE,
        RENDEZ_VOUS,
        INTERVENTION,
        /** Fil de la messagerie. */
        FIL
    }

    public CibleNotification {
        Objects.requireNonNull(objet, "objet");
        Objects.requireNonNull(reference, "reference");
    }

    public static CibleNotification commande(UUID reference) {
        return new CibleNotification(Objet.COMMANDE, reference);
    }

    public static CibleNotification rendezVous(UUID reference) {
        return new CibleNotification(Objet.RENDEZ_VOUS, reference);
    }

    public static CibleNotification intervention(UUID reference) {
        return new CibleNotification(Objet.INTERVENTION, reference);
    }

    public static CibleNotification fil(UUID reference) {
        return new CibleNotification(Objet.FIL, reference);
    }

    /**
     * Chemin de la page de l'objet pour ce lecteur. Le garage ouvre la page du back-office,
     * le membre celle de son espace.
     */
    public String chemin(boolean garage) {
        String prefixe = switch (objet) {
            case COMMANDE -> garage ? "/admin/commandes/" : "/commandes/";
            case RENDEZ_VOUS -> garage ? "/admin/rendez-vous/" : "/mes-rendez-vous/";
            case INTERVENTION -> garage ? "/admin/interventions/" : "/mes-interventions/";
            case FIL -> garage ? "/admin/messages/" : "/mes-messages/";
        };
        return prefixe + reference;
    }
}
