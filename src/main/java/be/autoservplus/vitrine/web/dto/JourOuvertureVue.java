package be.autoservplus.vitrine.web.dto;

import java.util.List;

/**
 * Ouverture du garage pour un jour de la semaine, telle qu'elle s'affiche sur la
 * vitrine publique.
 *
 * @param cleJour  clé i18n du nom du jour ({@code vitrine.jour.lundi} ...). Le nom
 *                 n'est pas résolu ici : la vue est construite par le service, qui
 *                 ne connaît pas la langue d'affichage. C'est le gabarit, donc la
 *                 locale de la requête, qui tranche.
 * @param plages   intervalles horaires du jour, déjà formates {@code HH:mm}, dans
 *                 l'ordre. Une journée peut en compter plusieurs (matin,
 *                 après-midi). La liste est vide si le garage est fermé.
 * @param ferme    vrai si aucune plage active ne couvre ce jour. Redondant avec
 *                 {@code plages.isEmpty()}, mais nomme l'intention pour le gabarit,
 *                 qui affiche « Fermé » plutôt qu'une ligne vide.
 */
public record JourOuvertureVue(String cleJour, List<String> plages, boolean ferme) {
}
