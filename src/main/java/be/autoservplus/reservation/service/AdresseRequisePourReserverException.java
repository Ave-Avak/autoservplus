package be.autoservplus.reservation.service;

import be.autoservplus.common.exception.RefusTraduit;

/**
 * Pas de rendez-vous pris en ligne sans adresse postale complète : les travaux réservés
 * finissent en facture d'atelier, qui porte le nom et l'adresse du client (AR n°1, art. 5).
 *
 * <p>La clôture du dossier refuse déjà d'émettre une facture sans adresse. La demander ici
 * évite que le garage le découvre devant le client, véhicule prêt et facture impossible.
 * Le garage, lui, reste libre de réserver pour un client sans adresse : il la saisit au
 * comptoir, et la clôture garde son contrôle.</p>
 */
public class AdresseRequisePourReserverException extends RefusTraduit {

    public AdresseRequisePourReserverException() {
        super("rdv.reservation.adresse-requise",
                "Complétez votre adresse dans votre profil avant de réserver : elle figure sur la facture.");
    }
}
