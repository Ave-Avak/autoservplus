package be.autoservplus.messagerie.service;

import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.messagerie.domain.Conversation;
import be.autoservplus.messagerie.repository.ConversationRepository;
import be.autoservplus.reservation.domain.Rdv;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Le fil d'un rendez-vous ou de son dossier : jamais deux fils pour le même dossier.
 *
 * <p>Un fil se rattache au dossier s'il existe, sinon au rendez-vous (V89_8). Le dossier
 * retrouve ainsi les deux : le sien, et celui que le client a ouvert sur le rendez-vous
 * avant que le dossier ne s'ouvre. Des fils en double peuvent exister d'avant cette règle :
 * le plus récent est rouvert.</p>
 *
 * <p>L'unicité est tenue par le code, sous le verrou du rendez-vous ou du dossier pris par
 * l'appelant. Un index unique est écarté : des fils en double peuvent déjà exister en base,
 * et il ne couvrirait pas le cas d'un fil sur le rendez-vous et d'un autre sur son dossier.</p>
 */
@Component
public class FilDuRendezVous {

    private final ConversationRepository conversations;

    public FilDuRendezVous(ConversationRepository conversations) {
        this.conversations = conversations;
    }

    /** Fil du dossier, ou de son rendez-vous d'origine. */
    public Optional<Conversation> duDossier(Intervention dossier) {
        Optional<Conversation> fil = conversations.findByIntervention_IdOrderByIdDesc(dossier.getId())
                .stream().findFirst();
        if (fil.isPresent() || dossier.getRdv() == null) {
            return fil;
        }
        return conversations.findByRdv_IdOrderByIdDesc(dossier.getRdv().getId()).stream().findFirst();
    }

    /** Fil du rendez-vous, ou de son dossier s'il est ouvert. */
    public Optional<Conversation> duRendezVous(Rdv rdv, Optional<Intervention> dossier) {
        if (dossier.isPresent()) {
            return duDossier(dossier.get());
        }
        return conversations.findByRdv_IdOrderByIdDesc(rdv.getId()).stream().findFirst();
    }
}
