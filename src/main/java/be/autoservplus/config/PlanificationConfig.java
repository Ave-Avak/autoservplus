package be.autoservplus.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Active l'exécution des taches planifiées ({@code @Scheduled}). Premier
 * consommateur : le job d'expiration des commandes non payées (RM-21).
 * Tout job planifie du projet lit le temps via l'horloge injectée
 * ({@code java.time.Clock}), jamais {@code Instant.now()} : la planification
 * déclenche, l'horloge date.
 *
 * <p><b>Désactivable</b> par {@code autoservplus.planification.activee=false}, et
 * active partout ailleurs ({@code matchIfMissing}) : aucun déploiement n'a donc a
 * connaître ce drapeau. Il existe pour les tests d'intégration, ou l'ordonnanceur ne
 * rend aucun service et fait du mal. Chaque contexte de test garde son ordonnanceur
 * vivant jusqu'à la fin de la JVM, longtemps après la classe qui l'a fait naître :
 * passe la première minute, des dizaines d'entre eux reveillent le job sur des bases
 * qui n'ont plus de raison d'être interrogées, et retardent l'arrêt de la JVM.</p>
 *
 * <p>Rien n'est perdu côté couverture : {@code ExpirationCommandesJobTest} est un test
 * Mockito pur qui appelle {@code annulerLesCommandesExpirees} directement, avec une
 * horloge figée. C'est la méthode qui est vérifiée, jamais le déclenchement. Aucun
 * test d'intégration ne cite ce job.</p>
 */
@Configuration
@ConditionalOnProperty(name = "autoservplus.planification.activee",
        havingValue = "true", matchIfMissing = true)
@EnableScheduling
public class PlanificationConfig {
}
