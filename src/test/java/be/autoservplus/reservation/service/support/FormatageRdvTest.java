package be.autoservplus.reservation.service.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import org.springframework.context.i18n.LocaleContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sorties de {@link FormatageRdv}. Les formats sont partagés entre l'UI membre, l'UI
 * admin et le courriel : un changement ici propage partout, donc figer les
 * chaînes attendues sert de garde-fou.
 */
@DisplayName("FormatageRdv")
class FormatageRdvTest {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");
    private static final Instant DIMANCHE_10H =
            LocalDate.of(2026, 9, 13).atTime(10, 0).atZone(BRUXELLES).toInstant();

    @Nested
    @DisplayName("jour et heure")
    class DateEtHeure {

        @Test
        @DisplayName("jour lisible en francais avec le fuseau applique")
        void jourLisible() {
            assertThat(FormatageRdv.jourLisible(DIMANCHE_10H, BRUXELLES))
                    .isEqualTo("dimanche 13 septembre 2026");
        }

        @Test
        @DisplayName("heure au format HH:mm")
        void heureLisible() {
            assertThat(FormatageRdv.heureLisible(DIMANCHE_10H, BRUXELLES))
                    .isEqualTo("10:00");
        }

        @Test
        @DisplayName("le fuseau argument change le jour rendu")
        void fuseauInfluenceLeJour() {
            // 2026-09-13 00:30 Bruxelles = 2026-09-12 22:30 UTC : selon le fuseau
            // choisi, le jour lisible peut basculer d'une date à l'autre.
            Instant t = LocalDate.of(2026, 9, 13).atTime(0, 30).atZone(BRUXELLES).toInstant();
            assertThat(FormatageRdv.jourLisible(t, BRUXELLES)).isEqualTo("dimanche 13 septembre 2026");
            assertThat(FormatageRdv.jourLisible(t, ZoneId.of("UTC"))).isEqualTo("samedi 12 septembre 2026");
        }
    }

    @Nested
    @DisplayName("euros")
    class Euros {

        // NumberFormat belge insère un espace INSÉCABLE (U+00A0) entre le montant
        // et le symbole €. On l'écrit explicitement dans l'attendu pour éviter
        // qu'une lecture visuelle laisse croire à un espace ordinaire.
        private static final char NBSP = '\u00A0';

        @Test
        @DisplayName("format belge avec virgule et symbole €")
        void formatBelge() {
            assertThat(FormatageRdv.euros(new BigDecimal("49.00")))
                    .isEqualTo("49,00" + NBSP + "€");
        }

        @Test
        @DisplayName("zero et arrondi a deux decimales")
        void variations() {
            assertThat(FormatageRdv.euros(new BigDecimal("0.00")))
                    .isEqualTo("0,00" + NBSP + "€");
            assertThat(FormatageRdv.euros(new BigDecimal("9.5")))
                    .isEqualTo("9,50" + NBSP + "€");
        }

        @Test
        @DisplayName("dans la langue de l'écran, comme les prix du catalogue")
        void selonLaLangue() {
            BigDecimal montant = new BigDecimal("1234.5");
            assertThat(FormatageRdv.euros(montant, Locale.ENGLISH)).isEqualTo("1,234.50" + NBSP + "€");
            assertThat(FormatageRdv.euros(montant, Locale.forLanguageTag("nl"))).isEqualTo("1.234,50" + NBSP + "€");
            assertThat(FormatageRdv.euros(new BigDecimal("49"), Locale.FRENCH)).isEqualTo("49,00" + NBSP + "€");
        }

        @Test
        @DisplayName("à l'écran, la langue vient du contexte de la requête")
        void langueDeLaRequete() {
            try {
                LocaleContextHolder.setLocale(Locale.ENGLISH);
                assertThat(FormatageRdv.eurosEcran(new BigDecimal("49"))).isEqualTo("49.00" + NBSP + "€");
                LocaleContextHolder.setLocale(Locale.FRENCH);
                assertThat(FormatageRdv.eurosEcran(new BigDecimal("49"))).isEqualTo("49,00" + NBSP + "€");
            } finally {
                // Le contexte est remis à vide, et non à sa valeur lue : la lire l'aurait
                // déjà remplacée par la langue de la machine.
                LocaleContextHolder.resetLocaleContext();
            }
        }

        /**
         * Les tests de service appellent les vues sans requête. La CI tourne sur une
         * machine en anglais : cinq d'entre eux y recevaient « 80.21 € » là où le poste
         * de développement, en français, rendait « 80,21 € ».
         */
        @Test
        @DisplayName("sans contexte de requête, le français du site, quelle que soit la langue de la machine")
        void sansRequeteLeFrancaisDuSite() {
            Locale machine = Locale.getDefault();
            try {
                Locale.setDefault(Locale.US);
                LocaleContextHolder.resetLocaleContext();
                assertThat(FormatageRdv.eurosEcran(new BigDecimal("80.21"))).isEqualTo("80,21" + NBSP + "€");
            } finally {
                Locale.setDefault(machine);
                LocaleContextHolder.resetLocaleContext();
            }
        }

        @Test
        @DisplayName("taux de TVA sans décimales nulles, signe après une espace insécable")
        void pourcentage() {
            assertThat(FormatageRdv.pourcentage(new BigDecimal("21.00"))).isEqualTo("21" + NBSP + "%");
            assertThat(FormatageRdv.pourcentage(new BigDecimal("6.00"))).isEqualTo("6" + NBSP + "%");
            assertThat(FormatageRdv.pourcentage(new BigDecimal("20.00"))).isEqualTo("20" + NBSP + "%");
        }
    }
}
