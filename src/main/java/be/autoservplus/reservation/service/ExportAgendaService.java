package be.autoservplus.reservation.service;

import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.StatutRdv;
import be.autoservplus.reservation.service.dto.FichierAgenda;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

/**
 * Export d'un rendez-vous confirmé vers l'agenda du membre (F38, RFC 5545).
 *
 * <p>Un <b>fichier</b> par rendez-vous. L'adresse d'abonnement, qui tient l'agenda à
 * jour sans téléchargement, est {@link AbonnementAgendaService} : elle porte un jeton,
 * puisqu'un client de calendrier ne s'authentifie pas, et publie aussi les demandes en
 * attente, comme provisoires.</p>
 *
 * <p><b>Confirme seulement.</b> Une demande en attente n'a pas de date arrêtée : le
 * garage peut encore la refuser ou proposer autre chose. La déposer dans l'agenda
 * du membre l'installerait comme un fait, et rien ne viendrait l'en retirer : le
 * fichier vit chez lui, hors de portée du site. Un rendez-vous non confirme est
 * donc traite comme un fichier qui n'existe pas ({@code 404}), pas comme un accès
 * refuse : ce n'est pas une question de droits, le membre est bien chez lui.</p>
 */
@Service
public class ExportAgendaService {

    private final RdvService rdvs;
    private final RedactionAgenda redaction;

    public ExportAgendaService(RdvService rdvs, RedactionAgenda redaction) {
        this.rdvs = rdvs;
        this.redaction = redaction;
    }

    /**
     * Fichier d'agenda du rendez-vous demandé, pour le membre identifié.
     *
     * <p>L'appartenance est vérifiée par {@link RdvService#rdvDuMembre} : référence
     * inconnue et rendez-vous d'autrui produisent la même exception, donc la même
     * réponse. Le contrôle n'est pas réécrit ici : le dupliquer serait le laisser
     * diverger.</p>
     */
    @Transactional(readOnly = true)
    public FichierAgenda pourLeMembre(UUID reference, String email, Locale langue) {
        Rdv rdv = rdvs.rdvDuMembre(reference, email);
        if (rdv.getStatut() != StatutRdv.CONFIRME) {
            throw new RessourceIntrouvableException("Agenda", reference);
        }
        return redaction.pour(rdv, langue);
    }

    /** Fichier joint au courriel de confirmation, rédigé par {@link RedactionAgenda}. */
    public FichierAgenda pourLeCourriel(Rdv rdv) {
        return redaction.pourLeCourriel(rdv);
    }
}
