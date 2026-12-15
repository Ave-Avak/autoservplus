package be.autoservplus.support;

import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Socle commun aux classes d'intégration : <b>un seul</b> conteneur PostgreSQL pour
 * toute la build, et une <b>base de données dédiée par classe de test</b>.
 *
 * <h2>Le défaut corrigé</h2>
 *
 * <p>Chaque classe {@code *IT} déclarait son propre {@code @Container} : la build
 * demarrait <b>49 conteneurs</b> et 49 pools de connexions. Chacun était arrêté dès sa
 * classe terminée, mais le contexte Spring correspondant, lui, restait en cache
 * jusqu'à la fin de la JVM : avec son ordonnanceur vivant, qui interrogeait toutes les
 * minutes une base éteinte. C'est ce qui retardait l'arrêt de la JVM de test, faisait
 * survivre des JVM à un build interrompu, et a fini par produire un
 * {@code BUILD SUCCESS} sur une fraction des tests : le 2026-09-20, 406 tests unitaires
 * sur 904, aucun test d'intégration, et JaCoCo sauté.</p>
 *
 * <h2>Pourquoi une base par CLASSE et non par contexte</h2>
 *
 * <p>Le conteneur est partagé, l'isolation ne l'est pas. Elle reste <b>exactement</b>
 * celle d'avant : chaque classe voit un schéma vierge. Ce n'est pas du confort,
 * <b>31 des 49 classes emploient des adresses fixes</b> ({@code marie@exemple.be}...)
 * sur une colonne unique, <b>33 ne sont pas {@code @Transactional}</b> et committent
 * pour de bon, et deux d'entre elles vident des tables de référence : {@code
 * RdvServiceIT} supprime toutes les plages et tous les postes, {@code
 * NumerotationFactureIT} vide {@code compteur_facture}. Une base commune les ferait
 * tomber dès la deuxième classe exécutée.</p>
 *
 * <p><b>Le piège à connaître</b> : la clé du cache de contexte de Spring ne contient
 * PAS la classe de test. Sans précaution, toutes les classes portant les mêmes
 * annotations partageraient un contexte (donc une base) et l'isolation ci-dessus
 * serait perdue en silence. C'est {@link BaseDedieeParClasse} qui l'empêche, en
 * faisant dépendre la clé de la classe racine. Aujourd'hui le même effet était obtenu
 * par accident, chaque {@code @ServiceConnection} différant d'une classe à l'autre.</p>
 *
 * <h2>Classes {@code @Nested}</h2>
 *
 * <p>Vingt-et-une classes d'intégration en portent. Une classe {@code @Nested}
 * <b>n'hérite pas</b> de cette classe (seule son hôte en hérite) donc la fabrique
 * raisonne sur la classe <b>englobante racine</b>, jamais sur la classe de test
 * reçue. Un garde posé sur la classe reçue laisserait les cas imbriqués sans source
 * de données, et ils echoueraient sur un {@code localhost:5432} de repli.</p>
 *
 * <h2>Arrêt</h2>
 *
 * <p>Aucun {@code stop()} : le conteneur est démarré une fois dans un bloc statique et
 * confié à Ryuk, qui le supprime à la mort de la JVM. L'arrêter explicitement
 * supposerait de savoir quelle classe s'exécute en dernier : ce que rien ne garantit.</p>
 */
public abstract class SocleIntegration {

    /**
     * Conteneur unique, démarré au premier chargement de cette classe.
     *
     * <p>{@code max_connections} est relevé à 300. Le défaut de PostgreSQL est 100, et
     * il suffisait tant que chaque contexte avait son serveur. Ils visent désormais le
     * même. Le cache de contexte de Spring en garde au plus quatre
     * ({@code spring.properties} des tests), chacun avec un pool plafonné à quatre
     * connexions (voir {@link BaseDedieeParClasse}), soit seize. Les 300 datent du
     * défaut de 32 contextes (128 connexions au pire) et restent : un plafond plus haut
     * ne consomme rien tant que les connexions ne sont pas ouvertes, et il couvre un
     * retour au défaut sans toucher au conteneur.</p>
     */
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine")
                    .withCommand("postgres", "-c", "max_connections=300");

    static {
        POSTGRES.start();
    }
}
