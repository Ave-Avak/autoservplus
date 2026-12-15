package be.autoservplus.identite.service;

/**
 * Frontière vers un service de mots de passe compromis, seconde couche de refus après
 * {@link MotsDePasseCourants}.
 *
 * <p>Une interface et non un appel direct, sur le patron de
 * {@code PrestatairePaiement} : le parcours d'inscription doit s'éprouver sans accès
 * a Internet, et la panne du service ne doit pas se propager au code appelant.</p>
 *
 * <p><b>Contrat en cas d'échec : rendre {@code false}.</b> Un service injoignable ne
 * bloque pas l'inscription. La liste embarquée a déjà tranche, et refuser un mot de
 * passe correct parce qu'un tiers est en panne serait un déni de service inflige a
 * l'utilisateur. L'implémentation journalise, l'appelant n'en sait rien.</p>
 */
public interface VerificateurCompromission {

    /**
     * Dit si le mot de passe figure dans une fuite connue.
     *
     * @return {@code false} en cas d'échec ou de dépassement de délai : voir le
     *         contrat ci-dessus. Ne lève jamais.
     */
    boolean estCompromis(String motDePasse);
}
