package be.autoservplus.reservation.service.dto;

import java.nio.charset.StandardCharsets;

/**
 * Fichier iCalendar produit pour un rendez-vous : son nom proposé et son contenu.
 *
 * <p>Le contenu reste une chaîne et non des octets : c'est la forme dans laquelle le
 * rédacteur le produit, et la seule où il reste lisible en test. La conversion en
 * UTF-8 est faite ici, en un point unique, pour que le fichier téléchargé et le
 * fichier joint au courriel soient <b>rigoureusement identiques</b>. Les clients de
 * calendrier reconnaissent un événement à son UID et remplacent l'existant : deux
 * variantes du même rendez-vous se recouvriraient au lieu de coexister, mais rien ne
 * garantirait laquelle survit.</p>
 */
public record FichierAgenda(String nomFichier, String contenu) {

    public static final String TYPE_MIME = "text/calendar";

    public byte[] octets() {
        return contenu.getBytes(StandardCharsets.UTF_8);
    }
}
