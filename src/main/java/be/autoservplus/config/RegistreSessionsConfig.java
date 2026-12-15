package be.autoservplus.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.web.session.HttpSessionEventPublisher;

/**
 * Registre des sessions ouvertes, pour que la suspension d'un compte puisse couper
 * ses sessions en cours (CdC 5.2.3).
 *
 * <p><b>Le manque qu'il comble.</b> {@code UtilisateurDetailsService} pose
 * {@code disabled(statut != ACTIF)}, mais cette valeur est lue dans
 * {@code loadUserByUsername}, donc <b>à l'authentification seulement</b> : un compte
 * suspendu pendant qu'il navigue gardait son accès jusqu'à expiration de sa session.
 * La suspension était immédiate sur toute NOUVELLE connexion, et differee sur celles
 * déjà ouvertes, ce qui est exactement l'inverse de ce qu'on attend d'une mesure
 * prise en urgence.</p>
 *
 * <p><b>Le publieur d'événements n'est pas un détail.</b> Sans
 * {@link HttpSessionEventPublisher}, le registre n'apprend jamais qu'une session
 * expire ou se ferme : il accumule des entrées mortes, et la révocation viserait des
 * sessions qui n'existent plus pendant que de vraies lui échapperaient. Le conteneur
 * de servlets ne prévient Spring Security que si ce bean est déclaré.</p>
 *
 * <p><b>Limite assumée, à savoir enoncer.</b> {@link SessionRegistryImpl} vit en
 * mémoire de l'instance : les sessions sont perdues au redémarrage, et ne sont pas
 * partagées entre instances. Le redémarrage n'est pas un problème : il invalide de
 * toute façon les sessions, qui vivent dans la même mémoire. Le partage en serait un
 * le jour d'une montée en charge horizontale, ou une suspension ne couperait que les
 * sessions portées par l'instance qui la traite. {@code docker-compose.prod.yml} n'en
 * lance qu'une. Même famille que les compteurs de débit du lot robustesse, et même
 * correctif éventuel : un magasin partage.</p>
 */
@Configuration
public class RegistreSessionsConfig {

    @Bean
    public SessionRegistry registreSessions() {
        return new SessionRegistryImpl();
    }

    @Bean
    public HttpSessionEventPublisher publieurEvenementsSession() {
        return new HttpSessionEventPublisher();
    }
}
