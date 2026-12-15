package be.autoservplus.retractation.web.dto;

import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.retractation.domain.DemandeAnnulation;
import be.autoservplus.retractation.domain.StatutDemandeAnnulation;
import be.autoservplus.vente.domain.DelaiRetractation;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Une demande de rétractation telle que l'écran du garage en a besoin (F30).
 *
 * <p>Montants et dates pré-formatés, convention du module vente. {@code statut}
 * expose brut, le libellé affiche étant une clé i18n construite dans le gabarit.</p>
 *
 * <p>{@code joursDepuisLaDemande} n'est pas décoratif. Le professionnel doit
 * rembourser dans les quatorze jours de la demande (CDE, art. VI.50) : sans ce
 * compteur sous les yeux, l'administrateur n'a aucun moyen de voir qu'un dossier
 * approche de l'échéance, et {@code urgent} le lui signale avant qu'il ne soit trop
 * tard. Il est calculé à l'affichage plutôt que stocké : un délai qui court se
 * recalculé, il ne se persiste pas.</p>
 */
public record DemandeAnnulationVueAdmin(
        UUID reference,
        StatutDemandeAnnulation statut,
        String numeroCommande,
        String montantTvac,
        LocalDateTime dateCommande,
        LocalDateTime dateDemande,
        long joursDepuisLaDemande,
        boolean urgent,
        String membreNom,
        String membreEmail,
        String motifMembre,
        String motifDecision,
        boolean peutDecider,
        /** Mollie a refusé le remboursement : le garage peut noter un virement (V1003). */
        boolean virementPossible,
        /** Commande de la demande, pour le lien de son numéro (règle 10 des écrans). */
        UUID referenceCommande,
        /**
         * Dernier jour du remboursement dû, quatorze jours après la demande, au jour de l'atelier
         * (CDE, art. VI.50), reporté au jour ouvrable suivant comme le délai de rétractation
         * (règlement n° 1182/71, art. 3, § 4). Nul pour une demande tranchée.
         */
        LocalDate remboursementDuLe,
        /** Ce jour est passé et la demande attend toujours. */
        boolean echeanceDepassee,
        /** La commande porte une pièce : le remboursement peut attendre son retour (CDE, art. VI.50). */
        boolean commandeDePieces) {

    /** Au-delà de ce seuil, le remboursement légal approche : le dossier passe en tête. */
    private static final long SEUIL_URGENCE_JOURS = 10;

    public static DemandeAnnulationVueAdmin de(DemandeAnnulation demande, ZoneId zone,
                                               Instant maintenant) {
        return de(demande, zone, maintenant, false);
    }

    public static DemandeAnnulationVueAdmin de(DemandeAnnulation demande, ZoneId zone,
                                               Instant maintenant, boolean virementPossible) {
        return de(demande, zone, maintenant, virementPossible, false);
    }

    public static DemandeAnnulationVueAdmin de(DemandeAnnulation demande, ZoneId zone, Instant maintenant,
                                               boolean virementPossible, boolean commandeDePieces) {
        LocalDate remboursementDuLe = demande.estEnAttente()
                ? DelaiRetractation.dernierJourDuRemboursement(LocalDate.ofInstant(demande.getDateDemande(), zone))
                : null;
        long jours = Duration.between(demande.getDateDemande(), maintenant).toDays();
        return new DemandeAnnulationVueAdmin(
                demande.getReference(),
                demande.getStatut(),
                demande.getCommande().getNumero(),
                FormatageRdv.eurosEcran(demande.getCommande().getMontantTvac()),
                LocalDateTime.ofInstant(demande.getCommande().getDateCommande(), zone),
                LocalDateTime.ofInstant(demande.getDateDemande(), zone),
                jours,
                demande.estEnAttente() && jours >= SEUIL_URGENCE_JOURS,
                demande.getCommande().getMembre().nomComplet(),
                demande.getCommande().getMembre().getEmail(),
                demande.getMotifMembre(),
                demande.getMotifDecision(),
                demande.estEnAttente(),
                demande.estEnAttente() && virementPossible,
                demande.getCommande().getReference(),
                remboursementDuLe,
                remboursementDuLe != null && LocalDate.ofInstant(maintenant, zone).isAfter(remboursementDuLe),
                demande.estEnAttente() && commandeDePieces);
    }

    /** Le membre n'a pas à se justifier : l'absence de motif est le cas normal. */
    public boolean aUnMotifMembre() {
        return motifMembre != null && !motifMembre.isBlank();
    }
}
