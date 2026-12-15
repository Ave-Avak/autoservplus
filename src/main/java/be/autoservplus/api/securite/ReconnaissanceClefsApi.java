package be.autoservplus.api.securite;

import be.autoservplus.api.domain.ClefApi;
import be.autoservplus.api.repository.ClefApiRepository;
import be.autoservplus.api.service.ClefsApiService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reconnaît une clé d'API présentée par une requête : forme, empreinte, révocation,
 * expiration.
 *
 * <p>La clé se retrouve par l'égalité de son empreinte SHA-256, sur l'index unique de la
 * colonne. La durée de la recherche ne dit rien de la clé : l'attaquant ne choisit pas
 * l'empreinte de ce qu'il envoie.</p>
 *
 * <p><b>La dernière utilisation ne fait jamais échouer la requête.</b> C'est une trace
 * pour le gérant, pas une condition de l'accès. Elle s'écrit dans sa propre transaction,
 * au plus une fois par minute et par clé, et son échec se limite à un avertissement au
 * journal.</p>
 */
@Component
public class ReconnaissanceClefsApi {

    private static final Logger JOURNAL = LoggerFactory.getLogger(ReconnaissanceClefsApi.class);

    /** Forme d'une clé émise par {@link ClefsApiService} : toute autre chaîne est refusée sans lecture en base. */
    static final Pattern FORME = Pattern.compile("asp_[A-Za-z0-9_-]{43}");

    static final Duration PAS_DERNIERE_UTILISATION = Duration.ofMinutes(1);

    private final ClefApiRepository clefs;
    private final Clock horloge;

    public ReconnaissanceClefsApi(ClefApiRepository clefs, Clock horloge) {
        this.clefs = clefs;
        this.horloge = horloge;
    }

    /** @return la clé si elle existe, n'est ni révoquée ni expirée, vide sinon, sans dire pourquoi */
    public Optional<ClefReconnue> reconnaitre(String clefEnClair) {
        if (clefEnClair == null || !FORME.matcher(clefEnClair).matches()) {
            return Optional.empty();
        }
        Instant maintenant = Instant.now(horloge);
        Optional<ClefApi> clef = clefs.findByEmpreinte(ClefsApiService.empreinte(clefEnClair))
                .filter(trouvee -> trouvee.estUtilisable(maintenant));
        clef.ifPresent(trouvee -> noterUtilisation(trouvee, maintenant));
        return clef.map(trouvee -> new ClefReconnue(trouvee.getReference(), trouvee.getPrefixe(),
                trouvee.portees(), trouvee.getQuotaMinute()));
    }

    private void noterUtilisation(ClefApi clef, Instant maintenant) {
        Instant seuil = maintenant.minus(PAS_DERNIERE_UTILISATION);
        if (clef.getDerniereUtilisation() != null && clef.getDerniereUtilisation().isAfter(seuil)) {
            return;
        }
        try {
            // La condition est rejouée en base : deux requêtes simultanées n'écrivent qu'une fois.
            clefs.noterUtilisation(clef.getId(), maintenant, seuil);
        } catch (RuntimeException e) {
            JOURNAL.warn("Dernière utilisation de la clé d'API {} non enregistrée.", clef.getPrefixe(), e);
        }
    }
}
