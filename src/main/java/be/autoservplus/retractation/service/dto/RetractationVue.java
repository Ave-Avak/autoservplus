package be.autoservplus.retractation.service.dto;

import be.autoservplus.retractation.domain.DemandeAnnulation;
import be.autoservplus.retractation.domain.StatutDemandeAnnulation;

import java.time.LocalDate;
import java.util.UUID;

/**
 * État de la rétractation pour une commande, tel que l'écran du membre en a besoin :
 * peut-il demander ? une demande est-elle en cours ? une note de crédit est-elle
 * disponible ?
 *
 * <p>Une seule vue par commande, portant la <b>dernière</b> demande. Un membre peut
 * en avoir plusieurs (un refus n'éteint pas son droit) mais l'écran ne montre que
 * la situation actuelle. L'historique complet reste en base.</p>
 *
 * <p>{@code statutDemande} est exposé brut ({@code null} s'il n'y a jamais eu de
 * demande) : le libellé affiche est une clé i18n construite dans le gabarit, aucune
 * chaîne visible n'est fabriquée ici, convention du projet.</p>
 *
 * @param annuleeParLeGarageLe jour, au garage, où le garage a annulé et remboursé la
 *                             commande de sa propre initiative, ou {@code null}. Sans
 *                             lui la page du membre disait « Remboursée » sans dire qui
 *                             avait défait le contrat
 * @param motifDuGarage        motif de cette annulation, tel que le garage l'a écrit et
 *                             tel que le courriel l'a déjà donné au membre, ou
 *                             {@code null}. Le motif d'un refus de rétractation n'est
 *                             jamais porté ici
 */
public record RetractationVue(
        UUID referenceCommande,
        boolean demandable,
        StatutDemandeAnnulation statutDemande,
        UUID referenceAvoir,
        String numeroAvoir,
        LocalDate annuleeParLeGarageLe,
        String motifDuGarage) {

    /** Commande sans aucune demande : seule l'éligibilité est à dire. */
    public static RetractationVue sansDemande(UUID referenceCommande, boolean demandable) {
        return new RetractationVue(referenceCommande, demandable, null, null, null, null, null);
    }

    /**
     * Commande portant une demande. {@code demandable} vaut alors ce que le contrôle
     * d'éligibilité a conclu : faux tant que la demande est pendante, et faux après
     * une validation (la commande est remboursée), mais potentiellement vrai après un
     * refus si le délai légal court encore.
     */
    public static RetractationVue avecDemande(DemandeAnnulation demande, boolean demandable) {
        return avecDemande(demande, demandable, null);
    }

    /**
     * @param annuleeParLeGarageLe jour de l'annulation au garage, pour une demande née du
     *                             garage, {@code null} pour une demande du membre
     */
    public static RetractationVue avecDemande(DemandeAnnulation demande, boolean demandable,
                                              LocalDate annuleeParLeGarageLe) {
        return new RetractationVue(
                demande.getCommande().getReference(),
                demandable,
                demande.getStatut(),
                demande.getAvoir() == null ? null : demande.getAvoir().getReference(),
                demande.getAvoir() == null ? null : demande.getAvoir().getNumero(),
                annuleeParLeGarageLe,
                annuleeParLeGarageLe == null ? null : demande.getMotifDecision());
    }

    /** Le lien de téléchargement n'apparaît que si la note de crédit existe. */
    public boolean aUnAvoir() {
        return referenceAvoir != null;
    }

    /** Le garage a annulé la commande de sa propre initiative, et l'a remboursée. */
    public boolean annuleeParLeGarage() {
        return annuleeParLeGarageLe != null;
    }

    public boolean estEnAttente() {
        return statutDemande == StatutDemandeAnnulation.EN_ATTENTE;
    }
}
