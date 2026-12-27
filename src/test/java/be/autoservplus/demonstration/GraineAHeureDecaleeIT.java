package be.autoservplus.demonstration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le jeu de démonstration joué à six heures de la semaine et à deux jours de janvier, sous une
 * horloge de base décalée.
 *
 * <p>La graine date ses lignes par rapport à {@code now()} au moment où elle est jouée : le
 * dernier moment d'ouverture du garage, le rendez-vous pris dans la journée, la commande payée
 * pendant une fermeture. Joué seulement à l'heure du build, le test ne dit rien d'une bascule
 * faite à une autre heure. Les six heures de la semaine encadrent la fermeture du samedi à
 * 13:00, là où le calcul du dernier moment d'ouverture change de branche, et comprennent
 * l'heure prévue de la bascule du jury, le samedi à 10:00. Le 1er et le 15 janvier, les
 * prochains à venir, placent le jour de la base juste après un changement d'année : quinze
 * mois d'historique y touchent trois années, dont une sans aucun document de certains types,
 * donc sans leur compteur.</p>
 *
 * <p>Un conteneur partage l'horloge du noyau de l'hôte, et ni une fonction SQL ni un fuseau
 * ne déplacent {@code now()}, {@code current_timestamp} et les valeurs par défaut des
 * colonnes. libfaketime (https://github.com/wolfcw/libfaketime), chargé par
 * {@code LD_PRELOAD} dans PostgreSQL, intercepte {@code gettimeofday}, d'où PostgreSQL tire
 * toutes ses heures. Le décalage est relatif et l'horloge continue d'avancer.
 * {@code FAKETIME_DISABLE_SHM} est nécessaire : avec la mémoire partagée de libfaketime, le
 * script d'entrée de l'image reste bloqué au passage de root à l'utilisateur postgres.</p>
 *
 * <p>Flyway est appelé directement, avec les réglages du profil {@code demo} : les deux
 * dossiers, migrations hors ordre permises. Les règles lues sont celles de
 * {@link ReglesDeLaGraine}, en SQL et sur l'heure de la base. Les pages restent vérifiées
 * par {@code GraineDemonstrationIT}, à l'heure du build.</p>
 */
@DisplayName("Graine de démonstration jouée à huit moments, horloge de base décalée (intégration)")
class GraineAHeureDecaleeIT {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");

    /** Image construite une fois, gardée par Docker d'un build à l'autre. */
    private static final DockerImageName POSTGRES_DECALE = imageDecalee();

    static Stream<String> instants() {
        return Stream.of("samedi 10:00", "samedi 12:55", "samedi 13:05", "samedi 14:00", "dimanche 11:00",
                "lundi 08:30", "1er janvier 10:00", "15 janvier 10:00");
    }

    @ParameterizedTest(name = "bascule le {0} (Bruxelles)")
    @MethodSource("instants")
    void graineJoueeA(String instant) {
        // Le rapport de Failsafe nomme le cas par son rang : le message d'échec porte l'instant.
        try {
            jouerEtVerifier(instant);
        } catch (AssertionError | RuntimeException | IOException e) {
            throw new AssertionError("Bascule le " + instant + " (Bruxelles) : " + e.getMessage(), e);
        }
    }

    private void jouerEtVerifier(String instant) throws IOException {
        ZonedDateTime maintenant = ZonedDateTime.now(BRUXELLES);
        ZonedDateTime vise = prochain(instant, maintenant);
        long decalage = Duration.between(maintenant, vise).toSeconds();

        try (PostgreSQLContainer<?> base = new PostgreSQLContainer<>(POSTGRES_DECALE)
                .withEnv("LD_PRELOAD", "/usr/local/lib/libfaketime.so.1")
                .withEnv("FAKETIME", "+" + decalage + "s")
                .withEnv("FAKETIME_DISABLE_SHM", "1")
                .withEnv("FAKETIME_DONT_FAKE_MONOTONIC", "1")
                .withEnv("DONT_FAKE_MONOTONIC", "1")
                .withCommand("postgres", "-c", "fsync=off")) {
            base.start();
            JdbcTemplate jdbc = new JdbcTemplate(
                    new DriverManagerDataSource(base.getJdbcUrl(), base.getUsername(), base.getPassword()));

            ZonedDateTime heureDeLaBase = jdbc.queryForObject("SELECT now()", Timestamp.class)
                    .toInstant().atZone(BRUXELLES);
            assertThat(Duration.between(vise, heureDeLaBase).abs())
                    .as("heure de la base, visée %s", vise).isLessThan(Duration.ofMinutes(2));

            Flyway.configure()
                    .dataSource(base.getJdbcUrl(), base.getUsername(), base.getPassword())
                    .locations("classpath:db/migration", "classpath:db/demo")
                    .outOfOrder(true)
                    .load()
                    .migrate();

            ReglesDeLaGraine regles = new ReglesDeLaGraine(jdbc);
            regles.toutesLesMigrationsSontAppliquees();
            regles.lignesParTable();
            regles.numerosDansLOrdreDesDates();
            regles.compteursSurLesDocuments();
            regles.heuresDesGestes();
            regles.aucunHorodatageDansLeFutur();
            regles.auditEtCreneauPerdu();
            regles.activiteJusquAuDeploiement();
            regles.notificationsAvecLeurObjet();
            regles.rendezVousPassesDansLePasse();
            regles.comptesEnVolume();
        }
    }

    /**
     * PostgreSQL 16 de l'image Debian officielle, plus le paquet libfaketime de la distribution.
     * L'image Alpine des autres tests d'intégration n'est pas reprise : libfaketime y est moins
     * éprouvé, et l'essai du 6 décembre 2026 a été fait sur celle-ci.
     */
    private static DockerImageName imageDecalee() {
        String nom = new ImageFromDockerfile("autoservplus/postgres-faketime:16", false)
                .withDockerfileFromBuilder(image -> image
                        .from("postgres:16")
                        .run("apt-get update && apt-get install -y --no-install-recommends libfaketime"
                                + " && rm -rf /var/lib/apt/lists/*"
                                + " && ln -s /usr/lib/$(uname -m)-linux-gnu/faketime/libfaketime.so.1"
                                + " /usr/local/lib/libfaketime.so.1")
                        .build())
                .get();
        return DockerImageName.parse(nom).asCompatibleSubstituteFor("postgres");
    }

    /**
     * Prochain jour et heure nommés, à Bruxelles, strictement après {@code maintenant} : un jour
     * de la semaine (« samedi 10:00 ») ou un jour de janvier (« 15 janvier 10:00 »), pris l'année
     * suivante une fois passé, pour que le décalage de l'horloge reste positif.
     */
    private static ZonedDateTime prochain(String instant, ZonedDateTime maintenant) {
        String[] parties = instant.split(" ");
        if (parties.length == 3 && parties[1].equals("janvier")) {
            int quantieme = Integer.parseInt(parties[0].replace("er", ""));
            ZonedDateTime vise = maintenant.withMonth(1).withDayOfMonth(quantieme)
                    .with(LocalTime.parse(parties[2]));
            return vise.isAfter(maintenant) ? vise : vise.plusYears(1);
        }
        DayOfWeek jour = switch (parties[0]) {
            case "lundi" -> DayOfWeek.MONDAY;
            case "samedi" -> DayOfWeek.SATURDAY;
            case "dimanche" -> DayOfWeek.SUNDAY;
            default -> throw new IllegalArgumentException(instant);
        };
        ZonedDateTime vise = maintenant.with(TemporalAdjusters.nextOrSame(jour))
                .with(LocalTime.parse(parties[1]));
        return vise.isAfter(maintenant) ? vise : vise.plusWeeks(1);
    }
}
