package be.autoservplus.intervention.service;

import be.autoservplus.common.exception.RefusTraduit;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Clôture refusée avant toute écriture : la facture d'atelier qu'elle émet (A15, RM-17)
 * exige un client (Q-H-14) et son adresse (art. 5 AR n° 1, Q-H-23), et tout document remis
 * pour des travaux sur un véhicule porte son numéro de châssis et son kilométrage (arrêté
 * royal du 30 septembre 2004, art. 1). Un relevé qui recule attend une confirmation.
 */
public class ClotureRefuseeException extends RefusTraduit {

    /** Compte dont l'adresse manque, pour le lien de l'écran vers sa modification. */
    private final transient UUID compteACompleter;

    /** Relevé précédent du véhicule quand le nouveau lui est inférieur, pour la phrase de l'écran. */
    private final transient Integer dernierKilometrage;
    private final transient LocalDate dernierReleveLe;

    /** Châssis du véhicule et châssis saisi quand ils diffèrent, pour la phrase de l'écran. */
    private transient String chassisConnu;
    private transient String chassisSaisi;

    private ClotureRefuseeException(String cle, String message, UUID compteACompleter) {
        this(cle, message, compteACompleter, null, null);
    }

    private ClotureRefuseeException(String cle, String message, UUID compteACompleter,
                                    Integer dernierKilometrage, LocalDate dernierReleveLe) {
        super(cle, message);
        this.compteACompleter = compteACompleter;
        this.dernierKilometrage = dernierKilometrage;
        this.dernierReleveLe = dernierReleveLe;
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
                "Le kilométrage relevé manque : un document de travaux sur un véhicule le mentionne.", null);
    }

    /**
     * Le relevé est inférieur au relevé précédent du véhicule : la clôture attend que le
     * garage le confirme, après avoir relu le compteur.
     */
    static ClotureRefuseeException releveInferieur(int dernierKilometrage, LocalDate dernierReleveLe) {
        return new ClotureRefuseeException("admin.intervention.erreur.releve-inferieur",
                "Le kilométrage relevé est inférieur au dernier relevé de %d km du %s."
                        .formatted(dernierKilometrage, dernierReleveLe), null, dernierKilometrage, dernierReleveLe);
    }

    /**
     * Le numéro de châssis saisi diffère de celui du véhicule : la clôture attend que le
     * garage confirme le remplacement, après avoir relu la plaque du constructeur.
     */
    static ClotureRefuseeException chassisDifferent(String connu, String saisi) {
        ClotureRefuseeException refus = new ClotureRefuseeException("admin.intervention.erreur.chassis-different",
                "Le numéro de châssis saisi diffère de celui du véhicule.", null);
        refus.chassisConnu = connu;
        refus.chassisSaisi = saisi;
        return refus;
    }

    /** Le refus attend la confirmation du remplacement du numéro de châssis. */
    public boolean chassisAConfirmer() {
        return chassisConnu != null;
    }

    public String getChassisConnu() {
        return chassisConnu;
    }

    public String getChassisSaisi() {
        return chassisSaisi;
    }

    static ClotureRefuseeException kilometrageInvalide() {
        return new ClotureRefuseeException("admin.intervention.erreur.kilometrage-invalide",
                "Le kilométrage relevé n'est pas un nombre entier de sept chiffres au plus.", null);
    }

    static ClotureRefuseeException chassisManquant() {
        return new ClotureRefuseeException("admin.intervention.erreur.chassis-manquant",
                "Le numéro de châssis manque : un document de travaux sur un véhicule le mentionne.", null);
    }

    static ClotureRefuseeException chassisTropLong() {
        return new ClotureRefuseeException("admin.intervention.erreur.chassis-longueur",
                "Le numéro de châssis dépasse la longueur admise.", null);
    }

    /** Référence du compte à compléter, ou {@code null} quand le refus ne tient pas à l'adresse. */
    public UUID getCompteACompleter() {
        return compteACompleter;
    }

    /** Le refus attend la confirmation d'un relevé inférieur au précédent. */
    public boolean attendUneConfirmation() {
        return dernierKilometrage != null;
    }

    public Integer getDernierKilometrage() {
        return dernierKilometrage;
    }

    public LocalDate getDernierReleveLe() {
        return dernierReleveLe;
    }
}
