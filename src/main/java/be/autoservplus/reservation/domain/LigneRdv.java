package be.autoservplus.reservation.domain;

import be.autoservplus.common.montant.CalculTva;
import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.catalogue.domain.ChoixPiecesRefuseException;
import be.autoservplus.catalogue.domain.ConvertisseurChoixPieces;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.PrestationALHeureRefuseeException;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Prestation retenue dans un rendez-vous, au prix en vigueur lors de la réservation.
 *
 * <p>Le prix unitaire et le taux de taxe sont recopiés depuis le catalogue au moment de
 * la demande. Une hausse tarifaire ultérieure ne modifie donc pas un rendez-vous déjà
 * pris : le client paie le prix qui lui a été annoncé, conformément au Livre VI du Code
 * de droit economique. Sans cette recopie, la facture serait recalculée au tarif du jour
 * de l'intervention.</p>
 *
 * <p>La table ne comporte pas de colonnes de suppression logique : une ligne n'existe
 * que par son rendez-vous, dont l'annulation est portée par le statut.</p>
 */
@Entity
@Table(name = "rdv_service")
@EntityListeners(AuditingEntityListener.class)
public class LigneRdv {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rdv_id", nullable = false)
    private Rdv rdv;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_id", nullable = false)
    private Prestation prestation;

    @Column(name = "quantite", nullable = false)
    private short quantite = 1;

    @Column(name = "prix_unitaire_htva", nullable = false, precision = 10, scale = 2)
    private BigDecimal prixUnitaireHtva;

    @Column(name = "taux_tva", nullable = false, precision = 5, scale = 2)
    private BigDecimal tauxTva;

    /** Figé avec le prix, nul quand la prestation ne proposait pas de choix (V77). */
    @Convert(converter = ConvertisseurChoixPieces.class)
    @Column(name = "pieces_client", updatable = false)
    private ChoixPieces choixPieces;

    /**
     * Ligne de commande payée que cette ligne exécute (V82), ou {@code null} pour une
     * prestation réservée sans paiement en ligne. Un identifiant et non une association :
     * le module de réservation ne dépend pas de celui de la vente, qui dépend de lui.
     */
    @Column(name = "ligne_panier_id", updatable = false)
    private Long ligneCommandeId;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @CreatedBy
    @Column(name = "created_by", length = 120, updatable = false)
    private String createdBy;

    @LastModifiedBy
    @Column(name = "updated_by", length = 120)
    private String updatedBy;

    protected LigneRdv() {
        // requis par JPA
    }

    /**
     * @param choix choix des pièces, {@code null} quand la prestation n'en propose pas
     * @throws PrestationALHeureRefuseeException prestation à l'heure, qui ne se réserve pas (Q-H-36)
     * @throws ChoixPiecesRefuseException choix absent alors qu'il est proposé, ou l'inverse
     */
    LigneRdv(Rdv rdv, Prestation prestation, short quantite, ChoixPieces choix) {
        this(rdv, prestation, quantite, prestation.prixHtvaPour(choix), prestation.getTauxTva(), choix, null);
    }

    /**
     * Ligne qui exécute une prestation payée en ligne : quantité, prix, taux et choix des
     * pièces sont ceux de la commande, jamais ceux du catalogue du jour. Une prestation
     * retirée ou dont le prix a changé depuis l'achat se planifie ainsi au prix payé.
     */
    LigneRdv(Rdv rdv, Rdv.LignePayee payee) {
        this(rdv, payee.prestation(), payee.quantite(), payee.prixUnitaireHtva(), payee.tauxTva(),
                payee.choix(), payee.ligneCommandeId());
    }

    private LigneRdv(Rdv rdv, Prestation prestation, short quantite, BigDecimal prixUnitaireHtva,
                     BigDecimal tauxTva, ChoixPieces choix, Long ligneCommandeId) {
        this.rdv = Objects.requireNonNull(rdv, "rdv");
        this.prestation = Objects.requireNonNull(prestation, "prestation");
        if (prestation.estALHeure()) {
            throw new PrestationALHeureRefuseeException(prestation.getLibelle());
        }
        if (quantite < 1) {
            throw new IllegalArgumentException("La quantite doit valoir au moins 1.");
        }
        this.quantite = quantite;
        this.prixUnitaireHtva = Objects.requireNonNull(prixUnitaireHtva, "prixUnitaireHtva");
        this.choixPieces = choix;
        this.tauxTva = Objects.requireNonNull(tauxTva, "tauxTva");
        this.ligneCommandeId = ligneCommandeId;
    }

    /** La prestation est déjà payée en ligne : la facture d'atelier ne la reprendra pas. */
    public boolean estPayeeEnLigne() {
        return ligneCommandeId != null;
    }

    /** Ligne de commande payée que cette ligne exécute, ou {@code null}. */
    public Long getLigneCommandeId() { return ligneCommandeId; }

    public BigDecimal totalHtva() {
        return prixUnitaireHtva.multiply(BigDecimal.valueOf(quantite)).setScale(2, RoundingMode.HALF_UP);
    }

    /** Total taxe comprise, au prix et au taux figés à la réservation (RM-30) : prix unitaire affiché fois quantité. */
    public BigDecimal totalTvac() {
        return CalculTva.totalTvac(prixUnitaireHtva, tauxTva, quantite);
    }

    public int dureeMinutes() {
        return prestation.getDureeMinutes() * quantite;
    }

    public Long getId() { return id; }
    public Rdv getRdv() { return rdv; }
    public Prestation getPrestation() { return prestation; }
    public short getQuantite() { return quantite; }
    public BigDecimal getPrixUnitaireHtva() { return prixUnitaireHtva; }
    public BigDecimal getTauxTva() { return tauxTva; }
    public Optional<ChoixPieces> getChoixPieces() { return Optional.ofNullable(choixPieces); }

    @Override
    public boolean equals(Object autre) {
        if (this == autre) return true;
        if (!(autre instanceof LigneRdv ligne)) return false;
        // Par l'accesseur : l'autre objet peut être un mandataire Hibernate, dont les champs restent nuls.
        return id != null && id.equals(ligne.getId());
    }

    @Override
    public int hashCode() {
        return LigneRdv.class.hashCode();
    }
}