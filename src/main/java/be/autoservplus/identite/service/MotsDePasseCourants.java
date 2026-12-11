package be.autoservplus.identite.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Liste embarquée des mots de passe les plus fréquents, première des deux couches de
 * refus. La seconde est {@link VerificateurCompromission}, qui interroge un service
 * distant.
 *
 * <p><b>Filtrée à quinze caractères et plus</b> : en deçà, la longueur minimale refuse
 * déjà. Le filtrage ramene le million d'entrées de la source a 10 908, soit 188 Ko :
 * assez petit pour tenir en mémoire sans qu'il faille y reflechir. Source et licence :
 * {@code THIRD-PARTY.md}.</p>
 *
 * <p>Comparaison <b>insensible à la casse</b>. Une liste de mots de passe fréquents
 * décrit des habitudes humaines, pas des chaînes exactes : accepter
 * {@code Motdepasse123456} parce que la liste porte {@code motdepasse123456} ne
 * protégerait de rien.</p>
 *
 * <p>Chargée une fois au démarrage dans un {@link Set}. Une lecture du fichier a
 * chaque vérification coûterait un accès disque sur le chemin d'inscription, pour une
 * ressource qui ne change jamais entre deux déploiements.</p>
 */
@Service
public class MotsDePasseCourants {

    private static final Logger JOURNAL = LoggerFactory.getLogger(MotsDePasseCourants.class);
    private static final String RESSOURCE = "securite/mots-de-passe-courants.txt";

    private final Set<String> courants;

    public MotsDePasseCourants() {
        this.courants = charger();
        JOURNAL.info("Liste des mots de passe courants chargee : {} entrees.", courants.size());
    }

    /** Vrai si le mot de passe figure dans la liste, quelle qu'en soit la casse. */
    public boolean estCourant(String motDePasse) {
        return motDePasse != null
                && courants.contains(motDePasse.toLowerCase(Locale.ROOT));
    }

    public int taille() {
        return courants.size();
    }

    /**
     * Échoue bruyamment si la ressource manque. Un démarrage silencieux avec une liste
     * vide laisserait croire que la couche fonctionne alors qu'elle accepterait tout :
     * exactement le genre de panne qu'on ne découvre jamais.
     */
    private static Set<String> charger() {
        Set<String> lues = new HashSet<>(16_384);
        try (BufferedReader lecteur = new BufferedReader(new InputStreamReader(
                new ClassPathResource(RESSOURCE).getInputStream(), StandardCharsets.UTF_8))) {
            String ligne;
            while ((ligne = lecteur.readLine()) != null) {
                String nettoyee = ligne.trim();
                if (!nettoyee.isEmpty()) {
                    lues.add(nettoyee.toLowerCase(Locale.ROOT));
                }
            }
        } catch (IOException echec) {
            throw new UncheckedIOException(
                    "Liste des mots de passe courants introuvable : " + RESSOURCE, echec);
        }
        if (lues.isEmpty()) {
            throw new IllegalStateException(
                    "Liste des mots de passe courants vide : " + RESSOURCE);
        }
        return Set.copyOf(lues);
    }
}
