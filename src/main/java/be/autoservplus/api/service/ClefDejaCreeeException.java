package be.autoservplus.api.service;

/**
 * Le formulaire de création a déjà donné une clé : second envoi du même jeton, le plus
 * souvent un rechargement de la page qui affichait la clé. Aucune clé n'est créée, et celle
 * du premier envoi ne peut plus être affichée.
 */
public class ClefDejaCreeeException extends RuntimeException {

    public ClefDejaCreeeException() {
        super("Ce formulaire a déjà créé une clé d'API.");
    }
}
