package be.autoservplus.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Turnstile n'est armé que si une clé secrète <b>non vide</b> est fournie.
 *
 * <h2>Pourquoi une Condition et non {@code @ConditionalOnProperty}</h2>
 *
 * <p>{@code @ConditionalOnProperty(name = "...")} sans {@code havingValue} considere
 * la propriété présente dès qu'elle est <b>déclarée</b>, même vide, et ne la rejette
 * que si elle vaut littéralement {@code false}. Or {@code application.yml} la déclare
 * avec une valeur par défaut vide, {@code ${TURNSTILE_CLE_SECRETE:}}, de sorte que
 * la condition passait sur <b>tout</b> déploiement.</p>
 *
 * <p><b>L'effet, constate en test avant livraison</b> : le vérificateur naissait avec
 * une clé vide, aucun jeton ne lui parvenait puisque le widget n'était pas rendu, et
 * il refusait donc chaque soumission, <b>silencieusement, sur la page du cas
 * nominal</b>. Inscription, renvoi de vérification et mot de passe oublie étaient
 * morts sur tout déploiement sans Turnstile, c'est-à-dire par défaut, sans qu'aucun
 * message ne le signale.</p>
 *
 * <p>Même raisonnement et même forme que {@code ConditionPrestataire} pour Mollie :
 * <b>la clé décide, et une clé vide n'est pas une clé</b>.</p>
 */
public final class ConditionTurnstile {

    /** Propriété unique dont dépend le choix, référencée ici seulement. */
    static final String CLE = "autoservplus.securite.turnstile.cle-secrete";

    private ConditionTurnstile() {
    }

    private static boolean cleFournie(ConditionContext contexte) {
        String valeur = contexte.getEnvironment().getProperty(CLE);
        return valeur != null && !valeur.isBlank();
    }

    /** Une clé secrète est fournie : la vérification Turnstile prend la main. */
    public static class TurnstileConfigure implements Condition {
        @Override
        public boolean matches(ConditionContext contexte, AnnotatedTypeMetadata metadonnees) {
            return cleFournie(contexte);
        }
    }
}
