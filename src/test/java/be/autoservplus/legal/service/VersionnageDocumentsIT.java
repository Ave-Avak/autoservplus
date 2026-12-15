package be.autoservplus.legal.service;

import be.autoservplus.identite.domain.Langue;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.repository.VersionDocumentRepository;
import be.autoservplus.legal.service.dto.TexteArchiveVue;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Résolution des versions de documents sur la base réellement migrée (F24).
 */
@SpringBootTest
@DisplayName("Versionnage des documents (integration)")
class VersionnageDocumentsIT extends SocleIntegration {

    @Autowired private VersionsDocumentsService versionsDocuments;
    @Autowired private VersionDocumentRepository versions;
    @Autowired private JdbcTemplate jdbc;

    @Nested
    @DisplayName("Amorcage V33")
    class Amorcage {

        @Test
        @DisplayName("gele les trois documents consentis dans les trois langues, versions remplacees comprises")
        void troisLanguesParVersion() {
            // Une version = un jeu de trois textes publiés ensemble. Le compte total croît
            // donc de trois à chaque publication, et non de un : V33 amorce trois documents,
            // V35 publie une seconde version des CGV, V43 une nouvelle version des trois,
            // V53 une quatrième version des CGV, V84_1 une troisième version des cookies,
            // V1004 une cinquième version des CGV, V1005 une sixième.
            assertThat(versions.count())
                    .isEqualTo((2L * TypeDocumentVersionne.values().length + 5)
                            * Langue.values().length);

            for (TypeDocumentVersionne type : TypeDocumentVersionne.values()) {
                String courante = versionsDocuments.versionCourante(type);
                assertThat(versions.findByTypeDocumentAndVersionOrderByLangue(type, courante))
                        .as("Version en vigueur de %s incomplete : un membre pourrait se voir "
                                + "opposer un texte dans une langue qu il n a pas lue", type)
                        .hasSize(Langue.values().length);
            }
        }

