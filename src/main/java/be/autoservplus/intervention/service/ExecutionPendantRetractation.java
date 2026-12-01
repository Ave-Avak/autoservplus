package be.autoservplus.intervention.service;

import be.autoservplus.common.exception.TransitionRefusee;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.DelaiRetractation;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;

/**
 * Exécution d'une prestation achetée en ligne pendant le délai de rétractation.
 *
 * <p>Sans demande expresse du client (CDE, art. VI.46, § 8), le garage peut démarrer
 * avant la fin du délai, mais le client qui se rétracte ensuite ne doit rien pour le
 * travail fait (art. VI.51, § 4, 1°, b). Le démarrage n'est donc pas refusé : il demande
 * une confirmation explicite avant la date permise, que l'écran du dossier annonce. Avec
 * la demande expresse, le client paie au prorata s'il se rétracte (art. VI.51, § 3) et
 * perd ce droit une fois la prestation exécutée (art. VI.53, 1°) : rien à confirmer.</p>
 *
 * <p>Le délai court depuis la conclusion du contrat, la commande, et se compte en jours
 * du garage par {@link DelaiRetractation}. L'exécution est permise le lendemain de son
 * dernier jour.</p>
 */
@Component
public class ExecutionPendantRetractation {

    /**
     * @param renonciation le client a demandé l'exécution pendant le délai (VI.53)
     * @param permiseLe    premier jour où le garage exécute sans confirmation
     */
    public record Delai(boolean renonciation, LocalDate permiseLe) {
    }

    private final FuseauGarage fuseau;
    private final Clock horloge;

    public ExecutionPendantRetractation(FuseauGarage fuseau, Clock horloge) {
        this.fuseau = fuseau;
        this.horloge = horloge;
    }

    /** Délai d'un dossier né d'une commande payée en ligne, rien pour un autre dossier. */
    public Optional<Delai> delai(Intervention intervention) {
        Commande commande = intervention.getCommande();
        if (commande == null) {
            return Optional.empty();
        }
        LocalDate conclusion = fuseau.jour(commande.getDateCommande());
        return Optional.of(new Delai(commande.isRenonciationVi53(),
                DelaiRetractation.dernierJour(conclusion).plusDays(1)));
    }

    /**
     * Vrai si démarrer maintenant demande la confirmation du garage : dossier né d'une
     * commande sans demande expresse, délai de rétractation pas encore échu.
     */
    public boolean confirmationRequise(Intervention intervention) {
        return delai(intervention)
                .filter(delai -> !delai.renonciation())
                .map(delai -> fuseau.jour(horloge.instant()).isBefore(delai.permiseLe()))
                .orElse(false);
    }

    /**
     * @throws TransitionRefusee démarrage avant la fin du délai sans confirmation
     */
    void exigerConfirmation(Intervention intervention, boolean confirme) {
        if (!confirme && confirmationRequise(intervention)) {
            throw new TransitionRefusee("admin.intervention.erreur.demarrage-avant-delai",
                    "Démarrage avant la fin du délai de rétractation sans confirmation du garage.");
        }
    }
}
