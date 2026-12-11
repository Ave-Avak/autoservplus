package be.autoservplus.rgpd.service;

import be.autoservplus.identite.domain.Langue;

import java.util.UUID;

/**
 * Événement applicatif publie après l'anonymisation d'un compte (F23).
 *
 * <p><b>Il porte l'adresse, contrairement aux autres événements du projet</b>, qui ne
 * transportent qu'une référence et laissent le listener recharger. Ici recharger ne
 * donnerait rien : l'anonymisation vient précisément d'effacer l'adresse, et la ligne
 * rechargée porterait le jeton {@code anonyme-...@supprime.invalid}, non routable. Le
 * service capture donc l'adresse et le prénom <b>avant</b> l'écrasement, et les
 * confié à l'événement.</p>
 *
 * <p>Arbitrage assumé avec le CdC, qui demande un courriel « avant la suppression
 * effective ». Le patron du projet interdit l'envoi dans la transaction : un
 * fournisseur de courriel indisponible ne doit pas annuler un droit exercé. La
 * capture avant écrasement puis l'envoi après commit respectent les deux : le membre
 * est prévenu, et l'envoi reste decouple. L'écart porte sur l'instant, pas sur le
 * fait.</p>
 *
 * <p>La référence du compte accompagne l'adresse pour les journaux : elle identifie
 * la ligne sans révéler personne, et c'est elle qui figure dans la trace applicative
 * de la suppression.</p>
 *
 * @param adresseEmail adresse réelle, capturée avant anonymisation
 * @param prenom       prénom réel, capture avant anonymisation, pour la salutation
 * @param reference    identifiant public du compte anonymisé
 * @param langue       langue du compte, celle du courriel de confirmation
 */
public record CompteSupprimeEvent(String adresseEmail, String prenom, UUID reference,
                                  Langue langue) {
}
