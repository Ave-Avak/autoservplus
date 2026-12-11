package be.autoservplus.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

/**
 * Journalise un avertissement au démarrage lorsque la planification est désactivée.
 *
 * <p><b>Pourquoi une classe à part.</b> {@link PlanificationConfig} n'existe que si la
 * planification est active : quand elle ne l'est pas, aucun de ses beans n'est crée,
 * donc elle ne peut rien dire. Le silence est précisément le problème : une
 * planification éteinte par erreur en production ne se verrait qu'au moment où
 * quelqu'un s'etonnerait qu'une commande impayée ne soit jamais annulée, c'est-à-dire
 * trop tard. Les deux configurations portent donc la même propriété avec des valeurs
 * opposées : l'une des deux est toujours active.</p>
 *
 * <p>Le message <b>nomme la conséquence</b> et pas seulement le reglage. « Planification
 * désactivée » n'apprend rien à qui lit un journal sans connaître le code. Ce qui
 * compte est que le job RM-21 ne tournera pas et qu'une commande non payée restera en
 * attente indéfiniment.</p>
 *
 * <p>En test d'intégration l'avertissement apparaît une fois par contexte, et c'est
 * voulu : le socle d'intégration éteint la planification délibérément, et le journal
 * doit le refléter plutôt que de laisser croire à une build ordinaire.</p>
 */
@Configuration
@ConditionalOnProperty(name = "autoservplus.planification.activee", havingValue = "false")
public class PlanificationDesactiveeAvertissement {

    private static final Logger JOURNAL =
            LoggerFactory.getLogger(PlanificationDesactiveeAvertissement.class);

    @PostConstruct
    void avertir() {
        JOURNAL.warn("Planification DESACTIVEE (autoservplus.planification.activee=false) :"
                + " le job d expiration des commandes impayees (RM-21) ne s executera pas."
                + " Une commande non payee restera EN_ATTENTE_PAIEMENT indefiniment, et son"
                + " stock ne sera jamais rendu. Attendu en test, anormal en production.");
    }
}
