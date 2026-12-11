package be.autoservplus.notification.service.dto;

import java.time.LocalDateTime;

/**
 * Vue d'une notification destinée à l'écran du membre (BL-6).
 *
 * <p>Le titre et le corps arrivent <b>déjà résolus</b> dans la langue du lecteur : le
 * texte n'existe pas en base, il est rendu à la lecture depuis le type et l'argument
 * conserves. Le gabarit n'a donc aucune clé à composer, et l'entité ne franchit pas la
 * couche service.</p>
 *
 * <p>La date est préformatée dans le fuseau de l'atelier, comme
 * {@code CommandeHistoriqueVue} : le gabarit affiche, il ne calcule pas.</p>
 *
 * @param ouvrable la notification mène à la page de son objet. Une notification d'avant
 *                 V89_6, sans objet gardé, s'affiche sans lien
 */
public record NotificationVue(
        Long id,
        String titre,
        String corps,
        boolean lue,
        LocalDateTime date,
        boolean ouvrable) {
}
