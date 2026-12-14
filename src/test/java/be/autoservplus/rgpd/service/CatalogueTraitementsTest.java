package be.autoservplus.rgpd.service;

import be.autoservplus.config.HebergeurPlateforme;
import be.autoservplus.rgpd.service.dto.ExportDonnees;
import be.autoservplus.rgpd.service.dto.InformationsTraitement;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rappel légal de l'article 15 : structure, complétude et disponibilité dans les
 * trois langues.
 *
 * <p>Le test monte un vrai {@code MessageSource} sur les fichiers du projet plutôt
 * qu'un bouchon : ce qui doit être vérifié ici n'est pas que le composant sait
 * concaténer des clés, c'est qu'<b>aucune mention obligatoire ne manque</b> dans le
 * fichier livré. Un bouchon rendrait le test vert avec des fichiers vides.
 */
@DisplayName("CatalogueTraitements")
class CatalogueTraitementsTest {

    private static final HebergeurPlateforme RAILWAY = new HebergeurPlateforme("Railway Corporation",
            "548 Market St PMB 68956, San Francisco, CA 94104, États-Unis", "https://railway.com", true);

    private final CatalogueTraitements catalogue = new CatalogueTraitements(messageSource(), RAILWAY);

    private static ResourceBundleMessageSource messageSource() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        // Même réglage que application.yml : la langue du système de build ne doit
        // pas décider du contenu d'un document juridique.
        source.setFallbackToSystemLocale(false);
        return source;
    }

    @Nested
    @DisplayName("Informations de traitement")
    class Informations {

        @Test
        @DisplayName("expose les cinq rubriques exigees par l'article 15, toutes non vides")
        void rubriquesCompletes() {
            InformationsTraitement infos = catalogue.informationsTraitement(Locale.FRENCH);

            assertThat(infos.responsableTraitement()).isNotBlank();
            assertThat(infos.finalites()).isNotEmpty();
            assertThat(infos.categoriesDonnees()).isNotEmpty();
            assertThat(infos.destinataires()).isNotEmpty();
            assertThat(infos.dureesConservation()).isNotEmpty();
            assertThat(infos.droits()).isNotEmpty();
            assertThat(infos.exerciceDesDroits()).isNotBlank();
            assertThat(infos.note()).isNotBlank();
        }

        @Test
        @DisplayName("associe une base legale a chaque finalite (article 6)")
        void chaqueFinaliteAUneBaseLegale() {
            InformationsTraitement infos = catalogue.informationsTraitement(Locale.FRENCH);

            assertThat(infos.finalites()).allSatisfy(finalite -> {
                assertThat(finalite.code()).isNotBlank();
                assertThat(finalite.libelle()).isNotBlank();
                assertThat(finalite.baseLegale()).isNotBlank();
            });
        }

        @Test
        @DisplayName("declare les sous-traitants reellement mobilises : paiement, courriel, hebergement")
        void declareLesSousTraitants() {
            InformationsTraitement infos = catalogue.informationsTraitement(Locale.FRENCH);

            assertThat(infos.destinataires())
                    .extracting(InformationsTraitement.Destinataire::nom)
                    .contains("Mollie B.V.", "Brevo");
            assertThat(infos.destinataires()).allSatisfy(destinataire -> {
                assertThat(destinataire.role()).isNotBlank();
                assertThat(destinataire.pays()).isNotBlank();
            });
        }

        @Test
        @DisplayName("cite l'article du RGPD qui fonde chaque droit rappele")
        void chaqueDroitCiteSonArticle() {
            InformationsTraitement infos = catalogue.informationsTraitement(Locale.FRENCH);

            assertThat(infos.droits()).allSatisfy(droit -> {
                assertThat(droit.libelle()).isNotBlank();
                assertThat(droit.article()).isNotBlank();
            });
            assertThat(infos.droits())
                    .extracting(InformationsTraitement.Droit::article)
                    .contains("Article 15 du RGPD", "Article 20 du RGPD");
        }

        @Test
        @DisplayName("mentionne la conservation comptable de 7 ans")
        void mentionneLaConservationComptable() {
            InformationsTraitement infos = catalogue.informationsTraitement(Locale.FRENCH);

            assertThat(infos.dureesConservation())
                    .extracting(InformationsTraitement.DureeConservation::duree)
                    .anySatisfy(duree -> assertThat(duree).contains("7 ans"));
        }

        @ParameterizedTest(name = "langue {0}")
        @ValueSource(strings = {"fr", "nl", "en"})
        @DisplayName("se resout dans les trois langues sans cle manquante")
        void disponibleDansLesTroisLangues(String langue) {
            InformationsTraitement infos =
                    catalogue.informationsTraitement(Locale.forLanguageTag(langue));

            assertThat(infos.responsableTraitement()).isNotBlank();
            // Quatorze : le devis (F15), la messagerie, l'abonnement à l'agenda, la rétractation,
            // l'annulation par le garage et le statut du compte ont chacun leur finalité.
            assertThat(infos.finalites()).hasSize(14);
            assertThat(infos.categoriesDonnees()).hasSize(9).allSatisfy(
                    categorie -> assertThat(categorie).isNotBlank());
            // Cinq depuis l'ajout de Cloudflare (Turnstile) et de Have I Been Pwned.
            // Le compte seul ne dit rien : chaque destinataire doit être nommé, avoir
            // un rôle et un pays traduits, sans quoi une clé absente passerait pour un
            // destinataire valide dans l'export remis au membre (article 15.1.c).
            assertThat(infos.destinataires()).hasSize(5).allSatisfy(destinataire -> {
                assertThat(destinataire.nom()).isNotBlank().doesNotStartWith("??");
                assertThat(destinataire.role()).isNotBlank().doesNotStartWith("??");
                assertThat(destinataire.pays()).isNotBlank().doesNotStartWith("??");
            });
            assertThat(infos.dureesConservation()).hasSize(10);
            assertThat(infos.droits()).hasSize(8);
        }

        @Test
        @DisplayName("l'hébergeur est nommé par la configuration, son pays suit son établissement")
        void hebergeurDuDeploiement() {
            assertThat(catalogue.informationsTraitement(Locale.FRENCH).destinataires())
                    .filteredOn(destinataire -> destinataire.nom().equals("Railway Corporation"))
                    .singleElement()
                    .satisfies(railway -> assertThat(railway.pays()).isEqualTo("États-Unis (données stockées "
                            + "dans l'Union européenne, transfert encadré par le cadre de protection des données "
                            + "UE-États-Unis)"));

            CatalogueTraitements hetzner = new CatalogueTraitements(messageSource(), new HebergeurPlateforme(
                    "Hetzner Online GmbH", "Industriestr. 25, 91710 Gunzenhausen, Allemagne",
                    "https://www.hetzner.com", false));
            assertThat(hetzner.informationsTraitement(Locale.FRENCH).destinataires())
                    .filteredOn(destinataire -> destinataire.nom().equals("Hetzner Online GmbH"))
                    .singleElement()
                    .satisfies(allemagne -> assertThat(allemagne.pays()).isEqualTo("Allemagne (Union européenne)"));
        }

        @Test
        @DisplayName("l'abonnement à l'agenda a sa finalité et sa durée")
        void agenda() {
            InformationsTraitement infos = catalogue.informationsTraitement(Locale.FRENCH);
            assertThat(infos.finalites()).anySatisfy(finalite -> {
                assertThat(finalite.libelle()).isEqualTo("Abonnement de votre agenda à vos rendez-vous, si vous l'activez");
                assertThat(finalite.baseLegale()).isEqualTo("Exécution du contrat (article 6.1.b RGPD), à votre demande");
            });
            assertThat(infos.dureesConservation()).anySatisfy(duree -> {
                assertThat(duree.donnees()).isEqualTo("Lien d'abonnement à l'agenda");
                assertThat(duree.duree()).isEqualTo("Valable jusqu'à ce que vous le révoquiez. Supprimé avec votre compte.");
            });
        }
    }

    /**
     * La politique publique reprend le registre de l'export, sauf deux lignes écrites pour
     * celui qui tient déjà le fichier en main : la page les dit pour un lecteur qui ne l'a
     * pas encore téléchargé.
     */
    @Nested
    @DisplayName("Politique publique")
    class PolitiquePublique {

        @ParameterizedTest(name = "langue {0}")
        @ValueSource(strings = {"fr", "nl", "en"})
        @DisplayName("seules les lignes de l'accès et de la portabilité diffèrent de l'export")
        void deuxLignesPropresALaPage(String langue) {
            Locale locale = Locale.forLanguageTag(langue);
            InformationsTraitement export = catalogue.informationsTraitement(locale);
            InformationsTraitement page = catalogue.informationsPubliees(locale);

            assertThat(page.droits()).extracting(InformationsTraitement.Droit::article)
                    .containsExactlyElementsOf(export.droits().stream()
                            .map(InformationsTraitement.Droit::article).toList());
            for (int i = 0; i < export.droits().size(); i++) {
                boolean propreALaPage = i == 0 || i == 4;
                assertThat(page.droits().get(i).libelle().equals(export.droits().get(i).libelle()))
                        .as("ligne %d", i).isEqualTo(!propreALaPage);
            }
            assertThat(page.finalites()).isEqualTo(export.finalites());
            assertThat(page.dureesConservation()).isEqualTo(export.dureesConservation());
            assertThat(page.exerciceDesDroits()).isEqualTo(export.exerciceDesDroits());
        }

        @Test
        @DisplayName("la page parle de l'export à télécharger, une archive ZIP qui contient le JSON")
        void texteDeLaPage() {
            InformationsTraitement page = catalogue.informationsPubliees(Locale.FRENCH);

            assertThat(page.droits().get(0).libelle())
                    .startsWith("Droit d'accès à vos données : l'export téléchargé depuis votre compte")
                    .doesNotContain("présent fichier");
            assertThat(page.droits().get(4).libelle())
                    .contains("archive ZIP", "(JSON)", "photos prises par le garage pendant les interventions")
                    .doesNotContain("ce fichier est structuré");
        }
    }

    @Nested
    @DisplayName("Exclusions")
    class NotesExclusion {

        @ParameterizedTest(name = "langue {0}")
        @ValueSource(strings = {"fr", "nl", "en"})
        @DisplayName("porte les trois notes d'exclusion dans les trois langues")
        void troisNotes(String langue) {
            ExportDonnees.Exclusions exclusions =
                    catalogue.exclusions(Locale.forLanguageTag(langue));

            assertThat(exclusions.motDePasse()).isNotBlank();
            assertThat(exclusions.donneesBancaires()).isNotBlank();
            assertThat(exclusions.secretsTechniques()).isNotBlank();
        }
    }

    /**
     * Garde-fou du chantier i18n : {@code ResourceBundle} retombe silencieusement
     * sur le fichier par défaut quand une clé manque en NL ou en EN. Un export
     * néerlandophone pourrait donc partir avec des mentions légales francaises sans
     * qu'aucune exception ne soit levée. La comparaison porte sur les fichiers
     * eux-mêmes, seul endroit où le trou est visible.
     */
    @Test
    @DisplayName("les cles rgpd.* existent a l'identique en FR, NL et EN")
    void aucuneCleManquanteEnNlOuEn() throws IOException {
        Set<String> francais = clesRgpd("/i18n/messages.properties");
        Set<String> neerlandais = clesRgpd("/i18n/messages_nl.properties");
        Set<String> anglais = clesRgpd("/i18n/messages_en.properties");

        assertThat(francais).isNotEmpty();
        assertThat(neerlandais).containsExactlyInAnyOrderElementsOf(francais);
        assertThat(anglais).containsExactlyInAnyOrderElementsOf(francais);
    }

    private static Set<String> clesRgpd(String ressource) throws IOException {
        Properties proprietes = new Properties();
        try (InputStream flux = CatalogueTraitementsTest.class.getResourceAsStream(ressource)) {
            assertThat(flux).as("fichier %s absent du classpath", ressource).isNotNull();
            proprietes.load(new InputStreamReader(flux, StandardCharsets.UTF_8));
        }
        return proprietes.stringPropertyNames().stream()
                .filter(cle -> cle.startsWith("rgpd."))
                .collect(Collectors.toSet());
    }
}
