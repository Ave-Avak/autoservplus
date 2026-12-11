package be.autoservplus.notification.domain;

import be.autoservplus.identite.domain.TypeUtilisateur;

/**
 * Motif d'une notification in-app (BL-6). Stocké en clair dans
 * {@code notification.type} (varchar 40), et surtout <b>clé de rendu</b> : c'est lui
 * qui designe les libellés i18n affiches, pas le texte fige en base.
 *
 * <p><b>Pourquoi le type porte le rendu.</b> Les colonnes {@code titre} et
 * {@code corps} du socle V7 supposaient un texte redige au moment de l'écriture. Le
 * projet est devenu trilingue depuis : un texte figé à l'écriture serait rendu dans
 * la langue de l'événement (souvent une action d'administrateur), pas dans celle du
 * membre qui le lit. Le rendu se fait donc à la <b>lecture</b>, depuis ce type et
 * l'argument conservé. Les deux colonnes du socle restent remplies (elles sont
 * {@code NOT NULL}) et servent de trace lisible en base.</p>
 *
 * <p>Chaque valeur résout deux clés : {@code notification.type.<NOM>.titre} et
 * {@code notification.type.<NOM>.corps}, cette dernière prenant les valeurs gardées par la
 * notification (numéro de rendez-vous, de commande, d'intervention ou d'avoir, motif) en
 * paramètres, dans leur ordre.
 *
 * <p>Un type par événement, qui nomme son auteur : un même type ne sert jamais à deux
 * événements, sans quoi le membre lit le texte de l'autre (« le garage a annulé » pour sa
 * propre rétractation).</p>
 * <p>{@link #MESSAGE_RECU} a un second corps pour l'administrateur, voir
 * {@link #cleCorps(TypeUtilisateur)}.</p>
 */
public enum TypeNotification {

