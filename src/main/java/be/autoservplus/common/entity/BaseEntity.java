package be.autoservplus.common.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;

/**
 * Socle commun à toutes les entités métier.
 *
 * <p>Porte les quatre colonnes d'audit et les deux colonnes de suppression logique.
 * Aucune entité métier n'est supprimée physiquement : les entités concernées filtrent
 * par défaut sur {@code deleted_at IS NULL}.</p>
 */
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class BaseEntity {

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

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by", length = 120)
    private String deletedBy;

    /**
     * Marque l'entité comme supprimée sans la retirer de la base.
     *
     * <p>L'instant vient de l <b>appelant</b>, jamais de {@code Instant.now()} : le
     * projet injecte une {@link java.time.Clock} partout où le temps intervient, pour
     * qu'un test puisse se placer à la date de son choix. Cette méthode faisait
     * exception, et elle était la seule du domaine, {@code Rdv.annulerParLeGarage},
     * {@code Commande.annuler}, {@code Paiement.expirer} et {@code Consentement}
     * reçoivent tous leur instant.</p>
     *
     * <p><b>Paramètre obligatoire et non surcharge de confort</b> : une variante sans
     * instant serait celle qu'on écrirait par reflexe, et elle ramènerait le défaut
     * qu'elle remplace. Ici le compilateur refuse de l'oublier, ce qui vaut mieux
     * qu'un test de garde à entretenir.</p>
     */
    public void marquerSupprime(String auteur, Instant maintenant) {
        this.deletedAt = maintenant;
        this.deletedBy = auteur;
    }

    public boolean estSupprime() {
        return deletedAt != null;
    }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getCreatedBy() { return createdBy; }
    public String getUpdatedBy() { return updatedBy; }
    public Instant getDeletedAt() { return deletedAt; }
    public String getDeletedBy() { return deletedBy; }
}