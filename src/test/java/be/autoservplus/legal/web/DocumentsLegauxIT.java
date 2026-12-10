package be.autoservplus.legal.web;

import be.autoservplus.support.SocleIntegration;
import be.autoservplus.vente.domain.DelaiRetractation;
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
 * Documents legaux publics servis et rendus reellement.
 *
 * <p>Le defaut corrige etait exactement celui-la : les trois adresses etaient
 * ouvertes dans la configuration de securite et citees par treize liens de
 * gabarits, sans controleur derriere. Un test qui se contenterait de verifier la
 * configuration serait donc <b>reste vert</b> tout le temps ou les pages
 * repondaient 404. C est le rendu complet qui fait foi ici, et c est pourquoi ces
 * cas sont des tests d integration et non des {@code @WebMvcTest} a doublures : ils
 * traversent Thymeleaf, la resolution des messages et la liaison de la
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
         * Anonyme et non simplement « non authentifie » : ces pages doivent etre
         * lisibles AVANT la creation du compte, puisque l inscription et la commande
         * demandent d en accepter le contenu.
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
         * La banniere de brouillon est une exigence de fond, pas une decoration : un
         * document legal provisoire qui ne s annonce pas comme tel sera lu comme
         * definitif. Elle doit donc etre sur les trois pages, sans exception.
         */
        @ParameterizedTest(name = "{0} porte la banniere de brouillon")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite"})
        @DisplayName("chaque page annonce qu elle est un brouillon")
        void brouillonAnnonce(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("Document provisoire")))
                    // Aucune clause ne porte plus de passage entre crochets : le bandeau
                    // n'annonce plus de texte à compléter.
                    .andExpect(content().string(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("entre crochets"))));
        }
    }

    @Nested
    @DisplayName("Contenu assemble depuis les sources reelles")
    class SourcesReelles {

        /**
         * L identite affichee vient de {@code autoservplus.garage.*} : la meme
         * configuration qui imprime l en-tete des factures. Le test s appuie sur les
         * valeurs de demonstration livrees : si quelqu un recopiait une identite en
         * dur dans le gabarit, la surcharge par variable d environnement cesserait
         * d agir sans que rien ne le signale.
         */
        @Test
        @DisplayName("les mentions legales lisent l identite de la configuration")
        void identiteDepuisLaConfiguration() throws Exception {
            mvc.perform(get("/mentions-legales").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("BE0123456789")))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("0123.456.789")));
        }

        @Test
        @DisplayName("les mentions légales portent la forme juridique et la mention RPM d'une société")
        void formeJuridiqueEtRpm() throws Exception {
            mvc.perform(get("/mentions-legales").with(anonymous()).header("Accept-Language", "nl"))
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("Rechtsvorm")))
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("SRL")))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("Rechtspersonenregister")))
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("RPM Bruxelles")));
        }

        /**
         * La politique publiee et le registre joint a l export de l article 15 sont
         * resolus par le meme composant. Verifier ici une base legale du registre,
         * c est verifier que la page n a pas sa propre redaction parallele : laquelle
         * finirait tot ou tard par contredire l export.
         */
        @Test
        @DisplayName("la politique de confidentialite rend le registre des traitements")
        void registrePartageAvecLExport() throws Exception {
            mvc.perform(get("/confidentialite").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("article 6.1.b RGPD")))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("Mollie B.V.")));
        }

        /**
         * Le delai affiche est celui que la regle applique reellement. Un texte qui
         * annoncerait quatorze jours quand le code en refuse au bout de sept serait
         * une information trompeuse au sens du droit de la consommation. Depuis
         * CGV-2026-04, le nombre est celui de l annexe 1 du livre VI, ecrit dans le texte
         * officiel : ce test le confronte a la constante qui refuse une demande hors delai.
         */
        @Test
        @DisplayName("le delai de retractation affiche est celui de la regle")
        void delaiAlignesSurLaRegle() throws Exception {
            mvc.perform(get("/cgv").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(org.hamcrest.Matchers.containsString(
                            "expire " + DelaiRetractation.JOURS + " jours après le jour")));
        }

        /**
         * Ce test verrouillait l inverse : il exigeait la presence de
         * {@code [A COMPLETER}, parce qu un blanc devait rester VISIBLE tant qu il
         * n etait pas comble. Les onze clauses etant desormais redigees, il aurait
         * fallu le supprimer, ce qui aurait laisse le defaut symetrique sans garde :
         * plus rien n aurait empeche une clause de revenir a l etat de marqueur, ni
         * une section de se vider en silence.
         *
         * <p>Il verifie donc maintenant ce qui doit etre vrai : <b>aucun marqueur
         * residuel</b> sur aucune des trois pages. Le controle porte sur les trois et
         * non sur les seules mentions legales, parce que les blancs y etaient repartis :
         * cinq aux conditions generales, quatre aux mentions, deux a la politique de
         * confidentialite.</p>
         */
        @ParameterizedTest(name = "{0} ne porte plus aucun marqueur")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite"})
        @DisplayName("aucune clause ne reste a l etat de marqueur")
        void plusAucunPlaceholder(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            org.hamcrest.Matchers.not(
                                    org.hamcrest.Matchers.containsString("COMPLÉTER"))));
        }

        /**
         * La banniere de brouillon <b>reste</b>, et c est le point a defendre : elle
         * n annonce pas qu il manque du texte, mais qu aucun juriste n a relu celui-ci.
         * Completer les clauses ne valide rien. Un texte complet mais non valide est
         * plus dangereux qu un texte visiblement inacheve, parce qu il se lit comme
         * definitif : c est donc precisement au moment ou les blancs disparaissent
         * que cette banniere devient utile, et qu il faut empecher qu on la retire
         * en croyant le travail fini.
         */
        @ParameterizedTest(name = "{0} porte la banniere de brouillon")
        @ValueSource(strings = {"/cgv", "/mentions-legales", "/confidentialite"})
        @DisplayName("la banniere de brouillon survit au remplissage des clauses")
        void banniereBrouillonMaintenue(String adresse) throws Exception {
            mvc.perform(get(adresse).with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("avis-brouillon")));
        }

        /**
         * Mollie est une societe NEERLANDAISE ({@code Mollie B.V.}). Le texte de la
         * politique annoncait la Belgique, en contradiction avec le registre des
         * traitements rendu sur la MEME page, et avec celui que l export RGPD de
         * l article 15 remet au membre, puisque les deux sont resolus par le meme
         * composant. Une politique de confidentialite qui situe mal un sous-traitant
         * informe mal sur le sort des donnees.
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
     * Versionnage des documents (F24). Ces cas sont des tests d integration pour la meme
     * raison que les precedents : ce qui doit etre prouve, ce n est pas qu une route
     * existe, c est qu un texte gele est reellement rendu au bout.
     */
    @Nested
    @DisplayName("Texte archive d une version (F24)")
    class Archive {

        @Test
        @DisplayName("les CGV annoncent la version en vigueur et menent a son texte archive")
        void mentionDeVersion() throws Exception {
            // CGV-2026-05 depuis V1004. La page publique annonce la version DU JOUR : c est
            // ce numero que portera la preuve d acceptation du lecteur, pas celui de la
            // redaction precedente.
            mvc.perform(get("/cgv").with(anonymous()).header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("CGV-2026-05")))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("/documents/cgv/CGV-2026-05")))
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("conservées sept ans")));
        }

        @Test
        @DisplayName("la version remplacee reste servie a son adresse, dans sa redaction d origine")
        void versionRemplaceeToujoursServie() throws Exception {
            // Publier une nouvelle version ne doit pas rendre 404 l adresse citee par les
            // preuves anterieures : c est la seule facon, pour un membre, de montrer ce
            // qu il a reellement accepte.
            mvc.perform(get("/documents/cgv/CGV-2026-01").with(anonymous())
                            .header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("conservées sept ans")));
        }

        /**
         * Publique et non reservee au titulaire : a la difference d une facture, un
         * document contractuel general n est le secret de personne, et exiger une
         * connexion pour relire les conditions qu on a acceptees serait une entrave
         * sans motif.
         */
        @Test
        @DisplayName("le texte gele est servi a l anonyme, avec une clause reellement presente")
        void texteGeleServi() throws Exception {
            mvc.perform(get("/documents/cgv/CGV-2026-01").with(anonymous())
                            .header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            // Texte archive de CGV-2026-01, publie avant la regle typographique.
                            org.hamcrest.Matchers.containsString("Article 9 \u2014 Facture")))
                    // Le delai substitue prouve que le gel est passe par MessageFormat et
                    // non par une recopie du fichier brut, ou il resterait « {0} ».
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("délai de 14 jours")));
        }

        @Test
        @DisplayName("l archive des CGV porte l identite du garage sous l article 1, pas celle des cookies")
        void identiteSousLArticle1() throws Exception {
            // L article 1 renvoie au garage « identifie ci-dessous » : sans l identite, le
            // texte archive designerait un vendeur que la page ne nomme pas.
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
                    .andExpect(content().string(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("identite-garage"))));
        }

        @Test
        @DisplayName("la renonciation VI.53 est archivee elle aussi, pas seulement les CGV")
        void renonciationArchivee() throws Exception {
            mvc.perform(get("/documents/renonciation/VI53-2026-01").with(anonymous())
                            .header("Accept-Language", "fr"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(
                            org.hamcrest.Matchers.containsString("perdre mon droit de rétractation")));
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
