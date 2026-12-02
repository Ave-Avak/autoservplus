package be.autoservplus.vente.service;

import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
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
        LocalDate reservable = rdvs.premierJourReservable();
        LocalDate aPartirDu = permis.isAfter(reservable) ? permis : reservable;
        LocalDate engagement = conclusion.plusDays(parametres.courants().getDelaiEngagementJours());
        return new Fenetre(aPartirDu, engagement.isBefore(aPartirDu) ? aPartirDu : engagement);
    }

    /** Fenêtre d'une commande conclue maintenant, pour le récapitulatif. */
    public Fenetre siConclueAujourdhui(boolean renonciationVi53) {
        return pour(fuseau.jour(horloge.instant()), renonciationVi53);
    }

    /** Un créneau de cette durée existe un jour de la fenêtre, dans l'horizon de réservation. */
    public boolean creneauExiste(Fenetre fenetre, int dureeMinutes) {
        LocalDate dernier = rdvs.dernierJourReservable();
        LocalDate fin = fenetre.auPlusTard().isBefore(dernier) ? fenetre.auPlusTard() : dernier;
        for (LocalDate jour = fenetre.aPartirDu(); !jour.isAfter(fin); jour = jour.plusDays(1)) {
            if (!rdvs.creneauxPourDuree(jour, dureeMinutes).isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
