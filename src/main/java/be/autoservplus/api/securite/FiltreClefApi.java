package be.autoservplus.api.securite;

import be.autoservplus.common.debit.PlafondDepasseException;
import be.autoservplus.common.debit.PlafondsRequetes;
import be.autoservplus.identite.service.GardeConnexion;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

/**
 * Authentifie une requête de {@code /api/**} par sa clé, lue dans
 * {@code Authorization: Bearer} et nulle part ailleurs (RFC 6750, section 2.1).
 *
 * <p><b>Aucun autre transport.</b> Une clé dans l'adresse reste dans l'historique, les
 * journaux d'accès et l'en-tête {@code Referer}. Dans un corps de formulaire, elle se mêle
 * aux données. La requête qui en porte une est refusée en 400, même accompagnée d'un
 * en-tête valide, pour que l'intégrateur corrige son appel au premier essai.</p>
 *
 * <p><b>Rien de la clé n'est journalisé.</b> Ni l'en-tête, ni la clé, ni l'adresse de la
 * requête, qui pourrait la contenir. Une clé acceptée laisse son préfixe dans les traces
 * de quota, une clé refusée ne laisse que le fait du refus.</p>
 *
 * <p>Sans en-tête, la requête continue en anonyme : les lectures publiques passent, tout le
 * reste est refusé par les règles de la chaîne. Avec un en-tête que la base ne reconnaît
 * pas, la réponse est 401 même sur une lecture publique, pour qu'une clé révoquée ou mal
 * copiée se voie tout de suite. Les refus sont comptés par adresse IP : envoyer des clés au
 * hasard coûte une lecture en base chacune, le plafond borne ce coût.</p>
 *
 * <p>La classe n'est pas un bean : déclarée comme tel, Spring Boot l'inscrirait aussi dans
 * la chaîne du conteneur, pour toutes les requêtes du site.</p>
 */
public class FiltreClefApi extends OncePerRequestFilter {

    private static final Logger JOURNAL = LoggerFactory.getLogger(FiltreClefApi.class);

    /** Surface de {@code autoservplus.plafonds} qui compte les clés refusées par adresse IP. */
    public static final String SURFACE_REFUS = "api-clef-refusee";

    private static final String SCHEMA = "Bearer";

    /** Paramètre par lequel la RFC 6750 (sections 2.2 et 2.3) transporte un jeton hors de l'en-tête. */
    private static final String PARAMETRE_JETON = "access_token";

    private final ReconnaissanceClefsApi clefs;
    private final QuotaClefsApi quota;
    private final PlafondsRequetes plafonds;
    private final SecurityContextHolderStrategy contextes = SecurityContextHolder.getContextHolderStrategy();

    public FiltreClefApi(ReconnaissanceClefsApi clefs, QuotaClefsApi quota, PlafondsRequetes plafonds) {
        this.clefs = clefs;
        this.quota = quota;
        this.plafonds = plafonds;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest requete, HttpServletResponse reponse, FilterChain chaine)
            throws ServletException, IOException {
        if (porteUneClefHorsEnTete(requete)) {
            JOURNAL.info("Clé d'API présentée hors de l'en-tête Authorization, requête refusée.");
            ReponsesApi.transportRefuse(reponse);
            return;
        }
        String enTete = requete.getHeader(HttpHeaders.AUTHORIZATION);
        if (enTete == null) {
            chaine.doFilter(requete, reponse);
            return;
        }
        try {
            Optional<ClefReconnue> clef = clefDeLEnTete(enTete).flatMap(clefs::reconnaitre);
            if (clef.isEmpty()) {
                plafonds.consommer(SURFACE_REFUS, "ip:" + GardeConnexion.cleIp(requete.getRemoteAddr()));
                JOURNAL.info("Clé d'API refusée.");
                ReponsesApi.nonAuthentifie(reponse, "invalid_token");
                return;
            }
            quota.consommer(clef.get());
            SecurityContext contexte = contextes.createEmptyContext();
            contexte.setAuthentication(new AuthentificationClefApi(clef.get()));
            contextes.setContext(contexte);
        } catch (PlafondDepasseException e) {
            ReponsesApi.tropDeRequetes(reponse, e.secondesAvantNouvelEssai());
            return;
        }
        chaine.doFilter(requete, reponse);
    }

    /** Le schéma se compare sans la casse (RFC 9110, section 11.1), la clé à l'identique. */
    private static Optional<String> clefDeLEnTete(String enTete) {
        String[] parties = enTete.strip().split("\\s+");
        if (parties.length != 2 || !SCHEMA.equalsIgnoreCase(parties[0])) {
            return Optional.empty();
        }
        return Optional.of(parties[1]);
    }

    /**
     * Vrai si l'adresse ou un paramètre porte une clé, ou le paramètre {@code access_token}.
     * {@code getParameterMap} couvre la chaîne de requête et un corps de formulaire. Un
     * corps JSON n'est pas lu ici : une clé qui s'y trouverait n'authentifie rien.
     */
    private static boolean porteUneClefHorsEnTete(HttpServletRequest requete) {
        String adresse = requete.getQueryString();
        if (adresse != null && ReconnaissanceClefsApi.FORME.matcher(adresse).find()) {
            return true;
        }
        for (Map.Entry<String, String[]> parametre : requete.getParameterMap().entrySet()) {
            if (PARAMETRE_JETON.equalsIgnoreCase(parametre.getKey())) {
                return true;
            }
            for (String valeur : parametre.getValue()) {
                if (ReconnaissanceClefsApi.FORME.matcher(valeur).find()) {
                    return true;
                }
            }
        }
        return false;
    }
}
