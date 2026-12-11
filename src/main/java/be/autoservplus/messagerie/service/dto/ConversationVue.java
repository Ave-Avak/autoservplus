package be.autoservplus.messagerie.service.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Un fil de discussion tel qu'il s'affiche (BL-5).
 *
 * <p>{@code messages} est vide dans la vue de liste et rempli dans la vue de détail :
 * charger tous les messages de tous les fils pour n'afficher que des titres ferait
 * autant de requêtes que de fils.</p>
 *
 * @param numeroIntervention numéro des travaux rattaches, ou {@code null} pour un fil
 *                           libre, le socle ne prévoit pas d'autre accroche
 */
public record ConversationVue(
        UUID reference,
        String numero,
        String sujet,
        String prenomMembre,
        String numeroIntervention,
        boolean cloturee,
        long nombreNonLus,
        LocalDateTime derniereActivite,
        List<MessageVue> messages,
        /** Dossier du fil, pour son lien, ou nul. */
        UUID referenceIntervention,
        /** Rendez-vous du fil tant qu'il n'a pas de dossier, pour son lien, ou nuls. */
        UUID referenceRdv,
        String numeroRdv) {

    public boolean estRattachee() {
        return numeroIntervention != null;
    }

    public boolean aDesNonLus() {
        return nombreNonLus > 0;
    }
}
