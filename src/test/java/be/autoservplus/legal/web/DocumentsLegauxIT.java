package be.autoservplus.legal.web;

import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.DelaiRetractation;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Documents légaux publics servis et rendus réellement.
 *
 * <p>Le défaut corrigé était exactement celui-là : les trois adresses étaient
 * ouvertes dans la configuration de sécurité et citées par treize liens de
 * gabarits, sans contrôleur derrière. Un test qui se contenterait de vérifier la
 * configuration serait donc <b>resté vert</b> tout le temps où les pages
 * répondaient 404. C'est le rendu complet qui fait foi ici, et c'est pourquoi ces
 * cas sont des tests d'intégration et non des {@code @WebMvcTest} à doublures : ils
 * traversent Thymeleaf, la résolution des messages et la liaison de la
 * configuration.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Documents legaux publics (integration)")
class DocumentsLegauxIT extends SocleIntegration {

    @Autowired private MockMvc mvc;

    @Nested
    @DisplayName("Accessibles sans compte")
    class Ouvertes {

        /**
         * Anonyme et non simplement « non authentifié » : ces pages doivent être
         * lisibles AVANT la création du compte, puisque l'inscription et la commande
         * demandent d'en accepter le contenu.
         */
        @ParameterizedTest(name = "{0} repond 200")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite"})
        @DisplayName("les trois adresses citees par les liens de gabarits sont servies")
        void servies(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("text/html"));
        }

