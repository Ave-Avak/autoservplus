package be.autoservplus.communication.service;

import be.autoservplus.identite.domain.Langue;

import java.time.LocalDate;

/**
 * Éléments du courriel annonçant la décision du garage sur une demande de
 * rétractation (F30). Chaînes plates, déjà formatées : même principe que
 * {@link DetailsConfirmationCommande}, le module communication ne dépend ni de la vente
 * ni de la facturation.
 *
 * <p>Un seul record pour l'acceptation et le refus, {@code acceptee} tranchant : ce
 * sont deux issues du même dossier, avec le même destinataire et les mêmes
 * références. Deux records auraient duplique quatre champs sur cinq.</p>
 *
 * @param adresseEmail   adresse du membre
 * @param prenom         prénom du membre, pour la salutation
 * @param langue         langue du compte, celle du courriel
 * @param numeroCommande numéro lisible de la commande concernée (CMD-...)
 * @param montantTvac    montant remboursé, formaté en euros TVAC. {@code null} au refus
 * @param acceptee       {@code true} si la rétractation est acceptée
 * @param numeroAvoir    numéro de la note de crédit (AV-...), {@code null} au refus
 * @param motifRefus     constat opposé au membre, {@code null} à l'acceptation
 * @param virementLe     jour du virement si le garage a remboursé par virement, après un refus
 *                       du prestataire (V1003), {@code null} sinon
 * @param accordVirementLe jour de l'accord exprès du client pour ce virement, {@code null} sinon
 */
public record DetailsRetractationCourriel(String adresseEmail,
                                          String prenom,
                                          Langue langue,
                                          String numeroCommande,
                                          String montantTvac,
                                          boolean acceptee,
                                          String numeroAvoir,
                                          String motifRefus,
                                          LocalDate virementLe,
                                          LocalDate accordVirementLe) {

    /** Décision remboursée par le prestataire, ou refus. */
    public DetailsRetractationCourriel(String adresseEmail, String prenom, Langue langue,
                                       String numeroCommande, String montantTvac, boolean acceptee,
                                       String numeroAvoir, String motifRefus) {
        this(adresseEmail, prenom, langue, numeroCommande, montantTvac, acceptee, numeroAvoir,
                motifRefus, null, null);
    }

    public boolean parVirement() {
        return virementLe != null;
    }
}
