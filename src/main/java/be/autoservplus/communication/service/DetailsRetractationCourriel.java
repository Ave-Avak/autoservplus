package be.autoservplus.communication.service;

import be.autoservplus.identite.domain.Langue;

import java.time.LocalDate;

/**
 * Elements du courriel annoncant la decision du garage sur une demande de
 * retractation (F30). Chaines plates, deja formatees : meme principe que
 * {@link DetailsConfirmationCommande}, le module communication ne depend ni de la vente
 * ni de la facturation.
 *
 * <p>Un seul record pour l acceptation et le refus, {@code acceptee} tranchant : ce
 * sont deux issues du meme dossier, avec le meme destinataire et les memes
 * references. Deux records auraient duplique quatre champs sur cinq.</p>
 *
 * @param adresseEmail   adresse du membre
 * @param prenom         prenom du membre, pour la salutation
 * @param langue         langue du compte, celle du courriel
 * @param numeroCommande numero lisible de la commande concernee (CMD-...)
 * @param montantTvac    montant rembourse, formate en euros TVAC. {@code null} au refus
 * @param acceptee       {@code true} si la retractation est acceptee
 * @param numeroAvoir    numero de la note de credit (AV-...), {@code null} au refus
 * @param motifRefus     constat oppose au membre, {@code null} a l acceptation
 * @param virementLe     jour du virement si le garage a rembourse par virement, apres un refus
 *                       du prestataire (V1003), {@code null} sinon
 * @param accordVirementLe jour de l accord expres du client pour ce virement, {@code null} sinon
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

    /** Decision remboursee par le prestataire, ou refus. */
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
