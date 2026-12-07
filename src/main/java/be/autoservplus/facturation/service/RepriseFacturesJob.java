package be.autoservplus.facturation.service;

import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.repository.FactureRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Reprise des factures que l'émission au paiement n'a pas produites (F31, AUD-93).
 *
 * <p>{@link FacturationPaiementListener} émet la facture après la validation du paiement. S'il
 * échoue, l'encaissement reste acquis et la commande payée restait sans facture, sans autre
 * trace qu'une ligne d'erreur au journal. Cette tâche la retrouve et réémet la facture, par la
 * même méthode, idempotente : une facture déjà émise par un traitement concurrent est rendue
 * telle quelle, et l'index {@code uq_facture_commande} refuse un doublon.</p>
 *
 * <p>Écarté : relancer l'émission dans l'écouteur lui-même, qui échouerait pour la même cause
 * dans la même seconde. Cinq minutes laissent passer une indisponibilité passagère, et un échec
 * qui persiste reste au journal en erreur à chaque passage, jusqu'à ce que quelqu'un le voie.</p>
 */
@Component
public class RepriseFacturesJob {

    private static final Logger log = LoggerFactory.getLogger(RepriseFacturesJob.class);

    /** Délai laissé à l'émission ordinaire, qui suit la validation du paiement. */
    static final Duration DELAI_EMISSION = Duration.ofMinutes(5);

    private final FactureRepository factures;
    private final FactureService service;
    private final Clock horloge;

    public RepriseFacturesJob(FactureRepository factures, FactureService service, Clock horloge) {
        this.factures = factures;
        this.service = service;
        this.horloge = horloge;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    public void reprendreLesFacturesManquantes() {
        reprendre();
    }

    /** @return le nombre de factures émises par ce passage */
    int reprendre() {
        Instant avant = horloge.instant().minus(DELAI_EMISSION);
        int emises = 0;
        for (UUID commande : factures.commandesPayeesSansFacture(avant)) {
            try {
                Facture facture = service.emettrePourCommande(commande);
                log.warn("Facture {} emise par la reprise pour la commande {} : l emission au paiement "
                        + "avait echoue.", facture.getNumero(), commande);
                emises++;
            } catch (DataIntegrityViolationException concurrente) {
                log.info("Facture de la commande {} emise entre-temps par un autre traitement.", commande);
            } catch (RuntimeException echec) {
                log.error("Facture toujours impossible a emettre pour la commande {} : {}. "
                        + "L encaissement reste acquis.", commande, echec.getMessage(), echec);
            }
        }
        return emises;
    }
}
