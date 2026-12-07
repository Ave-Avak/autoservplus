package be.autoservplus.vente.repository;

import be.autoservplus.vente.domain.Commande;

import java.util.Optional;

/** Verrou de la commande qui relit son état, fragment de {@link CommandeRepository}. */
public interface CommandeVerrou {

    /**
     * Verrou pessimiste (SELECT FOR UPDATE) sur la commande, puis relecture de son état sous ce
     * verrou. La relecture compte : une commande déjà chargée dans la transaction, par le
     * paiement ou l'historique du membre, était rendue telle quelle par une requête verrouillée,
     * avec le statut lu avant le verrou. Le second de deux traitements simultanés voyait encore
     * « en attente de paiement » et échouait au flush (AUD-23). Relue, la commande montre l'état
     * que l'autre traitement vient d'écrire, et la garde de l'entité tranche.
     *
     * <p>La relecture efface toute modification de la commande faite en mémoire avant l'appel :
     * on verrouille avant d'écrire.</p>
     */
    Optional<Commande> verrouillerParId(Long id);
}
