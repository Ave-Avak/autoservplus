package be.autoservplus.communication.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.core.type.filter.AssignableTypeFilter;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Un envoi de courriel doit être câblé dans TOUT environnement, et ce test le
 * verifie a la structure plutôt qu'au démarrage.
 *
 * <p><b>Le défaut qu'il verrouille a réellement existe.</b>
 * L'implémentation console, alors seule implémentation de {@link ServiceCourriel},
 * portait {@code @Profile("!prod")} : démarrer en profil {@code prod} échouait
 * au cablage, faute de bean à injecter. Le problème ne se voyait dans aucun test,
 * puisqu'aucun ne demarre sous ce profil. Il ne serait apparu qu'au premier
 * déploiement réel, c'est-à-dire au pire moment.</p>
 *
 * <p>La regle est generale et se lit telle quelle : tant qu'il n'existe qu'une
 * implémentation, elle ne peut être conditionnee par rien. Le relais SMTP n'en a pas
 * ajoute une seconde : {@link CourrielSortant} reste l'unique implémentation, et le
 * choix entre relais et journal se fait en dessous, par {@link TransportCourriel}, dans
 * une seule méthode de configuration.</p>
 */
@DisplayName("Disponibilite du service de courriel")
class ServiceCourrielDisponibleTest {

    @Test
    @DisplayName("l unique implementation n est conditionnee par aucun profil")
    void uniqueImplementationInconditionnelle() {
        var chercheur = new ClassPathScanningCandidateComponentProvider(false);
        chercheur.addIncludeFilter(new AssignableTypeFilter(ServiceCourriel.class));
        List<String> implementations = chercheur
                .findCandidateComponents("be.autoservplus")
                .stream()
                .map(definition -> definition.getBeanClassName())
                .toList();

        assertThat(implementations)
                .as("implementations de ServiceCourriel trouvees au classpath")
                .hasSize(1);

        Class<?> unique = chargerLaClasse(implementations.get(0));
        assertThat(unique.getAnnotation(Profile.class))
                .as("""
                        %s est la seule implementation de ServiceCourriel : la conditionner \
                        a un profil prive les autres environnements de tout envoi, et le \
                        contexte Spring echoue au cablage. Si une seconde implementation \
                        vient d etre ajoutee, c est ce test qu il faut reecrire, pour \
                        verifier que les conditions des deux couvrent tous les cas.""",
                        unique.getSimpleName())
                .isNull();
    }

    private static Class<?> chargerLaClasse(String nom) {
        try {
            return Class.forName(nom);
        } catch (ClassNotFoundException introuvable) {
            throw new IllegalStateException(
                    "Classe detectee au scan mais introuvable : " + nom, introuvable);
        }
    }
}