        @Test
        @DisplayName("n ouvre le CHECK qu aux documents pour lesquels une preuve est reellement ecrite")
        void checkFermeSurLesTroisTypes() {
            // POLITIQUE_CONFIDENTIALITE et NEWSLETTER existent au CHECK de consentement
            // sans qu'aucune ligne ne soit jamais écrite pour eux : leur versionner un
            // texte créerait une version qu'aucune preuve ne résout, et laisserait croire
            // l'inverse. Le refus vient de la base, pas d'une convention de code.
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO version_document
                        (type_document, version, langue, date_effet, contenu, empreinte)
                    VALUES ('POLITIQUE_CONFIDENTIALITE', 'CONF-2026-01', 'fr', now(), 'x', repeat('a', 64))
                    """))
                    .hasMessageContaining("ck_version_document_type");
        }

        @Test
        @DisplayName("refuse deux fois la meme version d un document dans une meme langue")
        void unicite() {
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO version_document
                        (type_document, version, langue, date_effet, contenu, empreinte)
                    VALUES ('CGV', 'CGV-2026-01', 'fr', now(), 'doublon', repeat('b', 64))
                    """))
                    .hasMessageContaining("uq_version_document");
        }
    }

    @Nested
    @DisplayName("Version en vigueur")
    class EnVigueur {

        @Test
        @DisplayName("resout la version en vigueur, y compris apres une publication")
        void continuite() {
            // CGV a changé de version avec V35 (article 9, conservation portée à dix ans),
            // puis les trois documents avec V43 (typographie), puis CGV avec V53 (annexe 1
            // du livre VI, confirmation du contrat), puis les cookies avec V84_1 (introduction
            // du bandeau raccourcie), puis CGV avec V1004 (paiement, créneau retenu, annulation
            // par le garage, conservation ramenée à sept ans), puis CGV avec V1005 (prix repris
            // du catalogue au récapitulatif).
            assertThat(versionsDocuments.versionCourante(TypeDocumentVersionne.CGV))
                    .isEqualTo("CGV-2026-06");
            assertThat(versionsDocuments.versionCourante(TypeDocumentVersionne.COOKIES))
                    .isEqualTo("COOKIES-2026-03");
            assertThat(versionsDocuments.versionCourante(TypeDocumentVersionne.RENONCIATION_RETRACTATION))
                    .isEqualTo("VI53-2026-02");
        }

        @Test
        @DisplayName("une version retiree du jeu resolvable n est plus servie comme courante")
        void versionRetireeNonResolue() {
            // actif = false ne supprime pas : la ligne reste consultable à l'archive. Ce qui
            // doit cesser, c'est qu'elle soit proposée comme le texte du jour.
            assertThat(versionsDocuments.versionCourante(TypeDocumentVersionne.CGV))
                    .isNotEqualTo("CGV-2026-01");
            assertThat(versionsDocuments.archive(TypeDocumentVersionne.CGV, "CGV-2026-01",
                            Locale.FRENCH))
                    .as("La version remplacee doit rester consultable : des preuves la designent")
                    .isPresent();
        }

        /**
         * Le point que F24 devait rendre vrai : une preuve de consentement ne désigne plus
         * un numéro en l'air. On confronte ici l'ENSEMBLE des valeurs distinctes
         * réellement présentes en base (celles du seed comme celles écrites par les
         * parcours) à la table des versions.
         */
        @Test
        @Transactional
        @DisplayName("toute version_acceptee presente en base resout vers un texte archive")
        void toutesLesPreuvesResolvent() {
            jdbc.update("""
                    INSERT INTO consentement
                        (utilisateur_id, type_document, version_acceptee, accorde, date_consentement)
                    SELECT u.id, 'CGV', 'CGV-2026-01', TRUE, now()
                    FROM utilisateur u WHERE u.email = 'admin@autoservplus.be'
                    """);

            List<String> orphelines = jdbc.queryForList("""
                    SELECT DISTINCT c.version_acceptee
                    FROM consentement c
                    WHERE NOT EXISTS (SELECT 1 FROM version_document v
                                      WHERE v.version = c.version_acceptee)
                    ORDER BY 1
                    """, String.class);

            assertThat(orphelines)
                    .as("Ces versions acceptees ne designent aucun texte archive : la preuve "
                            + "dirait QU ON a accepte, jamais QUOI")
                    .isEmpty();
        }

        @Test
        @Transactional
        @DisplayName("une version datee dans le futur n est pas encore en vigueur")
        void publicationAnticipee() {
            // Publier à l'avance est la pratique attendue quand un changement de conditions
            // doit être annoncé avant de s'appliquer. Sans le filtre sur date_effet, la
            // nouvelle version prendrait effet à l'instant de son insertion, et des
            // membres accepteraient un texte annoncé comme pas encore applicable.
            for (Langue langue : Langue.values()) {
                jdbc.update("""
                        INSERT INTO version_document
                            (type_document, version, langue, date_effet, contenu, empreinte)
                        VALUES ('CGV', 'CGV-2027-01', ?, now() + interval '30 days', 'futur',
                                repeat('c', 64))
                        """, langue.name());
            }

            assertThat(versionsDocuments.versionCourante(TypeDocumentVersionne.CGV))
                    .as("La version annoncee pour dans trente jours ne s applique pas aujourd hui")
                    .isEqualTo("CGV-2026-06");
        }
    }

    @Nested
    @DisplayName("Consultation du texte archive")
    class Archive {

        @Test
        @DisplayName("sert la langue demandee")
        void langueDemandee() {
            TexteArchiveVue vue = versionsDocuments
                    .archive(TypeDocumentVersionne.CGV, "CGV-2026-01", Locale.forLanguageTag("nl"))
                    .orElseThrow();

            assertThat(vue.langue()).isEqualTo("nl");
            assertThat(vue.languesDisponibles()).containsExactlyInAnyOrder("fr", "nl", "en");
            assertThat(vue.contenu()).isNotBlank();
        }

        @Test
        @DisplayName("retombe sur le francais pour une langue non servie, sans pretendre l avoir servie")
        void langueNonServie() {
            TexteArchiveVue vue = versionsDocuments
                    .archive(TypeDocumentVersionne.CGV, "CGV-2026-01", Locale.GERMAN)
                    .orElseThrow();

            assertThat(vue.langue())
                    .as("Le lecteur doit savoir quelle langue il lit reellement")
                    .isEqualTo("fr");
        }

        @Test
        @DisplayName("sert encore le texte d origine d une version remplacee")
        void versionRemplacee() {
            // Le point que V35 met à l'épreuve : après publication de CGV-2026-02, la preuve
            // d'un membre qui a accepté 2026-01 doit toujours pouvoir montrer CE qu'il a
            // accepté, donc l'ancienne rédaction, celle qui annonçait sept ans.
            TexteArchiveVue vue = versionsDocuments
                    .archive(TypeDocumentVersionne.CGV, "CGV-2026-01", Locale.FRENCH)
                    .orElseThrow();

            assertThat(vue.contenu()).contains("conservées sept ans");
            assertThat(vue.actif())
                    .as("Elle est archivee, donc plus en vigueur, et le lecteur doit le savoir")
                    .isFalse();

            TexteArchiveVue precedente = versionsDocuments
                    .archive(TypeDocumentVersionne.CGV, "CGV-2026-04", Locale.FRENCH)
                    .orElseThrow();
            assertThat(precedente.contenu()).contains("conservées dix ans");
            assertThat(precedente.actif()).isFalse();

            TexteArchiveVue prixFiges = versionsDocuments
                    .archive(TypeDocumentVersionne.CGV, "CGV-2026-05", Locale.FRENCH)
                    .orElseThrow();
            assertThat(prixFiges.contenu()).contains("figés au moment où il est ajouté au panier");
            assertThat(prixFiges.actif()).isFalse();

            TexteArchiveVue courante = versionsDocuments
                    .archive(TypeDocumentVersionne.CGV, "CGV-2026-06", Locale.FRENCH)
                    .orElseThrow();
            assertThat(courante.contenu())
                    .contains("conservées sept ans à compter du 1er janvier de l'année qui suit leur date")
                    .contains("ceux du catalogue au moment où la commande est validée")
                    .doesNotContain("dix ans")
                    .doesNotContain("figés au moment où il est ajouté au panier");
            assertThat(courante.actif()).isTrue();
        }

        @Test
        @DisplayName("une version inconnue reste vide plutot que de rendre un texte approchant")
        void versionInconnue() {
            assertThat(versionsDocuments.archive(TypeDocumentVersionne.CGV, "CGV-1999-99", Locale.FRENCH))
                    .isEmpty();
        }
    }
}
