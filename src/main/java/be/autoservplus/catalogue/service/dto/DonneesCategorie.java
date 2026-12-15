package be.autoservplus.catalogue.service.dto;

import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;

/**
 * Saisie d'une catégorie au back-office. Le code et le type ne sont lus qu'à la création :
 * le code sert d'adresse et de clé aux graines, le type décide des articles qu'elle peut
 * porter. Le rayon ne vaut que pour une catégorie de produits.
 */
public record DonneesCategorie(
        String code,
        TypeCategorie type,
        Rayon rayon,
        String libelle,
        String libelleNl,
        String libelleEn,
        String description,
        short ordre) {
}
