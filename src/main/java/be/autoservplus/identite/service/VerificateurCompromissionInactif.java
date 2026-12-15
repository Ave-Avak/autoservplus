package be.autoservplus.identite.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;

/**
 * Implémentation de repli : ne consulte aucun service et ne refuse rien.
 *
 * <p>Activé par {@code autoservplus.securite.compromission.activee=false}, valeur
 * opposée à celle qui arme {@link VerificateurHaveIBeenPwned} : l'une des deux
 * implementations est donc toujours présente. Une condition symetrique plutôt qu'un
 * {@code @ConditionalOnMissingBean}, dont l'ordre d'évaluation n'est pas défini entre
 * beans scannes. La liste embarquée reste seule en vigueur.</p>
 *
 * <p>Elle <b>annonce</b> son entrée en service au démarrage. Un repli muet laisserait
 * croire que la seconde couche protege alors qu'elle est absente : c'est la même
 * erreur que le repli console des courriels avait faite avant qu'on la lui retire.</p>
 */
@Service
@ConditionalOnProperty(name = "autoservplus.securite.compromission.activee",
        havingValue = "false")
public class VerificateurCompromissionInactif implements VerificateurCompromission {

    private static final Logger JOURNAL =
            LoggerFactory.getLogger(VerificateurCompromissionInactif.class);

    @PostConstruct
    void annoncer() {
        JOURNAL.warn("Verification des mots de passe compromis INACTIVE : aucun service"
                + " n est configure. Seule la liste embarquee refuse un mot de passe.");
    }

    @Override
    public boolean estCompromis(String motDePasse) {
        return false;
    }
}
