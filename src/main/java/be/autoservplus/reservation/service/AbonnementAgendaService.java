package be.autoservplus.reservation.service;

import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.AbonnementAgenda;
import be.autoservplus.reservation.repository.AbonnementAgendaRepository;
import be.autoservplus.reservation.repository.RdvRepository;
import be.autoservplus.reservation.service.dto.VueAbonnementAgenda;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Abonnement d'un membre à l'agenda de ses rendez-vous (F38).
 *
 * <p>Un client de calendrier ne s'authentifie pas : l'adresse porte un jeton de 256 bits
 * qui en tient lieu. Le jeton est rendu une seule fois, à la création, et seule son
 * empreinte est gardée (V81). Un membre qui a perdu l'adresse en crée une autre, ce qui
 * révoque aussi une copie égarée.</p>
 *
 * <p>Toute adresse qui ne mène pas à un abonnement actif d'un compte actif répond comme
 * introuvable, sans dire laquelle des conditions manque. Le jeton n'entre jamais dans un
 * message d'exception ni au journal : il vaut un mot de passe.</p>
 */
@Service
@Transactional(readOnly = true)
public class AbonnementAgendaService {

    private static final Logger JOURNAL = LoggerFactory.getLogger(AbonnementAgendaService.class);

    /** Les rendez-vous publiés commencent au plus tôt 30 jours avant la lecture. */
    static final Duration RETROSPECTIVE = Duration.ofDays(30);

    private static final int OCTETS_DU_JETON = 32;

    /** 32 octets en base64url sans remplissage : 43 caractères. */
    private static final Pattern FORME_DU_JETON = Pattern.compile("[A-Za-z0-9_-]{43}");

    private static final SecureRandom ALEA = new SecureRandom();

    private final AbonnementAgendaRepository abonnements;
    private final UtilisateurRepository utilisateurs;
    private final RdvRepository rdvs;
    private final RedactionAgenda redaction;
    private final FuseauGarage fuseau;
    private final Clock horloge;
    private final String urlPublique;

    public AbonnementAgendaService(AbonnementAgendaRepository abonnements, UtilisateurRepository utilisateurs,
                                   RdvRepository rdvs, RedactionAgenda redaction, FuseauGarage fuseau,
                                   Clock horloge, @Value("${autoservplus.url-publique}") String urlPublique) {
        this.abonnements = abonnements;
        this.utilisateurs = utilisateurs;
        this.rdvs = rdvs;
        this.redaction = redaction;
        this.fuseau = fuseau;
        this.horloge = horloge;
        this.urlPublique = urlPublique.endsWith("/")
                ? urlPublique.substring(0, urlPublique.length() - 1)
                : urlPublique;
    }

    /** Abonnement actif du membre connecté, s'il en a un. */
    @PreAuthorize("isAuthenticated()")
    public Optional<VueAbonnementAgenda> actif(String email) {
        return abonnements.actifDuMembre(membre(email).getId())
                .map(a -> new VueAbonnementAgenda(fuseau.jour(a.getCreatedAt()), a.getDernierAccesLe()));
    }

    /**
     * Crée l'abonnement du membre connecté et rend son adresse, la seule fois où elle est
     * connue. Un abonnement déjà actif est révoqué dans la même transaction.
     */
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public String creer(String email) {
        Utilisateur membre = membre(email);
        // Révoqué et écrit avant l'insertion : l'index partiel de V81 refuserait sinon
        // deux abonnements actifs le temps de la transaction.
        abonnements.actifDuMembre(membre.getId()).ifPresent(ancien -> {
            ancien.revoquer(horloge.instant());
            abonnements.saveAndFlush(ancien);
        });

        byte[] octets = new byte[OCTETS_DU_JETON];
        ALEA.nextBytes(octets);
        String jeton = Base64.getUrlEncoder().withoutPadding().encodeToString(octets);
        AbonnementAgenda abonnement = abonnements.save(new AbonnementAgenda(membre, empreinte(jeton)));

        JOURNAL.info("Abonnement agenda {} cree pour le compte {}", abonnement.getReference(), membre.getReference());
        return urlPublique + "/agenda/" + jeton + ".ics";
    }

    /** Révoque l'abonnement actif du membre connecté. Sans abonnement actif, rien ne change. */
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public boolean revoquer(String email) {
        return abonnements.actifDuMembre(membre(email).getId())
                .map(abonnement -> {
                    abonnement.revoquer(horloge.instant());
                    JOURNAL.info("Abonnement agenda {} revoque", abonnement.getReference());
                    return true;
                })
                .orElse(false);
    }

    /**
     * Calendrier servi à l'adresse d'abonnement, sans authentification : le jeton en tient
     * lieu. Note le jour de lecture, au plus une écriture par jour.
     *
     * @throws RessourceIntrouvableException jeton mal formé, inconnu ou révoqué, ou compte
     *                                       qui n'est plus actif
     */
    @Transactional
    public String calendrier(String jeton) {
        if (jeton == null || !FORME_DU_JETON.matcher(jeton).matches()) {
            throw introuvable();
        }
        AbonnementAgenda abonnement = abonnements.actifParEmpreinte(empreinte(jeton))
                .orElseThrow(AbonnementAgendaService::introuvable);
        Utilisateur membre = abonnement.getMembre();
        if (membre.getStatut() != StatutUtilisateur.ACTIF) {
            throw introuvable();
        }

        Instant maintenant = horloge.instant();
        abonnements.noterAcces(abonnement.getId(), fuseau.jour(maintenant));
        // La langue du profil et non celle de la requête : un client de calendrier
        // n'envoie pas toujours Accept-Language, et le membre a choisi la sienne.
        Locale langue = Locale.forLanguageTag(membre.getLangue().name());
        return redaction.pourLAbonnement(rdvs.duMembreDepuis(membre.getId(), maintenant.minus(RETROSPECTIVE)),
                langue);
    }

    private Utilisateur membre(String email) {
        return utilisateurs.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
    }

    /** Sans le jeton dans le message : l'exception peut finir dans un journal. */
    private static RessourceIntrouvableException introuvable() {
        return new RessourceIntrouvableException("Abonnement agenda", "jeton masque");
    }

    /**
     * SHA-256 en hexadécimal minuscule. Sans sel ni coût : le jeton est tiré au hasard
     * sur 256 bits, aucune attaque par dictionnaire ne s'y applique.
     */
    static String empreinte(String jeton) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(jeton.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 absent de la JVM", e);
        }
    }
}
