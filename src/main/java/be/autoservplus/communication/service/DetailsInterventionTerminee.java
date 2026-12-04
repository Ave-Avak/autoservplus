package be.autoservplus.communication.service;

import be.autoservplus.identite.domain.Langue;

/**
 * Elements necessaires au courriel de cloture d une intervention (F17) : le membre
 * est invite a venir recuperer son vehicule.
 *
 * <p>Meme principe que {@link DetailsRdvCourriel} : des chaines deja pretes, pour que
 * le module {@code communication} ne depende pas du module {@code intervention}.
 * Le destinataire arrive lui aussi en chaines plates (adresse, prenom) plutot qu en
 * entite : l appelant est un listener post-commit qui recharge ses donnees dans sa
 * propre transaction, le courriel n a pas a toucher une entite potentiellement lazy.</p>
 *
 * @param adresseEmail       adresse du membre proprietaire
 * @param prenom             prenom du membre, pour la salutation
 * @param langue             langue du compte, celle du courriel
 * @param numeroIntervention numero lisible de l intervention (INT-...)
 * @param libelleVehicule    marque et modele, tels qu affiches dans le suivi
 * @param immatriculation    plaque du vehicule a recuperer
 * @param cheminDepotAvis    chemin relatif du formulaire de depot d avis (BL-4),
 *                           rendu absolu a la redaction. Le module communication
 *                           ne connait pas les routes du module intervention
 * @param documentFinDeTravaux document de fin de travaux, joint au courriel, ou {@code null}
 *                           quand il n'a pas pu être composé
 * @param cheminSuivi        chemin relatif du suivi du dossier, où le document se retrouve
 */
public record DetailsInterventionTerminee(String adresseEmail,
                                          String prenom,
                                          Langue langue,
                                          String numeroIntervention,
                                          String libelleVehicule,
                                          String immatriculation,
                                          String cheminDepotAvis,
                                          String montantFacture,
                                          String cheminFacture,
                                          PieceJointeCourriel documentFinDeTravaux,
                                          String cheminSuivi) {

    /** Clôture sans facture d'atelier : le courriel ne parle d'aucun montant. */
    public DetailsInterventionTerminee(String adresseEmail, String prenom, Langue langue, String numeroIntervention,
                                       String libelleVehicule, String immatriculation, String cheminDepotAvis) {
        this(adresseEmail, prenom, langue, numeroIntervention, libelleVehicule, immatriculation, cheminDepotAvis,
                null, null, null, null);
    }
}
