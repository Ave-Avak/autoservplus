package be.autoservplus.stockage.service;

/**
 * Levée quand un fichier depose n'est pas d'un type admis (fondation upload).
 *
 * <p>Le message ne reprend <b>jamais</b> le nom du fichier ni son en-tête
 * {@code Content-Type} : ces deux valeurs viennent du client et seraient reaffichées
 * telles quelles dans un message d'erreur. Il annonce ce qui est accepté, ce qui est
 * la seule information utile à qui s'est trompé.</p>
 */
public class TypeFichierRefuseException extends RuntimeException {

    public TypeFichierRefuseException(String typesAdmis) {
        super("Format de fichier non accepté. Formats admis : " + typesAdmis + ".");
    }
}
