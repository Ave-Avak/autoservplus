package be.autoservplus.reservation.domain;

import be.autoservplus.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.SQLRestriction;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Créneau retenu pour un client le temps de payer sa commande (V993).
 *
 * <p>Née au clic sur « Commande avec obligation de paiement », la retenue sort le créneau
 * des disponibilités des autres clients. Elle devient le rendez-vous au paiement reçu, ou
 * cesse de compter à son expiration. Sa durée couvre la plus longue vie d'un paiement ouvert
 * chez Mollie parmi les moyens proposés : un client qui paie dans le délai de Mollie
 * retrouve toujours son créneau.</p>
 *
 * <p>Commande, véhicule, client et poste sont tenus par leur identifiant et non par une
 * association : la retenue ne se lit qu'avec les rendez-vous, pour calculer les postes
 * libres, et {@code PosteAtelier.equals} ne reconnaît pas un mandataire Hibernate.</p>
 */
@Entity
@Table(name = "retenue_creneau")
@SQLRestriction("deleted_at IS NULL")
public class RetenueCreneau extends BaseEntity {

    /** Raison pour laquelle une retenue cesse de compter. */
    public enum MotifLiberation {
        /** Le paiement est arrivé, le rendez-vous a pris sa place. */
        PAYEE,
        /** Le délai est passé sans paiement : la commande est annulée, ou la limite haute atteinte. */
        EXPIREE,
        /** Le client a passé une nouvelle commande avant de payer celle-ci. */
        REMPLACEE,
        /** Le paiement est arrivé mais le rendez-vous n'a pas pu être créé. */
        ECHOUEE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    @Column(name = "commande_id", nullable = false, updatable = false)
    private Long commandeId;

    @Column(name = "vehicule_id", nullable = false, updatable = false)
    private Long vehiculeId;

    @Column(name = "membre_id", nullable = false, updatable = false)
    private Long membreId;

    @Column(name = "poste_id", nullable = false, updatable = false)
    private Long posteId;

    @Column(name = "debut", nullable = false, updatable = false)
    private Instant debut;

    @Column(name = "fin", nullable = false, updatable = false)
    private Instant fin;

    @Column(name = "expire_le", nullable = false, updatable = false)
    private Instant expireLe;

    @Column(name = "liberee_le")
    private Instant libereeLe;

    @Enumerated(EnumType.STRING)
    @Column(name = "motif_liberation", length = 20)
    private MotifLiberation motifLiberation;

    protected RetenueCreneau() {
        // requis par JPA
    }

    public RetenueCreneau(Long commandeId, Long vehiculeId, Long membreId, Long posteId,
                          Instant debut, Instant fin, Instant maintenant, Duration duree) {
        this.reference = UUID.randomUUID();
        this.commandeId = Objects.requireNonNull(commandeId, "commandeId");
        this.vehiculeId = Objects.requireNonNull(vehiculeId, "vehiculeId");
        this.membreId = Objects.requireNonNull(membreId, "membreId");
        this.posteId = Objects.requireNonNull(posteId, "posteId");
        this.debut = Objects.requireNonNull(debut, "debut");
        this.fin = Objects.requireNonNull(fin, "fin");
        if (!fin.isAfter(debut)) {
            throw new IllegalArgumentException("La fin doit suivre le début.");
        }
        if (duree.isNegative() || duree.isZero()) {
            throw new IllegalArgumentException("Une retenue dure un temps positif.");
        }
        this.expireLe = maintenant.plus(duree);
    }

    /** La retenue compte encore : ni libérée, ni expirée. */
    public boolean active(Instant maintenant) {
        return libereeLe == null && expireLe.isAfter(maintenant);
    }

    /** Libère la retenue. Une retenue déjà libérée garde sa première raison. */
    public void liberer(MotifLiberation motif, Instant maintenant) {
        if (libereeLe != null) {
            return;
        }
        this.motifLiberation = Objects.requireNonNull(motif, "motif");
        this.libereeLe = maintenant;
    }

    /** Vrai si la retenue occupe ce poste sur cet intervalle, tampon compris. */
    public boolean occupe(Long poste, Instant debutElargi, Instant finElargie) {
        return posteId.equals(poste) && debut.isBefore(finElargie) && fin.isAfter(debutElargi);
    }

    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public Long getCommandeId() { return commandeId; }
    public Long getVehiculeId() { return vehiculeId; }
    public Long getMembreId() { return membreId; }
    public Long getPosteId() { return posteId; }
    public Instant getDebut() { return debut; }
    public Instant getFin() { return fin; }
    public Instant getExpireLe() { return expireLe; }
    public Instant getLibereeLe() { return libereeLe; }
    public MotifLiberation getMotifLiberation() { return motifLiberation; }

    /**
     * Égalité par l'identifiant, lu par l'accesseur et non par le champ : un mandataire
     * Hibernate garde ses champs nuls (voir {@code PosteAtelier.equals}). Une retenue pas
     * encore enregistrée n'est égale qu'à elle-même.
     */
    @Override
    public boolean equals(Object autre) {
        if (this == autre) return true;
        if (!(autre instanceof RetenueCreneau retenue)) return false;
        return getId() != null && getId().equals(retenue.getId());
    }

    /** Constant, pour la raison de {@code PosteAtelier.hashCode} : l'identifiant naît à l'enregistrement. */
    @Override
    public int hashCode() {
        return RetenueCreneau.class.hashCode();
    }
}
