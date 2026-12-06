package be.autoservplus.vente.service;

import java.util.List;
import java.time.Instant;
import be.autoservplus.reservation.web.dto.CreneauVue;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import be.autoservplus.reservation.service.ReglesDeCreneau;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.vente.domain.DelaiRetractation;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;

/**
 * Fenêtre d'exécution d'une prestation payée en ligne, annoncée au récapitulatif (CDE, art.
 * VI.45, § 1er, 7°) : du premier jour possible au jour où le garage s'engage à avoir exécuté.
 *
 * <p>Le premier jour est le lendemain de la conclusion avec une demande d'exécution pendant
 * le délai de rétractation (art. VI.46, § 8), sinon le lendemain de la fin de ce délai (art.
 * VI.51, § 4, 1°, b), et jamais avant le premier jour ouvert à la réservation. La seconde
 * borne suit le délai d'engagement du garage, compté depuis la conclusion.</p>
 *
 * <p>Les créneaux suivent les règles d'une prestation payée ({@link ReglesDeCreneau#PRESTATION_PAYEE}) :
 * délai minimal et horizon, sans le temps de réponse du mode manuel.</p>
 */
@Component
public class FenetreExecution {

    private final RdvService rdvs;
    private final ParametreAtelierRepository parametres;
    private final FuseauGarage fuseau;
    private final Clock horloge;

    public FenetreExecution(RdvService rdvs, ParametreAtelierRepository parametres, FuseauGarage fuseau,
                            Clock horloge) {
        this.rdvs = rdvs;
        this.parametres = parametres;
        this.fuseau = fuseau;
        this.horloge = horloge;
    }

    public record Fenetre(LocalDate aPartirDu, LocalDate auPlusTard) {
    }

    public Fenetre pour(LocalDate conclusion, boolean renonciationVi53) {
        LocalDate permis = renonciationVi53
                ? conclusion.plusDays(1)
                : DelaiRetractation.dernierJour(conclusion).plusDays(1);
        LocalDate reservable = rdvs.premierJourReservable(ReglesDeCreneau.PRESTATION_PAYEE);
        LocalDate aPartirDu = permis.isAfter(reservable) ? permis : reservable;
        LocalDate engagement = conclusion.plusDays(parametres.courants().getDelaiEngagementJours());
        return new Fenetre(aPartirDu, engagement.isBefore(aPartirDu) ? aPartirDu : engagement);
    }

    /** Fenêtre d'une commande conclue maintenant, pour le récapitulatif. */
    public Fenetre siConclueAujourdhui(boolean renonciationVi53) {
        return pour(fuseau.jour(horloge.instant()), renonciationVi53);
    }

    /**
     * Heures de départ d'un jour de la fenêtre pour cette durée. Aucune hors de la fenêtre ni
     * au-delà de l'horizon de réservation : le récapitulatif ne propose que ce que la
     * commande acceptera.
     */
    public List<CreneauVue> creneauxDuJour(Fenetre fenetre, LocalDate jour, int dureeMinutes) {
        return creneauxDuJour(fenetre, jour, dureeMinutes, null);
    }

    /** Mêmes heures, les créneaux que ce client retient encore comptant comme libres (V993). */
    public List<CreneauVue> creneauxDuJour(Fenetre fenetre, LocalDate jour, int dureeMinutes, Long membreQuiRetient) {
        if (jour == null || jour.isBefore(fenetre.aPartirDu()) || jour.isAfter(dernierJour(fenetre))) {
            return List.of();
        }
        return rdvs.creneauxPourDuree(jour, dureeMinutes, membreQuiRetient, ReglesDeCreneau.PRESTATION_PAYEE);
    }

    /** Le créneau qui commence à cet instant est-il proposé, et libre, dans la fenêtre ? */
    public boolean creneauLibre(Fenetre fenetre, Instant debut, int dureeMinutes) {
        String valeur = debut.toString();
        return creneauxDuJour(fenetre, fuseau.jour(debut), dureeMinutes).stream()
                .anyMatch(creneau -> valeur.equals(creneau.valeur()));
    }

    /** Le jour de cet instant tombe-t-il dans la fenêtre et l'horizon de réservation ? */
    public boolean dansLaFenetre(Fenetre fenetre, Instant debut) {
        LocalDate jour = fuseau.jour(debut);
        return !jour.isBefore(fenetre.aPartirDu()) && !jour.isAfter(dernierJour(fenetre));
    }

    private LocalDate dernierJour(Fenetre fenetre) {
        LocalDate dernier = rdvs.dernierJourReservable();
        return fenetre.auPlusTard().isBefore(dernier) ? fenetre.auPlusTard() : dernier;
    }

    /** Jours de la fenêtre qui ont une heure libre pour cette durée (K14). */
    public List<LocalDate> joursReservables(Fenetre fenetre, int dureeMinutes, Long membreQuiRetient) {
        return rdvs.joursReservables(fenetre.aPartirDu(), dernierJour(fenetre), dureeMinutes, membreQuiRetient,
                ReglesDeCreneau.PRESTATION_PAYEE);
    }

    /** Un créneau de cette durée existe un jour de la fenêtre, dans l'horizon de réservation. */
    public boolean creneauExiste(Fenetre fenetre, int dureeMinutes) {
        LocalDate dernier = rdvs.dernierJourReservable();
        LocalDate fin = fenetre.auPlusTard().isBefore(dernier) ? fenetre.auPlusTard() : dernier;
        for (LocalDate jour = fenetre.aPartirDu(); !jour.isAfter(fin); jour = jour.plusDays(1)) {
            if (!rdvs.creneauxPourDuree(jour, dureeMinutes, null, ReglesDeCreneau.PRESTATION_PAYEE).isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
