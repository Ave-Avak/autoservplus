package be.autoservplus.reservation.domain;

import jakarta.persistence.*;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;

/**
 * Regles de reservation propres au garage.
 *
 * <p>Ligne unique en V1 mono-tenant, identifiant fixe a 1. Chaque valeur est bornee
 * par une contrainte CHECK en base : une saisie aberrante est refusee par le moteur,
 * pas seulement par le formulaire. L enumeration des bornes est repetee ici pour que
 * la validation cote serveur produise un message lisible avant d atteindre la base.</p>
 */
@Entity
@Table(name = "parametre_atelier")
@EntityListeners(AuditingEntityListener.class)
public class ParametreAtelier {

    public static final short IDENTIFIANT_UNIQUE = 1;
    public static final Set<Integer> PAS_ADMIS = Set.of(15, 30, 45, 60);

    @Id
    @Column(name = "id", nullable = false)
    private short id = IDENTIFIANT_UNIQUE;

    @Column(name = "fuseau_horaire", nullable = false, length = 60)
    private String fuseauHoraire = "Europe/Brussels";

    @Column(name = "pas_minutes", nullable = false)
    private short pasMinutes = 30;

    @Column(name = "tampon_minutes", nullable = false)
    private short tamponMinutes = 10;

    @Column(name = "delai_minimal_heures", nullable = false)
    private short delaiMinimalHeures = 24;

    @Column(name = "horizon_jours", nullable = false)
    private short horizonJours = 60;

    @Column(name = "delai_annulation_heures", nullable = false)
    private short delaiAnnulationHeures = 24;

    @Column(name = "confirmation_automatique", nullable = false)
    private boolean confirmationAutomatique = true;

    @Column(name = "max_rdv_en_attente_par_membre", nullable = false)
    private short maxRdvEnAttenteParMembre = 3;

    @Column(name = "delai_rappel_heures", nullable = false)
    private short delaiRappelHeures = 24;

    /**
     * Jours, comptés depuis la conclusion d'une commande de prestations, au terme desquels le
     * garage s'engage à les avoir exécutées (V83) : seconde borne du récapitulatif.
     */
    @Column(name = "delai_engagement_jours", nullable = false)
    private short delaiEngagementJours = 30;

    @Column(name = "delai_reponse_heures", nullable = false)
    private short delaiReponseHeures = 24;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @LastModifiedBy
    @Column(name = "updated_by", length = 120)
    private String updatedBy;

    public ParametreAtelier() {
        // requis par JPA. La ligne est creee par la migration V13
    }

    public void modifier(String fuseauHoraire, int pasMinutes, int tamponMinutes,
                         int delaiMinimalHeures, int horizonJours, int delaiAnnulationHeures,
                         boolean confirmationAutomatique, int maxRdvEnAttenteParMembre) {
        ZoneId.of(fuseauHoraire); // leve une exception si le fuseau est inconnu
        exiger(PAS_ADMIS.contains(pasMinutes), "Le pas doit valoir 15, 30, 45 ou 60 minutes.");
        exiger(tamponMinutes >= 0 && tamponMinutes <= 120, "Le tampon doit etre compris entre 0 et 120 minutes.");
        exiger(delaiMinimalHeures >= 0 && delaiMinimalHeures <= 168, "Le delai minimal doit etre compris entre 0 et 168 heures.");
        exiger(horizonJours >= 1 && horizonJours <= 365, "L horizon doit etre compris entre 1 et 365 jours.");
        // La fenêtre d'exécution annoncée au client doit rester réservable en entier.
        exiger(horizonJours >= delaiEngagementJours,
                "L'horizon ne peut pas être plus court que le délai d'engagement.");
        exiger(delaiAnnulationHeures >= 0 && delaiAnnulationHeures <= 168, "Le delai d annulation doit etre compris entre 0 et 168 heures.");
        exiger(maxRdvEnAttenteParMembre >= 1 && maxRdvEnAttenteParMembre <= 20, "Le maximum de rendez-vous en attente doit etre compris entre 1 et 20.");

        this.fuseauHoraire = fuseauHoraire;
        this.pasMinutes = (short) pasMinutes;
        this.tamponMinutes = (short) tamponMinutes;
        this.delaiMinimalHeures = (short) delaiMinimalHeures;
        this.horizonJours = (short) horizonJours;
        this.delaiAnnulationHeures = (short) delaiAnnulationHeures;
        this.confirmationAutomatique = confirmationAutomatique;
        this.maxRdvEnAttenteParMembre = (short) maxRdvEnAttenteParMembre;
    }

