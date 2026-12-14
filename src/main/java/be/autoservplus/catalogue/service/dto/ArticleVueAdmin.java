package be.autoservplus.catalogue.service.dto;

import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.Traductions;
import be.autoservplus.reservation.service.support.FormatageRdv;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Vue back-office d'un élément du catalogue.
 *
 * <p>Contrairement a {@link ArticleVue}, destinée au visiteur, cette vue expose
 * l'état d'administration : le drapeau {@code actif} brut (et non la disponibilité
 * commerciale), le stock et le seuil d'alerte, ainsi que tous les champs nécessaires
 * au pré-remplissage du formulaire de modification. Les champs sans objet pour un
 * type d'article ({@code dureeMinutes} d'une pièce, {@code quantiteStock} d'une
 * prestation) valent {@code null}. {@code unite} vaut {@code FORFAIT} ou {@code HEURE} pour une
 * prestation, {@code null} pour une pièce.</p>
 */
public record ArticleVueAdmin(
        UUID reference,
        String identifiant,
        String libelle,
        String description,
        String categorieCode,
        String categorieLibelle,
        BigDecimal prixHtva,
        BigDecimal prixTvac,
        BigDecimal tauxTva,
        Integer dureeMinutes,
        String marque,
        Integer quantiteStock,
        Integer seuilAlerte,
        boolean actif,
        Traductions traductions,
        String unite,
        BigDecimal prixPoseSeuleHtva,
        BigDecimal prixPoseSeuleTvac,
        Rayon rayon) {

    /** Un article sans aucune traduction. */
    public ArticleVueAdmin(UUID reference, String identifiant, String libelle, String description,
                           String categorieCode, String categorieLibelle, BigDecimal prixHtva, BigDecimal prixTvac,
                           BigDecimal tauxTva, Integer dureeMinutes, String marque, Integer quantiteStock,
                           Integer seuilAlerte, boolean actif) {
        this(reference, identifiant, libelle, description, categorieCode, categorieLibelle, prixHtva, prixTvac,
                tauxTva, dureeMinutes, marque, quantiteStock, seuilAlerte, actif, Traductions.aucune(), null,
                null, null, null);
    }

    /** Prix HTVA dans la langue de l'écran, comme les factures : « 48,76 € » en français et en néerlandais. */
    public String prixHtvaLisible() {
        return FormatageRdv.eurosEcran(prixHtva);
    }

    /** Taux sans décimales nulles : « 21 % » et non « 21.00 % ». */
    public String tauxTvaLisible() {
        return FormatageRdv.pourcentage(tauxTva);
    }

    /** Prestation facturée à l'heure : « /h » au lieu d'une durée. */
    public boolean aLHeure() {
        return "HEURE".equals(unite);
    }

    /** Vrai quand le libellé existe en néerlandais et en anglais : sinon le site l'affiche en français. */
    public boolean traduit() {
        return traductions.libelleComplet();
    }

    public static ArticleVueAdmin de(Prestation prestation) {
        return new ArticleVueAdmin(
                prestation.getReference(),
                prestation.getCode(),
                prestation.getLibelle(),
                prestation.getDescription(),
                prestation.getCategorie().getCode(),
                prestation.getCategorie().getLibelle(),
                prestation.getPrixHtva(),
                prestation.prixTvac(),
                prestation.getTauxTva(),
                prestation.getDureeMinutes(),
                null,
                null,
                null,
                prestation.isActif(),
                prestation.getTraductions(),
                prestation.getUnite().name(),
                prestation.getPrixPoseSeuleHtva(),
                prestation.prixPoseSeuleTvac(),
                null);
    }

    public static ArticleVueAdmin de(Piece piece) {
        return new ArticleVueAdmin(
                piece.getReference(),
                piece.getReferenceFabricant(),
                piece.getLibelle(),
                piece.getDescription(),
                piece.getCategorie().getCode(),
                piece.getCategorie().getLibelle(),
                piece.getPrixHtva(),
                piece.prixTvac(),
                piece.getTauxTva(),
                null,
                piece.getMarque(),
                piece.getQuantiteStock(),
                piece.getSeuilAlerte(),
                piece.isActif(),
                piece.getTraductions(),
                null,
                null,
                null,
                piece.getCategorie().getRayon().orElseThrow());
    }
}
