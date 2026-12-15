package be.autoservplus.api.web;

import be.autoservplus.support.Navigateur;
import be.autoservplus.support.SocleIntegration;
import com.microsoft.playwright.Page;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Swagger UI ouverte dans Chromium contre le serveur réel.
 *
 * <p>La page de documentation a une politique de contenu sans {@code unsafe-inline} ni
 * hôte tiers. Qu'elle s'affiche quand même ne se lit ni dans le code ni dans une réponse
 * HTTP : seul un navigateur applique la politique et dit ce qu'il a refusé. Le test ouvre
 * donc la page, attend les opérations du contrat, déplie une opération et la fenêtre de la
 * clé, et exige une console sans erreur.</p>
 *
 * <p>Ce test a montré la seule chose refusée à Swagger UI 5.32 : la balise {@code <style>}
 * du logo de la barre du haut. La barre est retirée par configuration plutôt que la
 * politique assouplie. Une montée de version qui ajouterait un style en ligne ferait
 * échouer ce test.</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Documentation de l'API dans le navigateur (serveur réel, Chromium)")
class DocumentationApiNavigateurIT extends SocleIntegration {

    @LocalServerPort private int port;

    private Navigateur navigateur;

    @BeforeAll
    void lancer() {
        navigateur = new Navigateur(port);
    }

    @AfterAll
    void fermer() {
        if (navigateur != null) {
            navigateur.close();
        }
    }

    @Test
    @DisplayName("la page s'affiche sous sa politique de contenu : opérations, détail, fenêtre de la clé, console vide")
    void swaggerUiSousLaPolitiqueDeContenu() {
        navigateur.parcourir("documentation-api", 1280, null, contexte -> {
            List<String> journal = new ArrayList<>();
            Page page = contexte.newPage();
            page.onPageError(erreur -> journal.add("erreur JavaScript : " + erreur));
            page.onConsoleMessage(message -> {
                if ("error".equals(message.type()) || message.text().contains("Content Security Policy")) {
                    journal.add(message.type() + " : " + message.text());
                }
            });

            page.navigate("/api/v1/docs");
            page.waitForSelector(".opblock-summary-path");

            assertThat(page.url()).endsWith("/api/v1/swagger-ui/index.html");
            // La barre du haut est retirée : son logo porte une balise <style> en ligne, la seule
            // chose que la politique refusait à Swagger UI.
            assertThat(page.locator(".topbar").count()).as("barre du haut de Swagger UI").isZero();
            assertThat(page.locator(".opblock-summary-path").allTextContents())
                    .anyMatch(chemin -> chemin.contains("/api/v1/prestations"))
                    .anyMatch(chemin -> chemin.contains("/api/v1/articles"));

            // Le détail d'une opération et la fenêtre « Authorize » posent le plus de styles.
            page.locator(".opblock-summary-get").first().click();
            page.waitForSelector(".opblock-body");
            page.locator("button.authorize").first().click();
            page.waitForSelector(".modal-ux");
            assertThat(page.locator(".modal-ux").textContent()).contains("clefApi");
            Navigateur.capturer(page, "documentation-api");

            assertThat(journal).as("console de la page de documentation").isEmpty();
        });
    }
}
