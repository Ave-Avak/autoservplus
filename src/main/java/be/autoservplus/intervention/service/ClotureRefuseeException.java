package be.autoservplus.intervention.service;

import be.autoservplus.common.exception.RefusTraduit;

import java.util.UUID;

/**
 * Clôture refusée avant toute écriture : la facture d'atelier qu'elle émet (A15, RM-17)
 * exige un client (Q-H-14), son adresse (art. 5 AR n° 1, Q-H-23), et le numéro de châssis
 * et le kilométrage du véhicule (arrêté royal du 30 septembre 2004, art. 1).
 */
public class ClotureRefuseeException extends RefusTraduit {

    /** Compte dont l'adresse manque, pour le lien de l'écran vers sa modification. */
    private final transient UUID compteACompleter;

    private ClotureRefuseeException(String cle, String message, UUID compteACompleter) {
        super(cle, message);
        this.compteACompleter = compteACompleter;
    }

    static ClotureRefuseeException sansTitulaire() {
        return new ClotureRefuseeException("admin.intervention.erreur.sans-titulaire",
                "Aucun client n'est rattaché à l'intervention : sa facture ne peut pas être émise.", null);
    }

    static ClotureRefuseeException adresseIncomplete(UUID compte) {
        return new ClotureRefuseeException("admin.intervention.erreur.adresse-client",
                "L'adresse du client manque : une facture porte le nom et l'adresse du client.", compte);
    }

    static ClotureRefuseeException kilometrageManquant() {
        return new ClotureRefuseeException("admin.intervention.erreur.kilometrage-manquant",
                "Le kilométrage relevé manque : une facture de travaux sur un véhicule le mentionne.", null);
    }

    static ClotureRefuseeException kilometrageInvalide() {
        return new ClotureRefuseeException("admin.intervention.erreur.kilometrage-invalide",
                "Le kilométrage relevé n'est pas un nombre entier de sept chiffres au plus.", null);
    }

    static ClotureRefuseeException chassisManquant() {
        return new ClotureRefuseeException("admin.intervention.erreur.chassis-manquant",
                "Le numéro de châssis manque : une facture de travaux sur un véhicule le mentionne.", null);
    }

    static ClotureRefuseeException chassisTropLong() {
        return new ClotureRefuseeException("admin.intervention.erreur.chassis-longueur",
                "Le numéro de châssis dépasse la longueur admise.", null);
    }

    /** Référence du compte à compléter, ou {@code null} quand le refus ne tient pas à l'adresse. */
    public UUID getCompteACompleter() {
        return compteACompleter;
    }
}
