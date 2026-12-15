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

    /**
     * Solde les commandes que ces clients ont laissées en attente de paiement, comme l'échéance
     * le ferait : annulées, leurs tentatives expirées, leurs créneaux libérés. Une seule commande
     * attend son paiement par client : sans ce solde, la commande suivante d'un test serait
     * refusée, la précédente gardant un paiement ouvert.
     */
    public static void solderLesCommandesEnAttente(JdbcTemplate jdbc, String... emails) {
        for (String email : emails) {
            jdbc.update("""
                    UPDATE retenue_creneau r SET liberee_le = now(), motif_liberation = 'EXPIREE'
                      FROM commande c JOIN utilisateur u ON u.id = c.membre_id
                     WHERE r.commande_id = c.id AND r.liberee_le IS NULL AND u.email = ?
                       AND c.statut = 'EN_ATTENTE_PAIEMENT'""", email);
            jdbc.update("""
                    UPDATE paiement p SET statut = 'EXPIRE', date_finalisation = now()
                      FROM commande c JOIN utilisateur u ON u.id = c.membre_id
                     WHERE p.commande_id = c.id AND u.email = ? AND c.statut = 'EN_ATTENTE_PAIEMENT'
                       AND p.statut IN ('INITIE', 'EN_COURS')""", email);
            jdbc.update("""
                    UPDATE commande c SET statut = 'ANNULEE', motif_annulation = 'TIMEOUT_PAIEMENT', date_annulation = now()
                      FROM utilisateur u WHERE u.id = c.membre_id AND u.email = ? AND c.statut = 'EN_ATTENTE_PAIEMENT'""",
                    email);
        }
    }
}
