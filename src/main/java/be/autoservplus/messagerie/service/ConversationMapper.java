package be.autoservplus.messagerie.service;

import be.autoservplus.messagerie.domain.Conversation;
import be.autoservplus.messagerie.domain.RoleExpediteur;
import be.autoservplus.messagerie.service.dto.ConversationVue;
import be.autoservplus.messagerie.service.dto.MessageVue;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * Projection des fils de discussion vers leurs DTO (BL-5).
 *
 * <p><b>Composant séparé et non méthodes partagées entre les deux services.</b> Les
 * deux services portent un {@code @PreAuthorize} de classe (l'un
 * {@code isAuthenticated()}, l'autre {@code hasRole('ADMINISTRATEUR')}) et se
 * passer une méthode de projection de l'un à l'autre la ferait traverser un proxy de
 * sécurité dont ce n'est pas le rôle. La conversion n'a aucune autorisation à
 * vérifier : elle reçoit une entité déjà chargée par un appelant qui, lui, a fait le
 * contrôle.</p>
 */
@Component
public class ConversationMapper {

    private final MessageSource messages;

    public ConversationMapper(MessageSource messages) {
        this.messages = messages;
    }

    /** Ligne de liste : les messages ne sont pas chargés, seul leur compte importe. */
    public ConversationVue resume(Conversation fil, RoleExpediteur lecteur, ZoneId zone) {
        return vue(fil, lecteur, zone, List.of());
    }

    /** Vue de détail, messages compris. */
    public ConversationVue detail(Conversation fil, RoleExpediteur lecteur, ZoneId zone) {
        return suite(fil, lecteur, zone, 0L);
    }

    /**
     * Le fil et ses seuls messages postérieurs au curseur, pour le rafraîchissement. Avec un
     * curseur nul, tous les messages.
     */
    public ConversationVue suite(Conversation fil, RoleExpediteur lecteur, ZoneId zone, long apres) {
        String libelleGarage = messages.getMessage("messagerie.garage", null,
                LocaleContextHolder.getLocale());
        List<MessageVue> vues = fil.getMessages().stream()
                .filter(m -> m.getId() != null && m.getId() > apres)
                .map(m -> MessageVue.de(m, LocalDateTime.ofInstant(m.getDateEnvoi(), zone),
                        libelleGarage))
                .toList();
        return vue(fil, lecteur, zone, vues);
    }

    private ConversationVue vue(Conversation fil, RoleExpediteur lecteur, ZoneId zone,
                                List<MessageVue> messagesVus) {
        return new ConversationVue(
                fil.getReference(),
                fil.getNumero(),
                fil.getSujet(),
                fil.getMembre().getPrenom(),
                fil.getIntervention() == null ? null : fil.getIntervention().getNumero(),
                fil.isCloturee(),
                fil.nombreNonLusPar(lecteur),
                LocalDateTime.ofInstant(fil.getUpdatedAt(), zone),
                messagesVus,
                fil.getIntervention() == null ? null : fil.getIntervention().getReference(),
                fil.getRdv() == null ? null : fil.getRdv().getReference(),
                fil.getRdv() == null ? null : fil.getRdv().getNumero());
    }
}
