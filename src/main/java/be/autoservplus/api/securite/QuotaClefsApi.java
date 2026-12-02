package be.autoservplus.api.securite;

import be.autoservplus.common.debit.PlafondDepasseException;
import be.autoservplus.common.debit.SeauxParCle;
import be.autoservplus.common.debit.SeauxParCle.Decision;
import be.autoservplus.common.debit.SeauxParCle.Limite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quota par minute de chaque clé d'API ({@code clef_api.quota_minute}), tenu par les mêmes
 * seaux Bucket4j que les autres plafonds.
 *
 * <p>Le quota est une donnée de la clé et non de la configuration : les surfaces de
 * {@code autoservplus.plafonds} ont une limite fixe par surface, une clé a la sienne. Un
 * jeu de seaux par valeur de quota garde la classe {@link SeauxParCle} telle quelle.</p>
 */
@Component
public class QuotaClefsApi {

    private static final Logger JOURNAL = LoggerFactory.getLogger(QuotaClefsApi.class);

    static final String SURFACE = "clef-api";

    /** Bien au-delà du nombre de clés d'un garage : la carte ne se remplit pas en usage réel. */
    private static final int CLEFS_MAX = 1_000;

    private final Clock horloge;
    private final Map<Integer, SeauxParCle> seauxParQuota = new ConcurrentHashMap<>();

    public QuotaClefsApi(Clock horloge) {
        this.horloge = horloge;
    }

    /** @throws PlafondDepasseException quand la clé a épuisé son quota de la minute */
    public void consommer(ClefReconnue clef) {
        SeauxParCle seaux = seauxParQuota.computeIfAbsent(clef.quotaMinute(), quota -> new SeauxParCle(
                List.of(new Limite(quota, Duration.ofMinutes(1))), CLEFS_MAX, horloge));
        Decision decision = seaux.consommer(clef.reference().toString());
        if (decision.saturee()) {
            JOURNAL.warn("Quota des clés d'API : carte pleine, demande servie sans comptage.");
            return;
        }
        if (!decision.acceptee()) {
            JOURNAL.info("Quota de la clé d'API {} atteint.", clef.prefixe());
            throw new PlafondDepasseException(SURFACE, decision.attente());
        }
    }
}
