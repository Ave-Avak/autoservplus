package be.autoservplus.identite.domain;

/**
 * Objets dont l'acceptation est tracée dans la table {@code consentement}.
 * Les valeurs collent au CHECK {@code ck_consentement_type} : le schéma en base
 * fait foi. Le dictionnaire évoque en plus un type RETRAIT que le CHECK n'admet
 * pas : en base réelle, le retrait se modélise par une nouvelle ligne
 * {@code accorde = false}, pas par un type dédié (divergence consignée).
 */
public enum TypeDocumentConsentement {
    CGV,
    POLITIQUE_CONFIDENTIALITE,

    /**
     * Type générique du socle V1, conservé par le CHECK mais plus employé : depuis
     * F25 le consentement aux cookies se prouve <b>finalité par finalité</b>, un
     * booléen unique ne pouvant pas restituer un choix personnalise.
     */
    COOKIES,

    NEWSLETTER,

    /**
     * Mesure d'audience. Finalité optionnelle : refusée par défaut, elle n'est
     * accordée que par un geste explicite (aucune case pre-cochée, exigence de
     * l'Autorité de Protection des Données).
     */
    COOKIES_ANALYTIQUE,

    /** Publicité ciblée. Finalité optionnelle, refusée par défaut comme la précédente. */
    COOKIES_MARKETING,

    /**
     * Renonciation au droit de rétractation pour un service pleinement exécuté avant
     * la fin des quatorze jours (F12, art. VI.53 CDE). C'est la PREUVE. L'état lu par
     * F30 pour décider est {@code commande.renonciation_vi53}.
     */
    RENONCIATION_RETRACTATION
}
