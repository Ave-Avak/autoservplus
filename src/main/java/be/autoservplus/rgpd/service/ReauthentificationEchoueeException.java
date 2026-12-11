package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * Le mot de passe confirmé avant l'export ne correspond pas au compte (F22).
 *
 * <p>Une session ouverte ne suffit pas à déclencher un export : le fichier
 * rassemble en un seul document tout ce que la plateforme détient sur la
 * personne, profil, adresse, véhicules, historique d'atelier, montants,
 * adresses IP de consentement. C'est précisément la cible d'un poste laisse sans
 * surveillance ou d'une session volée. Redemander le mot de passe ramene la
 * preuve d'identité au niveau de ce qui est communiqué.
 *
 * <p>Pas de code RM : la garde vient de la fonctionnalité F22, pas d'une règle
 * numérotée du CdC, d'où le constructeur sans code.
 *
 * <p>Le message reste générique : il n'indique jamais si l'échec vient du mot de
 * passe ou du compte, même raisonnement que {@code UtilisateurDetailsService}.
 */
public class ReauthentificationEchoueeException extends RegleMetierException {

    public ReauthentificationEchoueeException() {
        super("Mot de passe incorrect : aucun export n a ete produit.");
    }
}
