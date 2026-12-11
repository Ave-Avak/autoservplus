package be.autoservplus.catalogue.service.dto;

import be.autoservplus.common.audit.AuteurLogiciel;
import be.autoservplus.catalogue.domain.HistoriqueModificationCatalogue;
import be.autoservplus.identite.domain.Utilisateur;

import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Une ligne de l'historique des modifications d'un élément du catalogue (A2, A5) :
 * le « quoi » ({@code champ}, {@code valeurAvant} vers {@code valeurApres}), le
 * « quand » ({@code horodatage}) et le « qui » ({@code auteur}).
 *
 * <p>{@code champ} porte le nom technique tel qu'il est stocké : stable, donc
 * requetable. Sa traduction pour l'affichage releve de la présentation, pas du
 * journal.</p>
 *
 * <p>{@code auteur} est le nom lisible de l'utilisateur, jamais l'entité : rien du
 * modèle identité ne franchit la couche service. Il vaut {@code null} quand aucun
 * auteur n'est identifiable : compte supprimé depuis, ou traitement système.</p>
 */
public record ModificationCatalogueVue(
        String champ,
        String valeurAvant,
        String valeurApres,
        LocalDateTime horodatage,
        String auteur,
        String clef) {

    /** {@code zone} : fuseau du garage, celui où l'heure de la modification se lit. */
    public static ModificationCatalogueVue de(HistoriqueModificationCatalogue historique, ZoneId zone) {
        Utilisateur auteur = historique.getAuteur();
        return new ModificationCatalogueVue(
                historique.getChampModifie(),
                historique.getValeurAvant(),
                historique.getValeurApres(),
                LocalDateTime.ofInstant(historique.getHorodatage(), zone),
                auteur == null ? null : "%s %s".formatted(auteur.getPrenom(), auteur.getNom()),
                AuteurLogiciel.clef(historique.getCreatedBy()).orElse(null));
    }
}
