package be.autoservplus.communication.service;

/**
 * Fichier joint à un courriel transactionnel.
 *
 * <p>Le contenu voyage en <b>octets déjà produits</b> : le module
 * {@code communication} ne sait pas fabriquer un calendrier, pas plus qu'il ne sait
 * fabriquer une facture. C'est ce qui lui évite de dépendre du module
 * {@code reservation}, comme {@link DetailsRdvCourriel} lui évite de dépendre de
 * l'entité {@code Rdv}.</p>
 *
 * <p><b>Pourquoi une pièce jointe ici, alors que la facture est un lien ?</b> Les
 * deux documents n'ont pas la même nature. Une facture est une pièce comptable
 * nominative : la lier oblige à s'authentifier pour la lire, et évite qu'elle
 * dorme dans la boîte aux lettres du destinataire pendant sept ans. Un fichier
 * d'agenda n'a de valeur qu'au moment où il arrive, il ne contient rien que le
 * membre ne sache déjà, et surtout il ne rend service que joint : un lien de
 * téléchargement ouvert dans un navigateur de téléphone n'atteint pas
 * l'application de calendrier.</p>
 *
 * @param nomFichier nom proposé au destinataire, extension comprise.
 * @param typeMime   type MIME déclaré (par exemple {@code text/calendar}).
 * @param contenu    octets du fichier.
 */
public record PieceJointeCourriel(String nomFichier, String typeMime, byte[] contenu) {

    /** Taille du fichier, la seule chose qu'une implémentation de développement puisse journaliser utilement. */
    public int tailleOctets() {
        return contenu == null ? 0 : contenu.length;
    }
}
