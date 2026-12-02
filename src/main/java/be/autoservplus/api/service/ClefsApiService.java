package be.autoservplus.api.service;

import be.autoservplus.api.domain.ClefApi;
import be.autoservplus.api.domain.PorteeClefApi;
import be.autoservplus.api.repository.ClefApiRepository;
import be.autoservplus.api.service.dto.ClefApiVue;
import be.autoservplus.api.service.dto.ClefCreee;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.temps.FuseauGarage;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Clés d'API du back-office (D1, Q-S-8) : création, liste, révocation.
 *
 * <p>Une clé est faite du préfixe de format {@code asp_} et de 32 octets tirés par
 * {@link SecureRandom}, en Base64 sans remplissage. Le préfixe de format la rend
 * reconnaissable par un outil de détection de secrets dans un dépôt ou un journal. Les
 * douze premiers caractères sont gardés en clair pour reconnaître la clé dans la liste,
 * les 35 suivants (plus de 200 bits) restent secrets.</p>
 */
@Service
@Transactional
public class ClefsApiService {

    static final String FORMAT = "asp_";
    static final int LONGUEUR_PREFIXE = 12;
    private static final int OCTETS_ALEATOIRES = 32;

    /** Quota de V1 par défaut. La limite par clé arrive avec la chaîne de /api/**. */
    static final int QUOTA_MINUTE = 60;

    private final ClefApiRepository clefs;
    private final Clock horloge;
    private final FuseauGarage fuseau;
    private final SecureRandom aleatoire = new SecureRandom();

    public ClefsApiService(ClefApiRepository clefs, Clock horloge, FuseauGarage fuseau) {
        this.clefs = clefs;
        this.horloge = horloge;
        this.fuseau = fuseau;
    }

    /**
     * Crée la clé du formulaire qui porte ce jeton, une seule fois.
     *
     * <p>Recharger la page de la clé créée renvoie le même formulaire. Le second envoi est
     * refusé : il créerait une seconde clé que personne n'a demandée. La lecture préalable
     * donne le refus dans le cas courant, la contrainte d'unicité le garantit quand deux
     * envois arrivent ensemble.</p>
     *
     * @throws ClefDejaCreeeException si ce formulaire a déjà donné une clé
     */
    public ClefCreee creer(String libelle, Set<PorteeClefApi> portees, UUID jeton) {
        if (clefs.existsByJetonCreation(jeton)) {
            throw new ClefDejaCreeeException();
        }
        byte[] octets = new byte[OCTETS_ALEATOIRES];
        aleatoire.nextBytes(octets);
        String enClair = FORMAT + Base64.getUrlEncoder().withoutPadding().encodeToString(octets);
        try {
            ClefApi clef = clefs.saveAndFlush(new ClefApi(libelle, empreinte(enClair),
                    enClair.substring(0, LONGUEUR_PREFIXE), QUOTA_MINUTE, portees, null, jeton));
            return new ClefCreee(vue(clef), enClair);
        } catch (DataIntegrityViolationException e) {
            if (e.getMessage() != null && e.getMessage().contains("uq_clef_api_jeton_creation")) {
                throw new ClefDejaCreeeException();
            }
            throw e;
        }
    }

    @Transactional(readOnly = true)
    public List<ClefApiVue> clefs() {
        return clefs.findAllByOrderByActifDescCreatedAtDesc().stream().map(this::vue).toList();
    }

    @Transactional(readOnly = true)
    public ClefApiVue clef(UUID reference) {
        return vue(trouver(reference));
    }

    /**
     * Révoquer une clé déjà révoquée ne change rien : la première date et le premier auteur
     * restent.
     *
     * @param auteur adresse de l'administrateur connecté
     */
    public ClefApiVue revoquer(UUID reference, String auteur) {
        ClefApi clef = trouver(reference);
        clef.revoquer(Instant.now(horloge), auteur);
        return vue(clef);
    }

    /**
     * Empreinte SHA-256 en hexadécimal, seule forme stockée de la clé. Sans sel : la clé est
     * tirée au hasard et doit se retrouver par égalité à chaque requête.
     */
    public static String empreinte(String clefEnClair) {
        try {
            byte[] condense = MessageDigest.getInstance("SHA-256")
                    .digest(clefEnClair.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(condense);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 est exigé de toute JVM", e);
        }
    }

    private ClefApi trouver(UUID reference) {
        return clefs.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Clé d'API", reference));
    }

    private ClefApiVue vue(ClefApi clef) {
        Instant maintenant = Instant.now(horloge);
        return new ClefApiVue(clef.getReference(), clef.getLibelle(), clef.getPrefixe(), clef.portees(),
                local(clef.getCreatedAt()), clef.getCreatedBy(), local(clef.getRevoqueeLe()),
                local(clef.getDerniereUtilisation()), clef.estUtilisable(maintenant));
    }

    private LocalDateTime local(Instant instant) {
        return instant == null ? null : fuseau.heureLocale(instant);
    }
}
