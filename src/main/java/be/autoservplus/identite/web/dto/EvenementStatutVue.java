package be.autoservplus.identite.web.dto;

import be.autoservplus.identite.domain.HistoriqueStatutUtilisateur;
import be.autoservplus.identite.domain.StatutUtilisateur;

import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Une ligne du journal des statuts, telle que l'écran la rend (CdC 5.2.3).
 *
 * <p>L'auteur est rendu par son <b>nom complet</b> et non par son adresse : le journal
 * est lu par des collègues, à qui un nom parle, et l'adresse d'un administrateur n'a
 * pas à être recopiée sur un écran de plus. {@code auteur} vaut {@code null} lorsque le
 * compte auteur a disparu (la clé étrangère est en {@code ON DELETE SET NULL}, la trace
 * survivant à son auteur) ou lorsqu'aucun compte n'a décidé, comme la suspension des
 * comptes au mot de passe publié posée par V45.</p>
 */
public record EvenementStatutVue(LocalDateTime horodatage, StatutUtilisateur statutAvant,
                                 StatutUtilisateur statutApres, String auteur, String motif) {

    /** {@code zone} : fuseau du garage, celui où l'heure du changement se lit. */
    public static EvenementStatutVue de(HistoriqueStatutUtilisateur ligne, ZoneId zone) {
        return new EvenementStatutVue(
                LocalDateTime.ofInstant(ligne.getHorodatage(), zone),
                ligne.getStatutAvant(),
                ligne.getStatutApres(),
                ligne.getAuteur() == null ? null : ligne.getAuteur().nomComplet(),
                ligne.getMotif());
    }
}
