package be.autoservplus.journal.service.dto;

import java.time.LocalDateTime;

/**
 * Une ligne du journal d'audit (BL-7).
 *
 * <p>Forme commune aux deux sources historisées du projet, les modifications de catalogue
 * (V25) et les transitions d'intervention (V23), qui ne partagent aucune colonne au-delà
 * de l'horodatage et de l'auteur. Les rapprocher dans un DTO unique est ce qui permet
 * un écran unique, trie chronologiquement.</p>
 *
 * <p>{@code acteur} est un nom lisible, jamais une entité ni une adresse : le journal
 * dit qui a agi, il n'est pas un annuaire. Il vaut {@code null} quand l'auteur n'est
 * pas identifiable : compte anonymise depuis (F23) ou écriture système.</p>
 *
 * @param type   source de la ligne, sert de clé i18n et de valeur de filtre
 * @param cible  objet touché, sous une forme reconnaissable par le garage
 * @param detail ce qui a changé, déjà composé
 */
public record EntreeJournal(
        LocalDateTime date,
        String type,
        String acteur,
        String cible,
        String detail,
        /** Page de la cible, ou {@code null} si elle n'en a plus (article supprimé). */
        String lien) {

    /** Type des modifications de catalogue (table {@code historique_modification_catalogue}). */
    public static final String TYPE_CATALOGUE = "CATALOGUE";

    /** Type des transitions d'intervention (table {@code historique_statut_intervention}). */
    public static final String TYPE_INTERVENTION = "INTERVENTION";

    /**
     * Type des remboursements d'un paiement reçu sur une commande annulée, lus sur la
     * ligne du paiement (colonnes de V64).
     */
    public static final String TYPE_REMBOURSEMENT = "REMBOURSEMENT";

    /**
     * Type des encaissements d'une facture d'atelier et de leurs annulations, lus sur la
     * ligne de l'encaissement (V75) : enregistrement par {@code created_at} et
     * {@code created_by}, annulation par {@code annule_le} et {@code annule_par}.
     */
    public static final String TYPE_ENCAISSEMENT = "ENCAISSEMENT";

    /**
     * Type des changements de pièces incluses d'une intervention (table
     * {@code historique_piece_incluse}, V77) : copie de la composition, ajout, modification
     * et retrait.
     */
    public static final String TYPE_PIECE_INCLUSE = "PIECE_INCLUSE";

    /**
     * Type des créations et des révocations de clés d'API, lues sur la ligne de la clé,
     * immuable depuis V86 : création par {@code created_at} et {@code created_by},
     * révocation par {@code revoquee_le} et {@code revoquee_par}. L'entrée montre le début
     * de la clé et ses portées, jamais la clé, que la base ne connaît pas.
     */
    public static final String TYPE_CLEF_API = "CLEF_API";

    public boolean acteurConnu() {
        return acteur != null && !acteur.isBlank();
    }
}