    /**
     * Réglages de l'écran « Paramètres de réservation ». Tout est contrôlé avant la
     * première écriture : une valeur hors bornes laisse l'ensemble inchangé.
     */
    public void modifierReservation(boolean confirmationAutomatique, int delaiReponseHeures,
                                    int delaiMinimalHeures, int delaiAnnulationHeures,
                                    int delaiRappelHeures) {
        exiger(delaiReponseHeures >= 2 && delaiReponseHeures <= 168,
                "Le délai de réponse doit être compris entre 2 et 168 heures.");
        exiger(delaiMinimalHeures >= 0 && delaiMinimalHeures <= 168,
                "Le délai minimal doit être compris entre 0 et 168 heures.");
        exiger(delaiAnnulationHeures >= 0 && delaiAnnulationHeures <= 168,
                "Le délai d'annulation doit être compris entre 0 et 168 heures.");
        exiger(delaiRappelHeures >= 0 && delaiRappelHeures <= 168,
                "Le délai de rappel doit être compris entre 0 et 168 heures.");

        this.confirmationAutomatique = confirmationAutomatique;
        this.delaiReponseHeures = (short) delaiReponseHeures;
        this.delaiMinimalHeures = (short) delaiMinimalHeures;
        this.delaiAnnulationHeures = (short) delaiAnnulationHeures;
        this.delaiRappelHeures = (short) delaiRappelHeures;
    }

    /** Délai du rappel avant le début, de 0 à 168 heures. La valeur 0 désactive le rappel. */
    public void modifierRappel(int delaiRappelHeures) {
        exiger(delaiRappelHeures >= 0 && delaiRappelHeures <= 168,
                "Le délai de rappel doit être compris entre 0 et 168 heures.");
        this.delaiRappelHeures = (short) delaiRappelHeures;
    }

    /**
     * Délai de réponse du garage en mode manuel, de 2 à 168 heures. Deux heures au moins :
     * c'est la marge que la proposition des créneaux laisse au garage pour répondre.
     */
    public void modifierDelaiReponse(int delaiReponseHeures) {
        exiger(delaiReponseHeures >= 2 && delaiReponseHeures <= 168,
                "Le délai de réponse doit être compris entre 2 et 168 heures.");
        this.delaiReponseHeures = (short) delaiReponseHeures;
    }

    /**
     * Délai d'engagement, de {@link #DELAI_ENGAGEMENT_MINIMAL} jours à l'horizon de
     * réservation : au-delà, aucun rendez-vous ne pourrait être pris dans la fenêtre annoncée.
     */
    public void modifierDelaiEngagement(int jours) {
        exiger(jours >= DELAI_ENGAGEMENT_MINIMAL && jours <= horizonJours,
                "Le délai d'engagement doit être compris entre " + DELAI_ENGAGEMENT_MINIMAL
                        + " jours et l'horizon de réservation.");
        this.delaiEngagementJours = (short) jours;
    }

    /**
     * Sans demande d'exécution pendant le délai de rétractation de quatorze jours, le premier
     * jour possible est le quinzième : la fenêtre doit au moins le contenir.
     */
    public static final int DELAI_ENGAGEMENT_MINIMAL = 15;

    public short getDelaiEngagementJours() { return delaiEngagementJours; }

    private static void exiger(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    // --- vues typees, pour que les services ne manipulent pas des entiers nus ------

    public ZoneId zone() { return ZoneId.of(fuseauHoraire); }
    public Duration pas() { return Duration.ofMinutes(pasMinutes); }
    public Duration tampon() { return Duration.ofMinutes(tamponMinutes); }
    public Duration delaiMinimal() { return Duration.ofHours(delaiMinimalHeures); }
    public Duration horizon() { return Duration.ofDays(horizonJours); }
    public Duration delaiAnnulation() { return Duration.ofHours(delaiAnnulationHeures); }
    public Duration delaiRappel() { return Duration.ofHours(delaiRappelHeures); }
    public Duration delaiReponse() { return Duration.ofHours(delaiReponseHeures); }
    public boolean rappelActif() { return delaiRappelHeures > 0; }

    public String getFuseauHoraire() { return fuseauHoraire; }
    public short getPasMinutes() { return pasMinutes; }
    public short getTamponMinutes() { return tamponMinutes; }
    public short getDelaiMinimalHeures() { return delaiMinimalHeures; }
    public short getHorizonJours() { return horizonJours; }
    public short getDelaiAnnulationHeures() { return delaiAnnulationHeures; }
    public boolean isConfirmationAutomatique() { return confirmationAutomatique; }
    public short getMaxRdvEnAttenteParMembre() { return maxRdvEnAttenteParMembre; }
    public short getDelaiRappelHeures() { return delaiRappelHeures; }
    public short getDelaiReponseHeures() { return delaiReponseHeures; }
    public Instant getUpdatedAt() { return updatedAt; }
}