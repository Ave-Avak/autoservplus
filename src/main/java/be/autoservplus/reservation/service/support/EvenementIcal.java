package be.autoservplus.reservation.service.support;

import java.time.Duration;
import java.time.Instant;

/**
 * Un événement de calendrier, avant sa mise en forme iCalendar.
 *
 * <p>Volontairement sans aucun vocabulaire de rendez-vous : ce type décrit ce
 * qu'attend la RFC 5545, pas ce que sait le garage. C'est {@code RedactionAgenda}
 * qui traduit un {@code Rdv} en événement : la séparation permet de tester le
 * redacteur sur des valeurs limites (guillemets, virgules, resume très long) sans
 * fabriquer un rendez-vous complet.</p>
 *
 * @param uid          identifiant stable de l'événement. <b>Stable</b> est le mot
 *                     important : un client de calendrier reconnaît à l'UID qu'un
 *                     second fichier décrit le même rendez-vous et le met à jour au
 *                     lieu de le dupliquer. Un identifiant tire au hasard à chaque
 *                     téléchargement remplirait l'agenda du membre de doublons.
 * @param sequence     numéro de révision ({@code SEQUENCE}), croissant. À UID égal, un
 *                     client de calendrier ne remplace l'entrée que si la révision est
 *                     plus haute : sans lui, un rendez-vous déplacé pourrait garder
 *                     son ancien horaire dans l'agenda du membre.
 * @param horodatage   instant de production du fichier ({@code DTSTAMP}).
 * @param debut        debut de l'événement.
 * @param fin          fin de l'événement.
 * @param resume       {@code SUMMARY}, ligne affichée dans l'agenda.
 * @param lieu         {@code LOCATION}, adresse sur une ligne.
 * @param description  {@code DESCRIPTION}, corps libre. Les retours à la ligne y
 *                     sont admis et échappés par le rédacteur.
 * @param url          {@code URL}, lien de retour vers la fiche. Doit être absolu :
 *                     le fichier est lu hors du site, un chemin relatif n'y désigne
 *                     rien.
 * @param rappelAvant  délai du {@code VALARM} avant le debut, ou {@code null} pour
 *                     ne pas en produire.
 * @param statut       {@code STATUS} de l'événement. Un abonnement publie aussi les
 *                     demandes en attente, que le client de calendrier montre comme
 *                     provisoires.
 */
public record EvenementIcal(
        String uid,
        long sequence,
        Instant horodatage,
        Instant debut,
        Instant fin,
        String resume,
        String lieu,
        String description,
        String url,
        Duration rappelAvant,
        Statut statut) {

    /** Valeurs de {@code STATUS} d'un {@code VEVENT} (RFC 5545 §3.8.1.11). */
    public enum Statut { TENTATIVE, CONFIRMED }
}
