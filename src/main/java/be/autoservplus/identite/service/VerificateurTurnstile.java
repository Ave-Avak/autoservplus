package be.autoservplus.identite.service;

import be.autoservplus.common.journal.TraceSansMessage;
import be.autoservplus.config.SiTurnstileConfigure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Vérification <b>côté serveur</b> du jeton Turnstile.
 *
 * <h2>Pourquoi elle est indispensable</h2>
 *
 * <p>Le widget dépose un jeton dans le formulaire. Ce jeton ne vaut rien tant qu'il n
 * a pas été présenté à Cloudflare : sans cette vérification, il suffirait de poster le
 * formulaire sans passer par le widget, ou d'y mettre n'importe quelle chaîne. C'est
 * la même règle que pour le webhook de paiement : <b>le payload n'est jamais cru, le
 * statut est relu chez le prestataire</b>.</p>
 *
 * <h2>Panne</h2>
 *
 * <p><b>Une panne de Cloudflare ne bloque pas l'inscription.</b> Les trois autres
 * couches (champ piège, délai minimal, plafond par IP) restent en vigueur, et
 * refuser tout le monde parce qu'un tiers est indisponible serait lui confier la
 * disponibilité du site. Choix inverse de celui du paiement, ou un prestataire
 * injoignable interrompt le parcours : la, il n'y a rien à encaisser sans lui.</p>
 *
 * <p>La même règle vaut pour les deux autres formulaires qui appellent cette
 * vérification : la demande de mot de passe oublié, et la connexion après trois échecs
 * ({@code GardeConnexionFiltre}). Pendant une panne de Cloudflare, le contrôle
 * supplémentaire de la connexion est donc levé. Le verrouillage du compte après les
 * échecs répétés et le plafond par adresse, eux, ne dépendent d'aucun tiers et restent
 * en place : c'est ce qui rend ce choix tenable pour la connexion.</p>
 *
 * <p>Un jeton <b>absent</b> est en revanche refusé sans appel : il signale un
 * formulaire posté hors du navigateur, pas une panne.</p>
 */
@Service
@SiTurnstileConfigure
public class VerificateurTurnstile {

    private static final Logger JOURNAL = LoggerFactory.getLogger(VerificateurTurnstile.class);

    /** Nom du champ que le widget ajoute au formulaire. */
    public static final String CHAMP_JETON = "cf-turnstile-response";

    private final RestClient client;
    private final String cleSecrete;

    public VerificateurTurnstile(@Qualifier("clientTurnstile") RestClient client,
                                 @Value("${autoservplus.securite.turnstile.cle-secrete}")
                                 String cleSecrete) {
        this.client = client;
        this.cleSecrete = cleSecrete;
    }

    /**
     * Dit si le jeton est valide.
     *
     * @param jeton valeur du champ {@value #CHAMP_JETON}
     * @param ip    adresse du visiteur, transmise à Cloudflare pour affiner son
     *              analyse. Facultative de son côté
     */
    public boolean jetonValide(String jeton, String ip) {
        if (jeton == null || jeton.isBlank()) {
            JOURNAL.info("Soumission sans jeton Turnstile : ecartee.");
            return false;
        }
        MultiValueMap<String, String> corps = new LinkedMultiValueMap<>();
        corps.add("secret", cleSecrete);
        corps.add("response", jeton);
        if (ip != null && !ip.isBlank()) {
            corps.add("remoteip", ip);
        }
        try {
            Map<?, ?> reponse = client.post()
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(corps)
                    .retrieve().body(Map.class);
            boolean valide = reponse != null && Boolean.TRUE.equals(reponse.get("success"));
            if (!valide) {
                JOURNAL.info("Jeton Turnstile refuse par Cloudflare.");
            }
            return valide;
        } catch (RuntimeException echec) {
            // Ni le jeton ni la clé : la trace sert à diagnostiquer une panne, pas à
            // rejouer une soumission. La classe de la cause la plus profonde distingue un
            // délai dépassé d'un nom introuvable ou d'un refus TLS, que la seule
            // ResourceAccessException confondait.
            JOURNAL.warn("Vérification Turnstile indisponible : la soumission est acceptée,"
                    + " les autres couches restent en vigueur. ({}, cause : {})",
                    echec.getClass().getSimpleName(), TraceSansMessage.classeRacine(echec));
            return true;
        }
    }
}
