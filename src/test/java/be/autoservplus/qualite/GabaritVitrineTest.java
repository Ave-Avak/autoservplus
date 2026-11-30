package be.autoservplus.qualite;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Toute page publique ou membre s'affiche dans la mise en page de la vitrine.
 *
 * <p>Une page complète insère l'en-tête du site ou celui du back-office. Une page restée
 * sur l'ancien en-tête s'afficherait sous le nom de la plateforme, avec l'ancienne
 * navigation, au milieu d'un espace membre à l'enseigne du garage : aucune autre erreur ne
 * le signalerait. Les fragments (dossiers {@code fragments}) et les gabarits sans balise
 * {@code <html>} ne sont pas lus.</p>
 */
@DisplayName("Mise en page de la vitrine sur toute page publique ou membre")
class GabaritVitrineTest {

    private static final Path GABARITS = Path.of("src/main/resources/templates");

    private static final String ENTETE_DU_SITE = "fragments/site :: entete";
    private static final String ENTETE_DU_BACK_OFFICE = "fragments/back-office :: entete";

    /** Pages pas encore migrées. La liste ne fait que se vider. */
    private static final Set<String> A_MIGRER = Set.of(
            "identite/verification.html",
            "identite/renvoyer-verification.html",
            "identite/renvoyer-verification-envoye.html",
            "identite/mot-de-passe-oublie.html",
            "identite/mot-de-passe-demande.html",
            "identite/mot-de-passe-nouveau.html",
            "identite/mot-de-passe-lien-invalide.html",
            "identite/mot-de-passe-a-definir.html",
            "identite/definition-lien-invalide.html",
            "identite/definition-terminee.html",
            "identite/securite.html",
            "identite/codes-secours.html",
            "identite/enrolement.html",
            "identite/changement-email.html",
            "identite/changement-email-resultat.html",
            "identite/mot-de-passe-changement.html",
            "identite/mot-de-passe-modifie.html");

    @Test
    @DisplayName("chaque page insère l'en-tête du site ou celui du back-office")
    void chaquePageAUnEnteteActuel() {
        List<String> sansEntete = pages()
                .filter(page -> !contenu(page).contains(ENTETE_DU_SITE)
                        && !contenu(page).contains(ENTETE_DU_BACK_OFFICE))
                .map(GabaritVitrineTest::nom)
                .toList();

        assertThat(sansEntete).as("pages sans l'en-tête de la vitrine ni celui du back-office")
                .containsExactlyInAnyOrderElementsOf(A_MIGRER);
    }

    @Test
    @DisplayName("le test lit bien les pages, celles du site comme celles du back-office")
    void pagesLues() {
        assertThat(pages().map(GabaritVitrineTest::nom).toList())
                .contains("accueil.html", "reservation/vehicule-historique.html", "admin/administrateurs.html")
                .doesNotContain("fragments/site.html");
    }

    private static Stream<Path> pages() {
        try (Stream<Path> fichiers = Files.walk(GABARITS)) {
            return fichiers
                    .filter(chemin -> chemin.toString().endsWith(".html"))
                    // Les fichiers de fragments portent une balise <html> pour l'éditeur seulement.
                    .filter(chemin -> !("/" + nom(chemin)).contains("/fragments/"))
                    .filter(chemin -> contenu(chemin).contains("<html"))
                    .toList().stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String nom(Path page) {
        return GABARITS.relativize(page).toString().replace('\\', '/');
    }

    private static String contenu(Path page) {
        try {
            return Files.readString(page, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
