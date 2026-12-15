package be.autoservplus.intervention.service;

import be.autoservplus.intervention.domain.MoyenDeReponse;

import java.util.UUID;

/**
 * Le garage a enregistré la réponse que le client lui a donnée hors du site, sur des travaux
 * ajoutés à son dossier (RM-15). Le client en reçoit la trace dans son espace : s'il n'a pas
 * donné cette réponse, il le voit.
 *
 * @param accord vrai si le client accepte les travaux ajoutés
 */
public record ReponseAuDepassementEnregistreeEvent(UUID referenceIntervention, boolean accord,
                                                   MoyenDeReponse moyen) {
}
