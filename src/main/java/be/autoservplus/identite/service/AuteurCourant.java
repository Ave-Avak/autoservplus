package be.autoservplus.identite.service;

import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Résolution de l'utilisateur derrière l'action en cours, pour les journaux qui
 * doivent porter une vraie clé étrangère vers {@code utilisateur}.
 *
 * <p>L'identité vient <b>toujours</b> du contexte de sécurité, jamais d'un paramètre
 * de requête : un identifiant d'auteur soumis par le client serait falsifiable, et un
 * journal falsifiable ne vaut rien. Mêmes gardes que
 * {@code JpaAuditingConfig#auditorProvider}, qui alimente {@code created_by} avec le
 * même principal. La différence est le niveau de détail : l'audit se contente du nom,
 * un journal métier remonte à l'entité pour poser la FK.</p>
 *
 * <p>Retourne {@code null} pour un traitement sans utilisateur authentifié (tâche
 * planifiée, webhook de paiement) ou pour un principal sans compte en base : la trace
 * doit exister même sans auteur identifiable, les colonnes {@code auteur_id} des
 * journaux sont nullables pour cette raison.</p>
 *
 * <p>Vit dans {@code identite}, module propriétaire de {@code Utilisateur} : les
 * modules qui journalisent (intervention, catalogue) en dépendent déjà, l'inverse
 * serait une inversion de dépendance.</p>
 */
@Component
public class AuteurCourant {

    private static final String PRINCIPAL_ANONYME = "anonymousUser";

    private final UtilisateurRepository utilisateurs;

    public AuteurCourant(UtilisateurRepository utilisateurs) {
        this.utilisateurs = utilisateurs;
    }

    /** @return l'utilisateur authentifié, ou {@code null} s'il n'y en a pas */
    public Utilisateur resoudre() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || PRINCIPAL_ANONYME.equals(auth.getPrincipal())) {
            return null;
        }
        return utilisateurs.findByEmail(auth.getName()).orElse(null);
    }
}
