package be.autoservplus.common.audit;

import java.util.Optional;

/**
 * Nom sous lequel une clé d'API signe ce qu'elle écrit dans les colonnes d'audit
 * ({@code created_by}, {@code updated_by}) : {@code clef-api:} suivi du début de la clé.
 *
 * <p>Une clé n'est pas un compte, elle n'a pas de ligne dans {@code utilisateur}. Les
 * journaux qui cherchent l'auteur d'une écriture le lisent donc ici : le préfixe ne peut
 * pas être celui d'une adresse de courriel, et le début de la clé est ce que le gérant voit
 * dans la liste des clés. Le journal d'audit fait la même lecture en SQL
 * ({@code JournalRepository}).</p>
 */
public final class AuteurLogiciel {

    public static final String PREFIXE = "clef-api:";

    private AuteurLogiciel() {
    }

    public static String nom(String debutDeLaClef) {
        return PREFIXE + debutDeLaClef;
    }

    /** @return le début de la clé si ce nom d'audit est celui d'une clé d'API */
    public static Optional<String> clef(String nomDAudit) {
        return nomDAudit != null && nomDAudit.startsWith(PREFIXE)
                ? Optional.of(nomDAudit.substring(PREFIXE.length()))
                : Optional.empty();
    }
}
