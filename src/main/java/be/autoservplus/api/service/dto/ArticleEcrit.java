package be.autoservplus.api.service.dto;

import be.autoservplus.catalogue.service.dto.ArticleVue;

/**
 * Résultat d'une création par l'API.
 *
 * @param rejoue vrai quand la requête portait une clé d'idempotence déjà servie : l'article
 *               rendu est celui de la première requête, rien n'a été créé
 */
public record ArticleEcrit(ArticleVue article, boolean rejoue) {
}
