package be.autoservplus.support;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Référence de la commande qu'un test vient de passer.
 *
 * <p>Depuis que « Commander » part droit au paiement, le POST de la commande redirige vers
 * la page du prestataire, et non plus vers la page de confirmation qui portait la référence
 * dans son adresse. La référence se lit alors par le paiement que la commande vient
 * d'ouvrir. Une redirection vers la confirmation, quand aucune page de paiement n'est
 * rendue, se lit comme avant.</p>
 */
public final class CommandesDeTest {

    private static final String PAGE_FICTIVE = "/paiement-fictif/";

    private CommandesDeTest() {
    }

    /** @param redirection adresse rendue par le POST de la commande */
    public static String reference(String redirection, JdbcTemplate jdbc) {
        if (redirection.startsWith(PAGE_FICTIVE)) {
            return jdbc.queryForObject("SELECT c.reference::text FROM paiement p JOIN commande c "
                    + "ON c.id = p.commande_id WHERE p.reference_mollie = ?", String.class,
                    redirection.substring(PAGE_FICTIVE.length()));
        }
        return redirection.replace("/commande/", "").replace("/confirmation", "");
    }
}
