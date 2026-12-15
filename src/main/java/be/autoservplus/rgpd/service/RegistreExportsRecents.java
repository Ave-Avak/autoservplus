package be.autoservplus.rgpd.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mémoire des derniers exports produits, une entrée par membre : elle porte la
 * limite d'un export par vingt-quatre heures (F22).
 *
 * <p><b>Pourquoi en mémoire et non en base.</b> Un export est une <i>lecture</i> :
 * exercer un droit d'accès ne doit rien écrire dans le dossier de la personne, et
 * ajouter une colonne « date du dernier export » à la table {@code utilisateur}
 * demanderait une migration pour stocker un compteur de service. La table
 * {@code utilisateur} porte déjà le seul précédent de limitation du projet
 * ({@code tentatives_echouees}, {@code verrouille_jusqu_a}), mais celui-la
 * protège le compte lui-même et survit volontairement au redémarrage, ce qui n'est
 * pas le cas ici.
 *
 * <p><b>Limites assumées</b>, à documenter au rapport écrit :
 * <ul>
 *   <li>la mémoire est perdue au redémarrage, un membre pourrait obtenir un
 *       second export après un déploiement. Le risque est celui d'une lecture
 *       supplémentaire de son propre dossier, sans conséquence sur la
 *       confidentialité.</li>
 *   <li>elle n'est pas partagée entre instances. La V1 est mono-instance. Une
 *       exécution repartie demanderait un magasin commun (cache distribue ou
 *       table dédiée, donc migration).</li>
 * </ul>
 *
 * <p>L'horloge est injectée : la limite est une règle temporelle, elle doit se
 * tester sans attendre vingt-quatre heures.
 *
 * <p>Les adresses sont normalisées en minuscules : {@code Locale.ROOT} et non la
 * locale par défaut, dont la casse turque transformerait un {@code I} en
 * {@code ı} et ferait diverger la clef.
 */
@Component
public class RegistreExportsRecents {

    /** Un export par période glissante de 24 heures et par membre (F22). */
    public static final Duration DELAI_ENTRE_EXPORTS = Duration.ofHours(24);

    private final Map<String, Instant> derniersExports = new ConcurrentHashMap<>();
    private final Clock horloge;

    public RegistreExportsRecents(Clock horloge) {
        this.horloge = horloge;
    }

    /** Instant du dernier export du membre, s'il en existe un encore dans la fenêtre. */
    public Optional<Instant> dernierExport(String email) {
        Instant dernier = derniersExports.get(clef(email));
        if (dernier == null || !estDansLaFenetre(dernier)) {
            return Optional.empty();
        }
        return Optional.of(dernier);
    }

    /**
     * Temps restant avant qu'un nouvel export soit possible.
     *
     * @return vide si le membre peut exporter maintenant
     */
    public Optional<Duration> attenteRestante(String email) {
        return dernierExport(email)
                .map(dernier -> Duration.between(Instant.now(horloge),
                        dernier.plus(DELAI_ENTRE_EXPORTS)));
    }

    /**
     * Enregistre un export qui vient d'aboutir.
     *
     * <p>Purge au passage les entrées sorties de la fenêtre : sans elle, la carte
     * grandirait indéfiniment avec la population des membres. Le nettoyage a lieu
     * ici plutôt que dans une tache planifiée : l'écriture est rare, et une tache
     * de plus pour quelques entrées périmées serait disproportionnee.
     */
    public void enregistrer(String email) {
        derniersExports.entrySet().removeIf(entree -> !estDansLaFenetre(entree.getValue()));
        derniersExports.put(clef(email), Instant.now(horloge));
    }

    private boolean estDansLaFenetre(Instant export) {
        return Instant.now(horloge).isBefore(export.plus(DELAI_ENTRE_EXPORTS));
    }

    private static String clef(String email) {
        return email.toLowerCase(Locale.ROOT);
    }
}
