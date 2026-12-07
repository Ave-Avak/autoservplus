package be.autoservplus.vente.repository;

import be.autoservplus.vente.domain.Commande;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;

import java.util.Optional;

/**
 * Implémentation du verrou relu. {@code refresh} avec un verrou pessimiste relit la ligne par un
 * SELECT FOR UPDATE, même pour une instance déjà gérée : une requête {@code @Lock} pose le verrou
 * mais rend l'instance gérée sans la relire.
 */
class CommandeVerrouImpl implements CommandeVerrou {

    @PersistenceContext
    private EntityManager entites;

    @Override
    public Optional<Commande> verrouillerParId(Long id) {
        Commande commande = entites.find(Commande.class, id);
        if (commande == null) {
            return Optional.empty();
        }
        entites.refresh(commande, LockModeType.PESSIMISTIC_WRITE);
        return Optional.of(commande);
    }
}
