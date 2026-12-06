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

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Créneau retenu pour un client le temps de payer sa commande (V993).
 *
 * <p>Née au clic sur « Commande avec obligation de paiement », la retenue sort le créneau
 * des disponibilités des autres clients. Elle n'a pas de minuterie : elle prend fin avec sa
 * commande, dans la même transaction. Payée, elle devient le rendez-vous. Annulée, faute de
 * paiement à l'échéance, à la limite haute ou remplacée par une nouvelle commande du client,
 * elle est libérée. Minuterie propre écartée : entre son expiration et l'annulation de la
 * commande, un autre client pouvait prendre le créneau d'une commande encore payable.</p>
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
        /** Le délai est passé sans paiement : la commande est annulée, à l'échéance ou à la limite haute. */
        EXPIREE,
        /** Le client a passé une nouvelle commande, qui annule celle-ci restée sans paiement. */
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

    @Column(name = "poste_id", nullable = false)
    private Long posteId;

    @Column(name = "debut", nullable = false, updatable = false)
    private Instant debut;

    @Column(name = "fin", nullable = false, updatable = false)
    private Instant fin;

    @Column(name = "liberee_le")
    private Instant libereeLe;

    @Enumerated(EnumType.STRING)
    @Column(name = "motif_liberation", length = 20)
    private MotifLiberation motifLiberation;

    protected RetenueCreneau() {
        // requis par JPA
    }

    public RetenueCreneau(Long commandeId, Long vehiculeId, Long membreId, Long posteId,
                          Instant debut, Instant fin) {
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
    }

    /** La retenue compte encore : sa commande attend son paiement. */
    public boolean active() {
        return libereeLe == null;
    }

    /** Libère la retenue. Une retenue déjà libérée garde sa première raison. */
    public void liberer(MotifLiberation motif, Instant maintenant) {
        if (libereeLe != null) {
            return;
        }
        this.motifLiberation = Objects.requireNonNull(motif, "motif");
        this.libereeLe = maintenant;
    }

    /** La retenue passe sur un autre poste, à la même heure : le sien est désactivé. */
    public void changerDePoste(Long nouveauPoste) {
        this.posteId = Objects.requireNonNull(nouveauPoste, "nouveauPoste");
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
