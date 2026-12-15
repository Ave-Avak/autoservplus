package be.autoservplus.reservation.service.support;

import be.autoservplus.i18n.LanguesSupportees;
import org.springframework.context.i18n.LocaleContext;
import org.springframework.context.i18n.LocaleContextHolder;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Formatage d'affichage des rendez-vous, partagé entre les couches UI et courriel.
 *
 * <p>Centralise les règles de présentation (fuseau appliqué par l'appelant, locale
 * belge pour les montants, français pour les jours) : ainsi l'écran admin, l'écran
 * membre et le courriel produisent la même chaîne pour la même donnée, sans risque
 * de divergence subtile.</p>
 */
public final class FormatageRdv {

    // DateTimeFormatter est immuable et thread-safe, contrairement à NumberFormat.
    private static final DateTimeFormatter FORMAT_JOUR =
            DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);
    private static final DateTimeFormatter FORMAT_HEURE = DateTimeFormatter.ofPattern("HH:mm");

    private FormatageRdv() {
        // utilitaire non instanciable
    }

    public static String jourLisible(Instant instant, ZoneId zone) {
        return FORMAT_JOUR.format(instant.atZone(zone));
    }

    public static String heureLisible(Instant instant, ZoneId zone) {
        return FORMAT_HEURE.format(instant.atZone(zone));
    }

    /**
     * Montant au format belge francophone (« 49,00 € »), pour ce qui ne dépend pas de la
     * langue d'un écran : courriels, export comptable. Une nouvelle instance de
     * {@link NumberFormat} est créée à chaque appel : le type n'est pas thread-safe, et
     * le partager en constante introduirait un défaut latent en concurrence.
     */
    public static String euros(BigDecimal montant) {
        return NumberFormat.getCurrencyInstance(Locale.forLanguageTag("fr-BE")).format(montant);
    }

    /**
     * Montant dans la langue donnée, deux décimales et le symbole après une espace
     * insécable, comme les prix du catalogue : « 49,00 € » en français et en néerlandais,
     * « 49.00 € » en anglais.
     */
    public static String euros(BigDecimal montant, Locale langue) {
        NumberFormat format = NumberFormat.getNumberInstance(langue);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return format.format(montant) + "\u00A0€";
    }

    /**
     * Montant dans la langue de l'écran qui se rend, lue dans le contexte de la requête.
     * Réservé aux vues construites pendant la requête : un courriel part dans la langue
     * de son destinataire, et non dans celle de l'écran qui l'a déclenché.
     *
     * <p>Sans contexte de requête, la langue est celle du site par défaut, le français.
     * {@code LocaleContextHolder.getLocale()} retomberait sur la langue de la machine :
     * le même montant sortait « 80,21 € » sur un poste en français et « 80.21 € » sur
     * un serveur en anglais.</p>
     */
    public static String eurosEcran(BigDecimal montant) {
        LocaleContext contexte = LocaleContextHolder.getLocaleContext();
        Locale langue = contexte == null ? null : contexte.getLocale();
        return euros(montant, langue == null ? LanguesSupportees.DEFAUT : langue);
    }

    /**
     * Taux de TVA sans ses décimales nulles, le signe après une espace insécable : 21.00
     * s'affiche « 21 % ». Les taux belges admis (6, 12 et 21) sont entiers, aucun
     * séparateur décimal ne dépend donc de la langue.
     */
    public static String pourcentage(BigDecimal taux) {
        return taux.stripTrailingZeros().toPlainString() + "\u00A0%";
    }
}
