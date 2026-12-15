package be.autoservplus.communication.service;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.UUID;

/**
 * Rendez-vous manqué d'une prestation payée en ligne, tel que le courriel l'annonce.
 *
 * @param choixEnLigne          le membre choisit encore sa nouvelle date lui-même
 * @param remboursementPossible le garage peut encore annuler la commande en entier
 * @param retractationJusquAu   dernier jour du délai de rétractation, ou {@code null} si le
 *                              courriel n'a pas à le rappeler
 */
public record DetailsAbsenceCourriel(String numeroRdv, ZonedDateTime debut, String vehicule, String numeroCommande,
                                     UUID referenceCommande, boolean choixEnLigne, boolean remboursementPossible,
                                     LocalDate retractationJusquAu) {
}
