package be.autoservplus.vente.service;

import be.autoservplus.vente.domain.StatutPaiement;

/**
 * Ce qu'une relecture du statut chez le prestataire a constaté, et ce qu'elle a
 * change. Destiné au JOURNAL, pas à un écran : aucune de ces valeurs n'est traduite,
 * aucune ne s'affiche à un membre.
 *
 * <p><b>Pourquoi la méthode qui relit rend cette information au lieu de la
 * journaliser elle-même.</b> Le même traitement idempotent est déclenché par deux
 * événements distincts (le retour du membre depuis la page du prestataire, et la
 * notification serveur a serveur) et la documentation de déploiement demande de les
 * voir arriver « tour a tour ». Une ligne écrite au fond du service serait identique
 * dans les deux cas et ne permettrait pas de les distinguer. Ce sont donc les deux
 * appelants qui rédigent la leur, avec le même constat.</p>
 *
 * <p>Le statut seul ne suffirait pas à montrer l'idempotence promise : deux « paye »
 * de suite ne disent pas si la seconde relecture a émis une seconde facture. C'est
 * {@link Effet} qui répond, et c'est la moitie interessante de la ligne.</p>
 *
 * @param statutRelu statut authentique rapporte par le prestataire, jamais déduit
 *                   d'une requête entrante
 * @param effet      ce que ce constat a changé dans la base, ou n'a pas changé
 */
public record IssueRelecture(StatutPaiement statutRelu, Effet effet) {

    /** Ce que la relecture a changé. Les libellés sont ceux qui partent au journal. */
    public enum Effet {

        /** Transition réelle : la commande passe PAYEE, la facture est émise. */
        FACTURE_EMISE("commande passee PAYEE, facture emise"),

        /**
         * Constat déjà fait : rejeu d'une notification sur une commande déjà payée,
         * ou sur un encaissement déjà enregistre après l'annulation de sa commande.
         */
        DEJA_TRAITE("deja traite, aucune ecriture"),

        /**
         * Encaissement constaté sur une commande déjà annulée : enregistré, signalé au
         * garage, à rembourser depuis le back-office.
         */
        ENCAISSE_APRES_ANNULATION("encaisse sur une commande annulee, a rembourser"),

        /** Échec ou expiration de CETTE tentative. La commande reste payable. */
        TENTATIVE_CLOSE("tentative close, la commande reste payable"),

        /** Le paiement n'a pas encore abouti, et peut encore aboutir. */
        EN_ATTENTE("paiement toujours en cours"),

        /**
         * Un remboursement accepte a échoué chez le prestataire : le paiement n'est plus
         * rembourse, le garage et le client sont prévenus, le virement est ouvert (V1003).
         */
        REMBOURSEMENT_NON_ABOUTI("remboursement non abouti, a rembourser par virement");

        private final String libelle;

        Effet(String libelle) {
            this.libelle = libelle;
        }

        public String libelle() {
            return libelle;
        }
    }
}
