package be.autoservplus.vente.web.dto;

import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.ModeRemboursement;
import be.autoservplus.vente.domain.Paiement;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Un paiement de l'écran « Paiements à rembourser », tel que le back-office le liste : reçu sur
 * une commande déjà annulée, ou remboursé par le prestataire puis non abouti (V1003). Les dates
 * sont rendues par le gabarit, à l'heure de l'atelier.
 *
 * @param reference         référence interne du paiement, celle du bouton de remboursement
 * @param referenceCommande pour le lien vers le détail de la commande
 * @param moyen             moyen rapporté par le prestataire, ou {@code null}
 * @param recuLe            reçu après l'annulation, ou {@code null} pour un remboursement non abouti
 * @param rembourseLe       remboursement par le prestataire, {@code null} s'il n'y en a pas eu
 * @param remboursePar      administrateur qui a remboursé par le prestataire, ou {@code null}
 * @param parLePrestataire  vrai tant que le prestataire peut encore rembourser (reçu après annulation)
 * @param virementPossible  vrai après un refus ou un échec du prestataire, tant que rien n'est rendu
 * @param nonAbouti         moment où le remboursement du prestataire a échoué, ou {@code null}
 * @param virementLe        jour du virement noté, ou {@code null}
 */
public record PaiementApresAnnulationVue(UUID reference, UUID referenceCommande,
                                         String numeroCommande, String client, String email,
                                         String montant, String moyen, LocalDateTime recuLe,
                                         LocalDateTime rembourseLe, String remboursePar,
                                         boolean parLePrestataire, boolean virementPossible,
                                         LocalDateTime nonAbouti, LocalDate virementLe,
                                         String referenceVirement, String virementNotePar) {

    public static PaiementApresAnnulationVue de(Paiement paiement, ZoneId zone) {
        Commande commande = paiement.getCommande();
        boolean virement = paiement.getModeRemboursement() == ModeRemboursement.VIREMENT;
        // Un refus au moment du remboursement ne laisse aucune référence chez le prestataire :
        // seul un remboursement accepté puis échoué est « non abouti ».
        Instant echec = paiement.getReferenceRemboursement() != null ? paiement.getEchecRemboursementLe() : null;
        return new PaiementApresAnnulationVue(
                paiement.getReference(),
                commande.getReference(),
                commande.getNumero(),
                commande.getMembre().nomComplet(),
                commande.getMembre().getEmail(),
                FormatageRdv.eurosEcran(paiement.getMontant()),
                paiement.getMethode(),
                locale(paiement.getRecuApresAnnulationLe(), zone),
                locale(paiement.getRembourseLe(), zone),
                paiement.getRemboursePar(),
                paiement.estARembourser(),
                paiement.peutEtreRembourseParVirement(),
                locale(echec, zone),
                virement ? paiement.getVirementLe() : null,
                virement ? paiement.getReferenceVirement() : null,
                virement ? paiement.getVirementNotePar() : null);
    }

    private static LocalDateTime locale(Instant instant, ZoneId zone) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, zone);
    }

    /** Rien n'est encore rendu au client. */
    public boolean aRembourser() {
        return parLePrestataire || virementPossible;
    }
}
