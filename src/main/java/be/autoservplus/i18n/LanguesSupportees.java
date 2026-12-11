package be.autoservplus.i18n;

import be.autoservplus.identite.domain.Langue;

import org.springframework.context.i18n.LocaleContextHolder;

import java.util.List;
import java.util.Locale;

/**
 * Ensemble ferme des langues de l'interface (F6) : français, néerlandais, anglais.
 *
 * <p>La liste n'est pas redeclaree ici : elle est <b>dérivée de l'énumération
 * {@link Langue}</b>, qui est déjà la source de vérité de la colonne
 * {@code utilisateur.langue} et de la langue des documents PDF. Une quatrième
 * langue s'ajoutera donc à un seul endroit, et il sera impossible qu'on puisse
 * choisir au site une langue que le profil ne sait pas stocker.</p>
 *
 * <p>L'ensemble est fermé, et c'est le point important pour l'accessibilité. Sans
 * cette contrainte, un navigateur annonçant {@code Accept-Language: de} obtiendrait
 * une locale allemande : les messages retomberaient sur le fichier par défaut, donc
 * en français, mais l'attribut {@code lang} du document annoncerait
 * {@code de}. Un lecteur d'écran prononcerait alors du français avec une phonetique
 * allemande : exactement la non-conformité <b>WCAG 3.1.1</b> que F6 corrige, sous
 * une autre forme. Toute locale inconnue est donc ramenée au français.</p>
 */
public final class LanguesSupportees {

    /** Langue de repli, et langue du fichier {@code messages.properties} lui-même. */
    public static final Locale DEFAUT = Locale.forLanguageTag(Langue.fr.name());

    private static final List<Locale> ADMISES =
            List.of(Langue.values()).stream()
                    .map(langue -> Locale.forLanguageTag(langue.name()))
                    .toList();

    private LanguesSupportees() {
        // classe utilitaire
    }

    /** Les trois locales proposées au sélecteur, dans l'ordre de l'énumération. */
    /** Langue d'un compte, pour ce qui lui est adressé hors de sa requête : un courriel. */
    public static Locale duCompte(Langue langue) {
        return langue == null ? DEFAUT : Locale.forLanguageTag(langue.name());
    }

    public static List<Locale> admises() {
        return ADMISES;
    }

    /**
     * Ramène une locale quelconque à l'une des langues admises.
     *
     * <p>La comparaison porte sur la <b>langue seule</b> et non sur la locale
     * complete : {@code nl-BE} et {@code nl-NL} désignent le même fichier de
     * messages, et un visiteur flamand ne doit pas basculer en français pour une
     * question de région.</p>
     *
     * @return la locale admise correspondante, ou {@link #DEFAUT} si aucune ne
     *         correspond
     */
    public static Locale plusProche(Locale demandee) {
        if (demandee == null) {
            return DEFAUT;
        }
        return ADMISES.stream()
                .filter(admise -> admise.getLanguage().equals(demandee.getLanguage()))
                .findFirst()
                .orElse(DEFAUT);
    }

    /**
     * Langue de l'écran en cours : celle de la requête, ramenée aux langues admises. Hors
     * de toute requête, le français du site.
     */
    public static Locale deLEcran() {
        return plusProche(LocaleContextHolder.getLocale());
    }

    /**
     * Langue négociée sur un en-tête {@code Accept-Language} seul, sans session : la
     * première langue admise dans l'ordre de préférence du client, {@code nl-BE} valant
     * {@code nl}. Un en-tête absent, illisible ou sans langue admise donne le français.
     */
    public static Locale negociee(String acceptLanguage) {
        if (acceptLanguage == null || acceptLanguage.isBlank()) {
            return DEFAUT;
        }
        try {
            Locale trouvee = Locale.lookup(Locale.LanguageRange.parse(acceptLanguage), ADMISES);
            return trouvee == null ? DEFAUT : trouvee;
        } catch (IllegalArgumentException e) {
            return DEFAUT;
        }
    }

    /** Vraie si la locale active correspond à la langue donnée. */
    public static boolean estActive(Locale active, Locale candidate) {
        return active != null && candidate != null
                && active.getLanguage().equals(candidate.getLanguage());
    }
}
