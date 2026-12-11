package be.autoservplus.config;

import be.autoservplus.i18n.LanguesSupportees;
import be.autoservplus.i18n.ResolveurLangueSession;
import jakarta.annotation.PostConstruct;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.i18n.LocaleChangeInterceptor;

/**
 * Changement de langue de l'interface (F6) : français, néerlandais, anglais.
 *
 * <p>Les trois fichiers de messages étaient complets et la colonne
 * {@code utilisateur.langue} était déjà lue pour les documents PDF, mais
 * <b>aucun moyen n'existait de choisir la langue du site</b> : le projet n'avait ni
 * {@code LocaleResolver} ni {@code WebMvcConfigurer}, et seul l'en-tête
 * {@code Accept-Language} du navigateur décidait. C'était un MUST du cahier des
 * charges non résolu, et la cause d'une non-conformité <b>WCAG 3.1.1</b> : chaque
 * gabarit annonçait {@code lang="fr"} en dur, y compris lorsqu'il servait du
 * néerlandais.</p>
 *
 * <p><b>Aucun cookie de langue.</b> La préférence tient dans la session, déjà
 * couverte par les cookies strictement nécessaires déclarés au bandeau F25. Poser un
 * cookie supplémentaire obligerait à trancher s'il releve de l'exemption de
 * consentement, c'est-à-dire à rouvrir un sujet réglé, pour un confort. La
 * persistance durable existe déjà par ailleurs, en base, pour les membres.</p>
 *
 * <p><b>La préférence du profil n'est PAS appliquée ici.</b> Elle l'est à la
 * connexion seule, par {@code LangueApresConnexionHandler}, qui documente pourquoi :
 * appliquée à chaque requête authentifiée, elle servait du français à tout membre
 * connecte (la colonne vaut {@code fr} par défaut et aucun écran ne l'écrit) et
 * faisait donc perdre l'en-tête du navigateur à ceux qui n'avaient jamais rien
 * choisi. Quatre tests déjà en place l'ont montré.</p>
 */
@Configuration
public class InternationalisationConfig implements WebMvcConfigurer {

    /** Nom du paramètre de changement de langue, aussi employé par le sélecteur. */
    public static final String PARAMETRE_LANGUE = "lang";

    /**
     * Fixe au français la langue lue hors de toute requête.
     *
     * <p>Dans une requête, la langue vient de {@link #localeResolver()}. En dehors, tâche
     * planifiée ou fil d'arrière-plan, {@code LocaleContextHolder.getLocale()} retombe
     * sur la langue de la machine : un conteneur sans réglage de langue tourne en
     * anglais, et un texte rédigé là sortirait en anglais sans que personne l'ait
     * choisi. Le repli devient celui du site, {@link LanguesSupportees#DEFAUT}. Seul le
     * repli de Spring change, pas la langue de la machine virtuelle.</p>
     */
    @PostConstruct
    void fixerLaLangueHorsRequete() {
        LocaleContextHolder.setDefaultLocale(LanguesSupportees.DEFAUT);
    }

    /**
     * Remplace le resolveur par défaut de Spring Boot, qui lit l'en-tête du
     * navigateur sans jamais rien mémoriser : un choix exprimé y serait perdu dès la
     * page suivante.
     *
     * <p>{@code defaultLocale} n'est délibérément pas renseigne : la valeur de repli
     * est calculée par la fonction que pose le constructeur de
     * {@code ResolveurLangueSession}, qui
     * consulte l'en-tête du navigateur puis le ramène à l'ensemble admis. Fixer ici
     * un défaut figé aurait servi du français à un visiteur néerlandophone qui n'a
     * encore rien choisi, alors que le comportement d'avant F6 lui donnait du
     * néerlandais. Le repli reste {@link LanguesSupportees#DEFAUT} dès que l'en-tête
     * ne désigne aucune langue connue.</p>
     */
    @Bean
    public LocaleResolver localeResolver() {
        return new ResolveurLangueSession();
    }

    @Bean
    public LocaleChangeInterceptor localeChangeInterceptor() {
        LocaleChangeInterceptor interceptor = new LocaleChangeInterceptor();
        interceptor.setParamName(PARAMETRE_LANGUE);
        // Un étiquetage de langue mal formé ne doit pas produire une erreur : le
        // paramètre vient de l'URL, donc de n'importe qui. La valeur est ignorée et
        // la page se rend normalement. Les valeurs bien formées mais hors périmètre
        // sont ramenées au français par ResolveurLangueSession.setLocale.
        interceptor.setIgnoreInvalidLocale(true);
        return interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registre) {
        registre.addInterceptor(localeChangeInterceptor());
    }

    /**
     * Fait résoudre les messages de Bean Validation par le {@code MessageSource} du
     * projet, c'est-à-dire par {@code i18n/messages*.properties}.
     *
     * <p><b>Le défaut corrige.</b> Sans ce bean, l'interpolateur de Bean Validation
     * cherche les clés dans un {@code ValidationMessages.properties} : que ce projet
     * n'a jamais eu. Une clé introuvable n'est pas une erreur au sens de la
     * spécification : le message est rendu <b>tel quel, accolades comprises</b>. Le
     * formulaire public d'inscription affichait donc
     * {@code {validation.email.format}} à l'utilisateur, constaté en soumettant le
     * formulaire sur une application démarrée.</p>
     *
     * <p>Les huit clés manquantes sont ajoutées par ailleurs, mais les ajouter aurait
     * suffi à faire disparaître le symptome <b>sans</b> corriger la cause : le projet
     * serait resté avec deux mécanismes de résolution, celui-ci, muet, et la
     * résolution par codes d'erreur de Spring, qui faisait fonctionner les clés
     * {@code admin.catalogue.validation.*}. Une clé ajoutee demain serait retombee
     * dans le même piège.</p>
     *
     * <p>Conséquence utile : les messages de validation suivent désormais la langue
     * de la session, comme le reste de l'interface. Ils suivaient jusqu'ici l'en-tête
     * du navigateur par un autre chemin, ce que F6 avait justement cessé de faire
     * partout ailleurs.</p>
     */
    @Bean
    public LocalValidatorFactoryBean validator(MessageSource messages) {
        LocalValidatorFactoryBean validateur = new LocalValidatorFactoryBean();
        validateur.setValidationMessageSource(messages);
        return validateur;
    }
}
