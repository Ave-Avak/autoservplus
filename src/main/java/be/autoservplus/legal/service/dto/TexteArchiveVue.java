package be.autoservplus.legal.service.dto;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * Texte gelé d'une version, tel qu'il est restitué à la consultation.
 *
 * <p>{@code langue} est celle du texte RÉELLEMENT servi, qui n'est pas toujours celle
 * de la session : une version peut avoir été publiée avant qu'une langue ne soit
 * ajoutee. Afficher la langue évite le pire des cas : croire lire la traduction de son
 * choix alors qu'on lit une autre langue.</p>
 *
 * @param dateEffet          jour d'entrée en vigueur au garage, et non dans le fuseau du serveur
 * @param languesDisponibles langues dans lesquelles cette version existe, pour que le
 *                           lecteur puisse demander celle qu'il a effectivement acceptée
 */
public record TexteArchiveVue(String version,
                              LocalDate dateEffet,
                              String langue,
                              String contenu,
                              boolean actif,
                              List<String> languesDisponibles) {

    /** Les {@code lignes} premières lignes du texte, sans le saut qui les suit. */
    public String debut(int lignes) {
        String[] parties = contenu.split("\n", -1);
        return String.join("\n", Arrays.copyOfRange(parties, 0, Math.min(lignes, parties.length)));
    }

    /** Le texte qui suit les {@code lignes} premières lignes. */
    public String suite(int lignes) {
        String[] parties = contenu.split("\n", -1);
        return String.join("\n", Arrays.copyOfRange(parties, Math.min(lignes, parties.length), parties.length));
    }
}
