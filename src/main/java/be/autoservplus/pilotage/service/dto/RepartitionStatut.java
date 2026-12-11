package be.autoservplus.pilotage.service.dto;

/**
 * Nombre de rendez-vous pour un statut donné (BL-1).
 *
 * <p>Le statut voyage en chaîne et non en enum : le gabarit compose la clé i18n à
 * partir de lui, comme il le fait déjà pour les statuts de commande.</p>
 */
public record RepartitionStatut(String statut, long nombre) {
}
