package be.autoservplus.catalogue.repository;

import be.autoservplus.reservation.repository.PosteAtelierRepository;
import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Chaque suppression définitive du back-office (RM-29) est autorisée par un décompte des lignes
 * qui référencent l'objet. Une clé étrangère ajoutée par une migration sans sa sous-requête
 * laisse proposer une suppression que la base refuse ensuite (RESTRICT), ou qui emporte des
 * lignes en silence (CASCADE, SET NULL). C'est ce qui est arrivé au véhicule (C1) et au poste
 * avec la retenue de créneau de V993.
 *
 * <p>La liste des clés vient de {@code pg_constraint}, pas d'une copie. Une clé non comptée
 * n'est admise que si elle est déclarée ici comme suivant l'objet, et seulement en
 * {@code ON DELETE CASCADE} : une ligne qui n'a pas de sens sans lui, comme une photo ou une
 * indisponibilité.</p>
 */
@SpringBootTest
@DisplayName("Décomptes des suppressions définitives contre les clés étrangères du schéma (intégration)")
class DecomptesDesSuppressionsDefinitivesIT extends SocleIntegration {

    @Autowired private JdbcTemplate jdbc;

    static Stream<Arguments> decomptes() {
        return Stream.of(
                Arguments.of("service", PrestationRepository.class, "nombreReferencesHistoriques",
                        Set.of("photo.service_id", "composition_prestation.service_id")),
                Arguments.of("piece", PieceRepository.class, "nombreReferencesHistoriques",
                        Set.of("photo.piece_id")),
                Arguments.of("categorie", CategorieRepository.class, "occupation",
                        Set.of("photo.categorie_id")),
                Arguments.of("poste_atelier", PosteAtelierRepository.class, "nombreReferences",
                        Set.of("indisponibilite.poste_id")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("decomptes")
    @DisplayName("toute clé étrangère vers la table est comptée, ou suit l'objet en CASCADE")
    void decompteCouvreLesClesEtrangeres(String table, Class<?> depot, String methode,
                                         Set<String> suiventLObjet) throws NoSuchMethodException {
        String requete = depot.getMethod(methode, Long.class).getAnnotation(Query.class).value()
                .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        Map<String, String> cles = clesVers(table);

        assertThat(cles).as("clés étrangères vers " + table + " lues dans pg_constraint").isNotEmpty();
        assertThat(cles.keySet()).as("clés déclarées comme suivant l'objet").containsAll(suiventLObjet);
        cles.forEach((cle, regle) -> {
            if (suiventLObjet.contains(cle)) {
                assertThat(regle).as(cle + " suit l'objet : ON DELETE CASCADE attendu").isEqualTo("c");
            } else {
                assertThat(compte(requete, cle)).as("sous-requête de " + depot.getSimpleName() + "." + methode
                        + " pour " + cle + " (ON DELETE " + regle + ")").isTrue();
            }
        });
    }

    @Test
    @DisplayName("aucune clé étrangère ne pointe une photo : sa suppression n'a rien à compter")
    void photoSansReference() {
        assertThat(clesVers("photo")).isEmpty();
    }

    /** Clés étrangères vers la table, « table.colonne », avec leur règle ON DELETE de pg_constraint. */
    private Map<String, String> clesVers(String table) {
        List<Map<String, Object>> lignes = jdbc.queryForList("""
                SELECT c.conrelid::regclass::text || '.' || a.attname AS cle, c.confdeltype::text AS regle
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
                WHERE c.contype = 'f' AND c.confrelid = to_regclass(?)
                ORDER BY 1""", table);
        return lignes.stream().collect(Collectors.toMap(
                ligne -> (String) ligne.get("cle"), ligne -> (String) ligne.get("regle")));
    }

    /** La requête lit-elle la table par cette colonne, avec ou sans alias ? */
    private static boolean compte(String requete, String cle) {
        String[] tableEtColonne = cle.split("\\.");
        return Pattern.compile("from " + tableEtColonne[0] + "( \\w+)? where (\\w+\\.)?" + tableEtColonne[1] + " = ")
                .matcher(requete).find();
    }
}
