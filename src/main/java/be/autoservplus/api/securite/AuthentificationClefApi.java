package be.autoservplus.api.securite;

import be.autoservplus.common.audit.AuteurLogiciel;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * Authentification d'une requête de l'API par sa clé. Elle ne vit que le temps de la
 * requête : la chaîne de {@code /api/**} n'a pas de session où la ranger.
 *
 * <p>Une clé n'est pas un compte : elle ne porte aucun rôle, seulement ses portées. Aucune
 * garde {@code hasRole} du site ne peut donc s'ouvrir à elle.</p>
 */
public class AuthentificationClefApi extends AbstractAuthenticationToken {

    /** Préfixe des autorités de portée, lues par les règles de la chaîne de l'API. */
    public static final String PREFIXE_PORTEE = "PORTEE_";

    private final transient ClefReconnue clef;

    public AuthentificationClefApi(ClefReconnue clef) {
        super(clef.portees().stream()
                .map(portee -> new SimpleGrantedAuthority(PREFIXE_PORTEE + portee.name()))
                .toList());
        this.clef = clef;
        setAuthenticated(true);
    }

    /** La clé a été vérifiée par son empreinte, elle n'est pas gardée. */
    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public ClefReconnue getPrincipal() {
        return clef;
    }

    /** Nom inscrit dans les colonnes d'audit par une écriture de l'API : le début de la clé. */
    @Override
    public String getName() {
        return AuteurLogiciel.nom(clef.prefixe());
    }
}