    RDV_CONFIRME,
    RDV_REFUSE,
    RDV_ANNULE,
    RDV_HONORE,
    RDV_ABSENT,
    /** Rendez-vous manqué d'une prestation payée en ligne : elle redevient à planifier. */
    ABSENCE_A_REPLANIFIER,
    /** Deuxième absence sur le véhicule : le garage fixe le rendez-vous, ou rembourse. */
    ABSENCE_DATE_AVEC_LE_GARAGE,
    /**
     * Deuxième absence, commande entamée : le garage fixe le rendez-vous, sans remboursement entier.
     * Le nom tient dans les 40 caractères de la colonne {@code notification.type}.
     */
    ABSENCE_DATE_SANS_REMBOURSEMENT,
    COMMANDE_PAYEE,
    INTERVENTION_TERMINEE,
    /** Travaux supplémentaires soumis à l'accord du titulaire de l'intervention (RM-15). */
    DEPASSEMENT_A_VALIDER,
    /** Travaux supplémentaires retirés par le garage avant la réponse du titulaire : son accord n'est plus demandé. */
    DEPASSEMENT_RETIRE,
    /**
     * Réponse du titulaire sur des travaux supplémentaires, donnée par téléphone ou au comptoir
     * et enregistrée par le garage : un type par réponse et par moyen, pour que le texte se lise
     * dans la langue du titulaire. Sa trace écrite, s'il n'a pas répondu ainsi.
     */
    DEPASSEMENT_ACCEPTE_PAR_TELEPHONE,
    DEPASSEMENT_ACCEPTE_AU_COMPTOIR,
    DEPASSEMENT_REFUSE_PAR_TELEPHONE,
    DEPASSEMENT_REFUSE_AU_COMPTOIR,
    /**
     * Note de crédit émise, sans dire pourquoi. Gardé pour les notifications déposées avant
     * V89_6, qui servait à la rétractation acceptée comme à l'annulation par le garage :
     * plus aucun dépôt ne l'emploie, son texte reste vrai dans les deux cas.
     */
    AVOIR_EMIS,
    /** Rétractation du membre acceptée : la commande et sa note de crédit. */
    RETRACTATION_ACCEPTEE,
    /** Commande annulée et remboursée par le garage : la commande, le motif saisi, la note de crédit. */
    COMMANDE_ANNULEE_PAR_LE_GARAGE,
    /** Rendez-vous annulé parce que la rétractation de sa commande est acceptée. */
    RDV_ANNULE_PAR_RETRACTATION,
    /** Rendez-vous annulé parce que le garage a annulé sa commande. */
    RDV_ANNULE_AVEC_LA_COMMANDE,
    /** Rendez-vous annulé parce que son client a supprimé son compte, adressé à chaque administrateur actif. */
    RDV_ANNULE_COMPTE_SUPPRIME,
    RETRACTATION_REFUSEE,
    /** Nouveau message dans un fil de discussion (BL-5) : vise le membre ou le garage. */
    MESSAGE_RECU,
    /** Avis déposé sur une intervention, adressé à chaque administrateur actif (BL-4). */
    AVIS_DEPOSE,
    /** Nouvelle demande de rendez-vous, adressée à chaque administrateur actif (F16). */
    RDV_DEMANDE,
    /** Demande toujours en attente à mi-délai, adressée à chaque administrateur actif. */
    RDV_RELANCE,
    /** Demande restée sans réponse à son échéance, adressée au membre. */
    RDV_EXPIRE,
    /** Rendez-vous déplacé par le membre, adressé à chaque administrateur actif. */
    RDV_MODIFIE,
    /** Rendez-vous déplacé par le garage, adressé au membre. */
    RDV_DEPLACE,
    /** Rendez-vous des prestations payées en ligne fixé par le garage, adressé au membre. */
    RDV_PLANIFIE,
    /**
     * Commande payée qui attend le garage, adressée à chaque administrateur actif (F14).
     * Distincte de COMMANDE_PAYEE, qui annonce au membre que son paiement est reçu.
     */
    COMMANDE_A_PREPARER,
    /**
     * Paiement encaissé sur une commande déjà annulée, à rembourser depuis le
     * back-office. Adressée à chaque administrateur actif.
     */
    PAIEMENT_A_REMBOURSER,
    /**
     * Remboursement accepté par le prestataire puis non abouti (V1003), à rembourser par
     * virement depuis le back-office. Adressée à chaque administrateur actif.
     */
    REMBOURSEMENT_A_REPRENDRE,
    /** Le même événement, adressé au membre : le garage le contacte pour un virement. */
    REMBOURSEMENT_NON_ABOUTI,
    /** Le garage a remboursé le membre par virement, après un refus ou un échec du prestataire. */
    REMBOURSE_PAR_VIREMENT,
    /**
     * Créneau choisi au récapitulatif devenu indisponible avant la confirmation du paiement
     * (V89_7, V993), par une fermeture que le garage a posée entre-temps le plus souvent : la
     * prestation est payée et reste à planifier. Adressée au membre, avec la commande et le
     * véhicule. Sert quand la rétractation n'est plus possible, commande entamée ou délai passé.
     */
    CRENEAU_CHOISI_PRIS,
    /**
     * Même événement, quand rien de la commande n'est entamé : le membre choisit une autre date
     * ou se rétracte de la commande, jusqu'au jour donné en troisième valeur, date ISO.
     */
    CRENEAU_PRIS_AVEC_RETRACTATION,
    /** Commande annulée faute de paiement à l'échéance (RM-21), adressée au membre. */
    COMMANDE_EXPIREE,
    /**
     * Demande de rétractation déposée par un membre, à décider dans le délai de
     * remboursement (F30, VI.50). Adressée à chaque administrateur actif.
     */
    RETRACTATION_DEMANDEE;

    /** Clé i18n du titre affiche. */
    public String cleTitre() {
        return "notification.type." + name() + ".titre";
    }

    /** Clé i18n du corps affiche. Le message attend les valeurs de la notification en {0}, {1}, {2}. */
    public String cleCorps() {
        return "notification.type." + name() + ".corps";
    }

    /**
     * Clé i18n du corps pour ce lecteur. Un administrateur lit {@link #MESSAGE_RECU} sous une
     * clé propre, dont l'argument est le numéro du fil et non son sujet (Q-H-27) : la
     * notification reste chez lui après la suppression du compte du membre.
     */
    public String cleCorps(TypeUtilisateur lecteur) {
        if (this == MESSAGE_RECU && lecteur != TypeUtilisateur.MEMBRE) {
            return "notification.type.MESSAGE_RECU.garage.corps";
        }
        return cleCorps();
    }
}
