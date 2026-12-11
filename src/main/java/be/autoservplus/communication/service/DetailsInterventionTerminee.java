package be.autoservplus.communication.service;

import be.autoservplus.identite.domain.Langue;

/**
 * Éléments nécessaires au courriel de cloture d'une intervention (F17) : le membre
 * est invité à venir récupérer son véhicule.
 *
 * <p>Même principe que {@link DetailsRdvCourriel} : des chaînes déjà prêtes, pour que
 * le module {@code communication} ne dépende pas du module {@code intervention}.
 * Le destinataire arrive lui aussi en chaînes plates (adresse, prénom) plutôt qu'en
 * entité : l'appelant est un listener post-commit qui recharge ses données dans sa
 * propre transaction, le courriel n'a pas à toucher une entité potentiellement lazy.</p>
 *
 * @param adresseEmail       adresse du membre propriétaire
 * @param prenom             prénom du membre, pour la salutation
 * @param langue             langue du compte, celle du courriel
 * @param numeroIntervention numéro lisible de l'intervention (INT-...)
 * @param libelleVehicule    marque et modèle, tels qu'affiches dans le suivi
 * @param immatriculation    plaque du véhicule à récupérer
 * @param cheminDepotAvis    chemin relatif du formulaire de dépôt d'avis (BL-4),
 *                           rendu absolu à la rédaction. Le module communication
 *                           ne connaît pas les routes du module intervention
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
