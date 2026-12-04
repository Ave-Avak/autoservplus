package be.autoservplus.facturation.service.dto;

import be.autoservplus.facturation.service.VentilationTva;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Tout ce qu'il faut imprimer sur une facture, et rien d'autre.
 *
 * <p>Le générateur PDF ne voit aucune entité : il reçoit ce document déjà constitué
 * et n'a donc ni contexte de persistance à tenir ouvert, ni association paresseuse à
 * déclencher. Il devient testable sans base ni Spring.</p>
 *
 * <p>{@code locale} est celle du <b>membre</b> (colonne {@code utilisateur.langue}) et
 * non celle du navigateur : une facture est un document contractuel, elle est émise
 * dans la langue du client, pas dans celle de la session qui la télécharge.</p>
 */
public record DocumentFacture(
        String numero,
        Instant dateEmission,
        String numeroCommande,
        Instant datePaiement,
        ClientFacture client,
        List<LigneFacture> lignes,
        VentilationTva ventilation,
        BigDecimal totalHtva,
        BigDecimal totalTva,
        BigDecimal totalTvac,
        Locale locale,
        String numeroIntervention,
        LocalDate echeance,
        String factureCompletee,
        Instant dateFactureCompletee,
        VehiculeDuDocument vehicule) {

    /** Facture d'atelier d'avant V89_2 dont le véhicule n'a pas pu être repris : aucun n'est imprimé. */
    public DocumentFacture(String numero, Instant dateEmission, String numeroCommande, Instant datePaiement,
                           ClientFacture client, List<LigneFacture> lignes, VentilationTva ventilation,
                           BigDecimal totalHtva, BigDecimal totalTva, BigDecimal totalTvac, Locale locale,
                           String numeroIntervention, LocalDate echeance, String factureCompletee,
                           Instant dateFactureCompletee) {
        this(numero, dateEmission, numeroCommande, datePaiement, client, lignes, ventilation, totalHtva,
                totalTva, totalTvac, locale, numeroIntervention, echeance, factureCompletee,
                dateFactureCompletee, null);
    }

    /** Facture d'une commande payée : ni intervention, ni échéance, ni facture complétée. */
    public DocumentFacture(String numero, Instant dateEmission, String numeroCommande, Instant datePaiement,
                           ClientFacture client, List<LigneFacture> lignes, VentilationTva ventilation,
                           BigDecimal totalHtva, BigDecimal totalTva, BigDecimal totalTvac, Locale locale) {
        this(numero, dateEmission, numeroCommande, datePaiement, client, lignes, ventilation, totalHtva,
                totalTva, totalTvac, locale, null, null, null, null, null);
    }

    /** Facture d'atelier : à régler à l'atelier avant son échéance, rien n'est encore payé. */
    public boolean estDAtelier() {
        return numeroIntervention != null;
    }

    /**
     * Coordonnées du client telles qu'elles étaient à l'émission.
     *
     * <p>Le nom arrive <b>composé</b> plutôt qu'en prénom et nom séparés : le document
     * ne les affiche jamais séparément, et un compte anonymisé n'a pas de prénom ni de
     * nom mais un marqueur unique, traduit dans la langue du document (F23). Deux
     * champs auraient forcé à couper ce marqueur en deux.</p>
     */
    public record ClientFacture(
            String nomComplet,
            String rue,
            String numeroRue,
            String codePostal,
            String localite,
            String pays) {

        /**
         * Adresse sur une ligne, ou {@code null} si le membre n'en a pas renseigné :
         * les colonnes d'adresse sont nullables en base, et une facture doit sortir
         * même pour un client qui n'a jamais complété son profil.
         */
        public String adresseLisible() {
            if (rue == null || codePostal == null || localite == null) {
                return null;
            }
            return "%s %s, %s %s".formatted(rue, numeroRue == null ? "" : numeroRue,
                    codePostal, localite).replace("  ", " ");
        }
    }

    /**
     * Une ligne facturée, aux valeurs figées à la commande : le prix unitaire hors TVA et le
     * taux qu'exige la facture, et le total taxe comprise que le client a payé. La base
     * imposable n'existe que par taux, à la ventilation.
     */
    /**
     * @param quantite      rédigée dans la langue du document : « 2 » pour une pièce ou un
     *                      forfait, « 1,5 h » pour des heures de main-d'œuvre
     * @param mentionPieces clé de la mention du choix des pièces, traduite dans la langue du
     *                      document à l'impression, {@code null} sans choix proposé
     * @param vehicule      véhicule de la prestation, figé sur la ligne à la conclusion de la
     *                      commande, {@code null} pour une pièce et pour une ligne d'atelier,
     *                      dont le véhicule est celui du document
     */
    public record LigneFacture(
            String libelle,
            String quantite,
            BigDecimal prixUnitaireHtva,
            BigDecimal tauxTva,
            BigDecimal totalTvac,
            String mentionPieces,
            VehiculeDeLaLigne vehicule) {

        /** Ligne d'atelier, à la quantité déjà rédigée. */
        public LigneFacture(String libelle, String quantite, BigDecimal prixUnitaireHtva, BigDecimal tauxTva,
                            BigDecimal totalTvac, String mentionPieces) {
            this(libelle, quantite, prixUnitaireHtva, tauxTva, totalTvac, mentionPieces, null);
        }

        /** Ligne à quantité entière, celle d'une commande. */
        public LigneFacture(String libelle, int quantite, BigDecimal prixUnitaireHtva, BigDecimal tauxTva,
                            BigDecimal totalTvac, String mentionPieces) {
            this(libelle, String.valueOf(quantite), prixUnitaireHtva, tauxTva, totalTvac, mentionPieces, null);
        }

        /** Ligne de prestation d'une commande, avec le véhicule qu'elle désigne. */
        public LigneFacture(String libelle, int quantite, BigDecimal prixUnitaireHtva, BigDecimal tauxTva,
                            BigDecimal totalTvac, String mentionPieces, VehiculeDeLaLigne vehicule) {
            this(libelle, String.valueOf(quantite), prixUnitaireHtva, tauxTva, totalTvac, mentionPieces,
                    vehicule);
        }
    }

    /**
     * Véhicule d'une facture d'atelier, figé à l'émission (arrêté royal du 30 septembre 2004,
     * art. 1). La note de crédit qui annule la facture le reprend tel quel.
     *
     * @param plaque      plaque d'immatriculation
     * @param chassis     numéro de châssis, {@code null} sur une facture d'avant V89_2
     * @param kilometrage kilométrage relevé à la clôture, {@code null} sur une facture d'avant V89_2
     */
    public record VehiculeDuDocument(String plaque, String chassis, Integer kilometrage) {
    }

    /**
     * Véhicule d'une prestation commandée, tel qu'il s'imprime sous son libellé.
     *
     * @param plaque  plaque d'immatriculation
     * @param chassis numéro de châssis, ou {@code null} s'il n'était pas connu à la commande
     */
    public record VehiculeDeLaLigne(String plaque, String chassis) {
    }
}
