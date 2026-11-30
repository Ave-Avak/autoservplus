package be.autoservplus.reservation.domain;

import be.autoservplus.identite.domain.Utilisateur;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Abonnement d'un membre à l'agenda de ses rendez-vous (F38), par une adresse à jeton.
 *
 * <p>Seule l'empreinte SHA-256 du jeton est gardée (V81). La révocation est définitive :
 * un abonnement révoqué ne redevient pas actif, le membre en crée un autre, avec un
 * autre jeton. Ni suppression logique ni {@code @Version} : l'état n'a qu'une
 * transition, et l'index partiel de V81 refuse un second abonnement actif.</p>
 */
@Entity
@Table(name = "abonnement_agenda")
@EntityListeners(AuditingEntityListener.class)
public class AbonnementAgenda {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "membre_id", nullable = false, updatable = false)
    private Utilisateur membre;

    @Column(name = "empreinte_jeton", nullable = false, updatable = false, length = 64)
    private String empreinteJeton;

    @Column(name = "revoque_le")
    private Instant revoqueLe;

    /** Écrit par {@code AbonnementAgendaRepository.noterAcces}, jamais par l'entité. */
    @Column(name = "dernier_acces_le", insertable = false, updatable = false)
    private LocalDate dernierAccesLe;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AbonnementAgenda() {
        // requis par JPA
    }

    public AbonnementAgenda(Utilisateur membre, String empreinteJeton) {
        this.reference = UUID.randomUUID();
        this.membre = Objects.requireNonNull(membre);
        this.empreinteJeton = Objects.requireNonNull(empreinteJeton);
    }

    public boolean estActif() {
        return revoqueLe == null;
    }

    /** Sans effet sur un abonnement déjà révoqué : la première date de révocation reste. */
    public void revoquer(Instant maintenant) {
        if (revoqueLe == null) {
            revoqueLe = maintenant;
        }
    }

    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public Utilisateur getMembre() { return membre; }
    public String getEmpreinteJeton() { return empreinteJeton; }
    public Instant getRevoqueLe() { return revoqueLe; }
    public LocalDate getDernierAccesLe() { return dernierAccesLe; }
    public Instant getCreatedAt() { return createdAt; }
}
