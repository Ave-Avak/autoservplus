package be.autoservplus.intervention.service;

import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.common.ReserveAuxTests;
import be.autoservplus.common.exception.TransitionRefusee;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.DelaiRetractation;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final CommandeRepository commandes;

    @Autowired
    public ExecutionPendantRetractation(FuseauGarage fuseau, Clock horloge, CommandeRepository commandes) {
        this.fuseau = fuseau;
        this.horloge = horloge;
        this.commandes = commandes;
    }

    /** Sans dépôt des commandes : seuls les dossiers nés d'une commande sont reconnus. */
    @ReserveAuxTests
    public ExecutionPendantRetractation(FuseauGarage fuseau, Clock horloge) {
        this(fuseau, horloge, null);
    }

    /**
     * Délai d'un dossier qui exécute une commande payée en ligne, rien pour un autre dossier.
     * Le dossier naît de la commande, ou d'un rendez-vous dont les lignes reprennent les
     * siennes : depuis qu'il s'ouvre dès le rendez-vous fixé, ce second cas est le plus courant,
     * et le garage pourrait le démarrer avant la date du rendez-vous.
     */
    public Optional<Delai> delai(Intervention intervention) {
        Commande commande = commandeExecutee(intervention);
        if (commande == null) {
            return Optional.empty();
        }
        LocalDate conclusion = fuseau.jour(commande.getDateCommande());
        return Optional.of(new Delai(commande.isRenonciationVi53(),
                DelaiRetractation.dernierJour(conclusion).plusDays(1)));
    }

    private Commande commandeExecutee(Intervention intervention) {
        if (intervention.getCommande() != null || commandes == null) {
            return intervention.getCommande();
        }
        var lignes = intervention.lignesDeCommandeExecutees();
        return lignes.isEmpty() ? null : commandes.commandesDesLignes(lignes).stream().findFirst().orElse(null);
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
