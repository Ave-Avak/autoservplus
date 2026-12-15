package be.autoservplus.communication.service;

import be.autoservplus.identite.domain.Langue;

/**
 * Éléments des deux courriels du changement d'adresse (CdC 5.2.2). Chaînes plates,
 * comme {@link DetailsSuppressionCompteCourriel} : le module communication ne dépend
 * pas de l'identité.
 *
 * <p><b>Les adresses sont des paramètres et non des lectures de l'entité.</b> Le
 * message de confirmation part vers une adresse qui n'est pas encore celle du compte,
 * et l'avis de bascule part vers une adresse que la ligne ne porte plus. Dans les deux
 * cas, relire {@code utilisateur.email} viserait le mauvais destinataire : c'est le
 * même piège que pour la suppression de compte.</p>
 *
 * @param destinataire   adresse à laquelle ce message précis doit partir
 * @param prenom         prénom du membre, pour la salutation
 * @param langue         langue du compte, celle du courriel
 * @param ancienneAdresse adresse en vigueur au moment de la demande
 * @param nouvelleAdresse adresse demandée
 */
public record DetailsChangementEmailCourriel(String destinataire, String prenom,
                                             Langue langue, String ancienneAdresse, String nouvelleAdresse) {
}
