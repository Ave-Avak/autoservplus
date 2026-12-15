package be.autoservplus.api.service;

/**
 * La requête d'écriture est bien formée mais le catalogue la refuse : catégorie inconnue,
 * taux de TVA hors des taux belges, référence du fabricant changée, clé d'idempotence déjà
 * utilisée pour un autre contenu. L'API répond 422, avec ce message.
 */
public class RefusEcritureException extends RuntimeException {

    public RefusEcritureException(String message) {
        super(message);
    }
}
