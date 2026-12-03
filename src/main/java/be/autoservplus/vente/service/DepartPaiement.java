package be.autoservplus.vente.service;

import java.time.Instant;
import java.util.Objects;

/**
 * Ce que produit le geste « payer » d'un membre (F14) : une page de paiement où
 * l'envoyer, ou la raison pour laquelle il n'y en a pas.
 *
 * <p>Seule {@link Issue#REDIRECTION} porte une adresse. Les autres issues
 * ramènent le membre à sa commande avec un message : aucune ne crée de paiement.</p>
 *
 * @param issue               ce que le contrôleur doit faire du membre
 * @param urlRedirection      page de paiement, tentative reprise ou nouvelle, ou
 *                            {@code null} hors {@link Issue#REDIRECTION}
 * @param ouverteJusquA       moment où le prestataire fermera la tentative qui bloque, pour
 *                            {@link Issue#TENTATIVE_OUVERTE} seulement, ou {@code null}
 *                            s'il ne le dit pas
 * @param fermeeAvantEcheance la tentative qui bloque sera fermée avant l'échéance de
 *                            paiement de la commande : le membre pourra alors relancer un
 *                            paiement. Faux, la commande sera annulée avant (RM-21)
 */
public record DepartPaiement(Issue issue, String urlRedirection, Instant ouverteJusquA,
                             boolean fermeeAvantEcheance) {

    public enum Issue {
        /** Page de paiement d'une tentative reprise ou nouvelle. */
        REDIRECTION,
        /** La relecture de la tentative ouverte a constaté l'encaissement. */
        DEJA_PAYEE,
        /**
         * Une tentative est en cours de traitement chez le prestataire, sans page de
         * paiement (virement, autorisation de carte). Une seconde tentative pourrait
         * encaisser deux fois.
         */
        EN_COURS,
        /**
         * Une tentative est restée ouverte chez le prestataire et aucune page n'y ramène :
         * ni la relecture ni la tentative n'en portent. Elle ne peut être ni reprise ni
         * doublée, et bloque jusqu'à ce que le prestataire la ferme.
         */
        TENTATIVE_OUVERTE,
        /** Un autre geste du membre vient d'ouvrir une tentative pour la même commande. */
        TENTATIVE_CONCURRENTE,
        /**
         * L'échéance de paiement est passée et aucune tentative n'est à finir : la
         * commande va être annulée, aucune tentative n'est plus créée (RM-21).
         */
        DELAI_DEPASSE
    }

    public DepartPaiement {
        Objects.requireNonNull(issue, "issue");
        if ((issue == Issue.REDIRECTION) != (urlRedirection != null)) {
            throw new IllegalArgumentException(
                    "Une adresse accompagne la redirection, et elle seule.");
        }
        if (issue != Issue.TENTATIVE_OUVERTE && (ouverteJusquA != null || fermeeAvantEcheance)) {
            throw new IllegalArgumentException(
                    "Seule une tentative restée ouverte porte une expiration.");
        }
    }

    public static DepartPaiement vers(String urlRedirection) {
        return new DepartPaiement(Issue.REDIRECTION,
                Objects.requireNonNull(urlRedirection, "urlRedirection"), null, false);
    }

    public static DepartPaiement sans(Issue issue) {
        return new DepartPaiement(issue, null, null, false);
    }

    /**
     * @param ouverteJusquA       expiration annoncée par le prestataire, ou {@code null}
     * @param fermeeAvantEcheance voir le composant du même nom, toujours faux sans expiration
     */
    public static DepartPaiement tentativeOuverte(Instant ouverteJusquA, boolean fermeeAvantEcheance) {
        return new DepartPaiement(Issue.TENTATIVE_OUVERTE, null, ouverteJusquA,
                ouverteJusquA != null && fermeeAvantEcheance);
    }
}
