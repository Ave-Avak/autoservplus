package be.autoservplus.intervention.service;

import be.autoservplus.reservation.domain.Vehicule;

/**
 * Ce que le garage relève sur le véhicule en clôturant un dossier : le kilométrage affiché
 * au compteur et le numéro de châssis. Une facture de travaux sur un véhicule doit porter
 * les deux (arrêté royal du 30 septembre 2004, art. 1, pris pour l'art. 5 de la loi du
 * 11 juin 2004).
 *
 * <p>Les deux sont facultatifs ici : c'est la clôture qui les exige. Ce record ne garantit
 * que leur forme.</p>
 *
 * @param kilometrage       kilométrage relevé, ou {@code null} s'il n'a pas été saisi
 * @param numeroChassis     numéro de châssis lu sur le véhicule, sans espaces et en majuscules,
 *                          ou {@code null} : le châssis déjà connu du véhicule sert alors
 * @param inferieurConfirme le garage confirme un kilométrage inférieur au relevé précédent
 *                          du véhicule. Sans effet quand le relevé ne recule pas
 */
public record ReleveDeCloture(Integer kilometrage, String numeroChassis, boolean inferieurConfirme,
                              boolean chassisRemplaceConfirme) {

    /** Sept chiffres : aucun compteur de voiture n'en affiche davantage. */
    public static final int KILOMETRAGE_MAXIMAL = 9_999_999;

    /** Longueur de {@code vehicule.numero_chassis}. Un numéro d'identification en compte 17. */
    public static final int LONGUEUR_CHASSIS = 20;

    /**
     * @throws ClotureRefuseeException kilométrage négatif ou démesuré, ou châssis trop long
     */
    public ReleveDeCloture {
        if (kilometrage != null && (kilometrage < 0 || kilometrage > KILOMETRAGE_MAXIMAL)) {
            throw ClotureRefuseeException.kilometrageInvalide();
        }
        numeroChassis = Vehicule.normaliserChassis(numeroChassis);
        if (numeroChassis != null && numeroChassis.length() > LONGUEUR_CHASSIS) {
            throw ClotureRefuseeException.chassisTropLong();
        }
    }

    /** Relevé sans confirmation, le cas courant : le compteur a avancé depuis la dernière fois. */
    public ReleveDeCloture(Integer kilometrage, String numeroChassis) {
        this(kilometrage, numeroChassis, false, false);
    }

    /** Relevé dont seul le kilométrage inférieur au précédent est confirmé. */
    public ReleveDeCloture(Integer kilometrage, String numeroChassis, boolean inferieurConfirme) {
        this(kilometrage, numeroChassis, inferieurConfirme, false);
    }

    /**
     * Relevé tel que le formulaire de clôture l'envoie, en texte. Un champ vide vaut
     * « non saisi ».
     *
     * @throws ClotureRefuseeException kilométrage qui n'est pas un nombre entier admis, ou
     *                                 châssis trop long
     */
    public static ReleveDeCloture saisi(String kilometrage, String numeroChassis, boolean inferieurConfirme) {
        return saisi(kilometrage, numeroChassis, inferieurConfirme, false);
    }

    /** Même relevé, avec la confirmation du remplacement du numéro de châssis du véhicule. */
    public static ReleveDeCloture saisi(String kilometrage, String numeroChassis, boolean inferieurConfirme,
                                        boolean chassisRemplaceConfirme) {
        return new ReleveDeCloture(lire(kilometrage), numeroChassis, inferieurConfirme, chassisRemplaceConfirme);
    }

    private static Integer lire(String kilometrage) {
        if (kilometrage == null || kilometrage.isBlank()) {
            return null;
        }
        // Les séparateurs de milliers qu'un garage tape par habitude ne sont pas une faute.
        String chiffres = kilometrage.strip().replaceAll("[ .\\u00A0\\u202F]", "");
        if (!chiffres.matches("[0-9]{1,7}")) {
            throw ClotureRefuseeException.kilometrageInvalide();
        }
        return Integer.valueOf(chiffres);
    }
}
