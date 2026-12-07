package be.autoservplus.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Sous le profil demo, aucune réponse ne s'indexe : la démonstration publie un garage, des clients
 * et des avis fictifs, qu'un moteur de recherche présenterait comme réels. L'en-tête vaut pour toute
 * réponse, PDF et images compris, là où une balise meta ne couvrirait que le HTML.
 *
 * <p>Premier filtre de la chaîne, avant celui de Spring Security : une réponse que la sécurité
 * arrête (403, renvoi à la connexion) porte l'en-tête comme les autres. Pas de Disallow dans
 * robots.txt, écarté : un moteur qui ne lit pas la page ne voit pas son noindex, et une adresse
 * déjà connue resterait listée sans contenu (Google Search Central, « Block Search indexing with
 * noindex »).</p>
 */
@Component
@Profile("demo")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class NonIndexationDemonstration extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest requete, HttpServletResponse reponse,
                                    FilterChain chaine) throws ServletException, IOException {
        reponse.setHeader("X-Robots-Tag", "noindex, nofollow");
        chaine.doFilter(requete, reponse);
    }
}