        /**
         * La bannière de brouillon est une exigence de fond, pas une decoration : un
         * document légal provisoire qui ne s'annonce pas comme tel sera lu comme
         * définitif. Elle doit donc être sur les trois pages, sans exception.
         */
        @ParameterizedTest(name = "{0} porte la banniere de brouillon")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite"})
        @DisplayName("chaque page annonce qu elle est un brouillon")
        void brouillonAnnonce(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(
                            Matchers.containsString("Document provisoire")))
                    // Aucune clause ne porte plus de passage entre crochets : le bandeau
                    // n'annonce plus de texte à compléter.
                    .andExpect(content().string(Matchers.not(
                            Matchers.containsString("entre crochets"))));
        }
    }

    @Nested
    @DisplayName("Contenu assemble depuis les sources reelles")
    class SourcesReelles {

        /**
         * L'identité affichée vient de {@code autoservplus.garage.*} : la même
         * configuration qui imprime l'en-tête des factures. Le test s'appuie sur les
         * valeurs de démonstration livrées : si quelqu'un recopiait une identité en
         * dur dans le gabarit, la surcharge par variable d'environnement cesserait
         * d'agir sans que rien ne le signale.
         */
        @Test
        @DisplayName("les mentions legales lisent l identite de la configuration")
        void identiteDepuisLaConfiguration() throws Exception {
            mvc.perform(get("/mentions-legales").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(
                            Matchers.containsString("BE0123456789")))
                    .andExpect(content().string(
                            Matchers.containsString("0123.456.789")));
        }

        @Test
        @DisplayName("les mentions légales portent la forme juridique et la mention RPM d'une société")
        void formeJuridiqueEtRpm() throws Exception {
            mvc.perform(get("/mentions-legales").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(Matchers.containsString("Forme juridique")))
                    .andExpect(content().string(Matchers.containsString("SRL")))
                    .andExpect(content().string(Matchers.containsString("RPM Bruxelles")));
        }

        /**
         * L'identité des pages légales écrit l'adresse comme la page de contact, une virgule
         * avant le pays. Elle écrivait « 1000 Bruxelles Belgique ».
         */
        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite", "/contact",
                "/documents/cgv/CGV-2026-05"})
        @DisplayName("l'adresse du garage porte une virgule avant le pays, sur chaque page qui l'écrit")
        void adresseAvecLePays(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(Matchers.containsString("1000 Bruxelles, Belgique")));
        }

        /**
         * Une page néerlandaise porte l'identité écrite en néerlandais, comme les documents
         * ({@code autoservplus.garage.nl.*}). Le texte archivé suit la langue du texte servi,
         * ici le néerlandais puisque CGV-2026-05 existe dans cette langue.
         */
        @ParameterizedTest(name = "{0} en néerlandais")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite", "/contact",
                "/documents/cgv/CGV-2026-05"})
        @DisplayName("une page en néerlandais porte la forme juridique, l'adresse et le registre en néerlandais")
        void identiteEnNeerlandais(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "nl"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(Matchers.containsString("Rechtspersonenregister")))
                    .andExpect(content().string(Matchers.containsString("RPR Brussel")))
                    .andExpect(content().string(Matchers.containsString("Werkplaatsstraat 12, 1000 Brussel, België")))
                    .andExpect(content().string(Matchers.not(Matchers.containsString("RPM Bruxelles"))))
                    .andExpect(content().string(Matchers.not(Matchers.containsString("Bruxelles, Belgique"))));
        }

        /**
         * La politique publiée et le registre joint à l'export de l'article 15 sont
         * résolus par le même composant. Vérifier ici une base légale du registre,
         * c'est vérifier que la page n'a pas sa propre rédaction parallèle : laquelle
         * finirait tôt ou tard par contredire l'export.
         */
        @Test
        @DisplayName("la politique de confidentialite rend le registre des traitements")
        void registrePartageAvecLExport() throws Exception {
            mvc.perform(get("/confidentialite").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(
                            Matchers.containsString("article 6.1.b RGPD")))
                    .andExpect(content().string(
                            Matchers.containsString("Mollie B.V.")));
        }

        /**
         * Les lignes de l'accès et de la portabilité de l'export parlent du fichier que la
         * personne tient en main. La page les dit pour un lecteur qui ne l'a pas encore
         * téléchargé, et ne nomme qu'une fois la rubrique où exercer ses droits.
         */
        @Test
        @DisplayName("la politique parle de l'export à télécharger, pas du fichier déjà reçu")
        void droitsDitsPourLaPage() throws Exception {
            mvc.perform(get("/confidentialite").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(Matchers.containsString("archive ZIP")))
                    .andExpect(content().string(Matchers.containsString(
                            "Le téléchargement de vos données et la suppression de votre compte demandent")))
                    .andExpect(content().string(Matchers.not(Matchers.containsString("présent fichier"))))
                    .andExpect(content().string(Matchers.not(
                            Matchers.containsString("ce fichier est structuré"))));
        }

        /**
         * Le délai affiché est celui que la règle applique réellement. Un texte qui
         * annoncerait quatorze jours quand le code en refuse au bout de sept serait
         * une information trompeuse au sens du droit de la consommation. Depuis
         * CGV-2026-04, le nombre est celui de l'annexe 1 du livre VI, écrit dans le texte
         * officiel : ce test le confronte à la constante qui refuse une demande hors délai.
         */
        @Test
        @DisplayName("le delai de retractation affiche est celui de la regle")
        void delaiAlignesSurLaRegle() throws Exception {
            mvc.perform(get("/cgv").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(Matchers.containsString(
                            "expire " + DelaiRetractation.JOURS + " jours après le jour")));
        }

        /**
         * Ce test verrouillait l'inverse : il exigeait la présence de
         * {@code [A COMPLETER}, parce qu'un blanc devait rester VISIBLE tant qu'il
         * n'était pas comble. Les onze clauses étant désormais rédigées, il aurait
         * fallu le supprimer, ce qui aurait laissé le défaut symetrique sans garde :
         * plus rien n'aurait empêché une clause de revenir à l'état de marqueur, ni
         * une section de se vider en silence.
         *
         * <p>Il vérifie donc maintenant ce qui doit être vrai : <b>aucun marqueur
         * résiduel</b> sur aucune des trois pages. Le contrôle porte sur les trois et
         * non sur les seules mentions légales, parce que les blancs y étaient repartis :
         * cinq aux conditions générales, quatre aux mentions, deux à la politique de
         * confidentialité.</p>
         */
        @ParameterizedTest(name = "{0} ne porte plus aucun marqueur")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite"})
        @DisplayName("aucune clause ne reste a l etat de marqueur")
        void plusAucunPlaceholder(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            Matchers.not(
                                    Matchers.containsString("COMPLÉTER"))));
        }

        /**
         * La bannière de brouillon <b>reste</b>, et c'est le point à défendre : elle
         * n'annonce pas qu'il manque du texte, mais qu'aucun juriste n'a relu celui-ci.
         * Compléter les clauses ne valide rien. Un texte complet mais non validé est
         * plus dangereux qu'un texte visiblement inachevé, parce qu'il se lit comme
         * définitif : c'est donc précisément au moment où les blancs disparaissent
         * que cette bannière devient utile, et qu'il faut empêcher qu'on la retire
         * en croyant le travail fini.
         */
        @ParameterizedTest(name = "{0} porte la banniere de brouillon")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite"})
        @DisplayName("la banniere de brouillon survit au remplissage des clauses")
        void banniereBrouillonMaintenue(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(
                            Matchers.containsString("avis-brouillon")));
        }

        /**
         * Mollie est une société NEERLANDAISE ({@code Mollie B.V.}). Le texte de la
         * politique annonçait la Belgique, en contradiction avec le registre des
         * traitements rendu sur la MEME page, et avec celui que l'export RGPD de
         * l'article 15 remet au membre, puisque les deux sont résolus par le même
         * composant. Une politique de confidentialité qui situe mal un sous-traitant
         * informe mal sur le sort des données.
         */
        @Test
        @DisplayName("le pays de Mollie concorde avec le registre des traitements")
        void mollieSitueeAuxPaysBas() throws Exception {
            // Sans hébergeur configuré, le paragraphe des transferts dit la version de
            // développement : le pays se lit dans le registre. Le texte des transferts d'un
            // déploiement est éprouvé par MentionsLegalesHebergeurIT.
            String page = mvc.perform(get("/confidentialite").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String ligne = page.substring(page.indexOf("Mollie B.V."));
            assertThat(ligne.substring(0, ligne.indexOf("</tr>"))).contains("Pays-Bas").doesNotContain("Belgique");
        }
    }

    /**
     * Versionnage des documents (F24). Ces cas sont des tests d'intégration pour la même
     * raison que les précédents : ce qui doit être prouvé, ce n'est pas qu'une route
     * existe, c'est qu'un texte gelé est réellement rendu au bout.
     */
    @Nested
    @DisplayName("Texte archive d une version (F24)")
    class Archive {

        @Test
        @DisplayName("les CGV annoncent la version en vigueur et menent a son texte archive")
        void mentionDeVersion() throws Exception {
            // CGV-2026-06 depuis V1005. La page publique annonce la version DU JOUR : c'est
            // ce numéro que portera la preuve d'acceptation du lecteur, pas celui de la
            // rédaction précédente.
            mvc.perform(get("/cgv").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            Matchers.containsString("CGV-2026-06")))
                    .andExpect(content().string(
                            Matchers.containsString("/documents/cgv/CGV-2026-06")))
                    .andExpect(content().string(
                            Matchers.containsString("conservées sept ans")))
                    .andExpect(content().string(
                            Matchers.containsString("le récapitulatif affiche le nouveau prix")));
        }

        @Test
        @DisplayName("la version remplacee reste servie a son adresse, dans sa redaction d origine")
        void versionRemplaceeToujoursServie() throws Exception {
            // Publier une nouvelle version ne doit pas rendre 404 l'adresse citée par les
            // preuves antérieures : c'est la seule façon, pour un membre, de montrer ce
            // qu'il a réellement accepté.
            mvc.perform(get("/documents/cgv/CGV-2026-01").with(anonymous())
                            .header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            Matchers.containsString("conservées sept ans")));
        }

        /**
         * Publique et non réservée au titulaire : à la différence d'une facture, un
         * document contractuel général n'est le secret de personne, et exiger une
         * connexion pour relire les conditions qu'on a acceptées serait une entrave
         * sans motif.
         */
        @Test
        @DisplayName("le texte gele est servi a l anonyme, avec une clause reellement presente")
        void texteGeleServi() throws Exception {
            mvc.perform(get("/documents/cgv/CGV-2026-01").with(anonymous())
                            .header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            // Texte archivé de CGV-2026-01, publié avant la règle typographique.
                            Matchers.containsString("Article 9 \u2014 Facture")))
                    // Le délai substitué prouve que le gel est passé par MessageFormat et
                    // non par une recopie du fichier brut, où il resterait « {0} ».
                    .andExpect(content().string(
                            Matchers.containsString("délai de 14 jours")));
        }

        @Test
        @DisplayName("le texte archivé nomme sa langue, écrite dans cette langue, et non son code")
        void langueDuTexteArchiveParSonNom() throws Exception {
            mvc.perform(get("/documents/cgv/CGV-2026-05").with(anonymous()).header("Accept-Language", "nl"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(Matchers.containsString("<dd lang=\"nl\">Nederlands</dd>")))
                    .andExpect(content().string(Matchers.not(Matchers.containsString("<dd>nl</dd>"))));
        }

        @Test
        @DisplayName("l archive des CGV porte l identite du garage sous l article 1, pas celle des cookies")
        void identiteSousLArticle1() throws Exception {
            // L'article 1 renvoie au garage « identifié ci-dessous » : sans l'identité, le
            // texte archivé désignerait un vendeur que la page ne nomme pas.
            String page = mvc.perform(get("/documents/cgv/CGV-2026-04").with(anonymous())
                            .header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            int article1 = page.indexOf("Le vendeur est le garage identifié ci-dessous");
            int identite = page.indexOf("class=\"identite-garage\"");
            int article2 = page.indexOf("Article 2. Champ d");
            assertThat(article1).isPositive();
            assertThat(identite).isGreaterThan(article1);
            assertThat(article2).isGreaterThan(identite);
            // VI.45, § 1er, 2° : le nom commercial est nommé avec l'identité.
            assertThat(page.substring(identite, article2))
                    .contains("<dt>Nom commercial</dt>")
                    .contains("<dd>Bielle Bleue</dd>");

            mvc.perform(get("/documents/cookies/COOKIES-2026-02").with(anonymous())
                            .header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(Matchers.not(
                            Matchers.containsString("identite-garage"))));
        }

        @Test
        @DisplayName("la renonciation VI.53 est archivee elle aussi, pas seulement les CGV")
        void renonciationArchivee() throws Exception {
            mvc.perform(get("/documents/renonciation/VI53-2026-01").with(anonymous())
                            .header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            Matchers.containsString("perdre mon droit de rétractation")));
        }

        @ParameterizedTest(name = "{0} repond 404")
        @ValueSource(strings = {"/documents/cgv/CGV-1999-99", "/documents/inconnu/CGV-2026-01"})
        @DisplayName("un document ou une version inconnus remontent en 404, jamais en texte approchant")
        void inconnus(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isNotFound());
        }
    }
}
