package be.autoservplus.api.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Création déjà faite par l'API sous une clé d'idempotence (V87) : ce qu'il faut pour
 * rendre la même réponse à un renvoi, et pour refuser la même clé sur un autre contenu.
 * Écrite une fois, jamais modifiée.
 */
@Entity
@Table(name = "idempotence_api")
public class IdempotenceApi {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "clef_reference", nullable = false, updatable = false)
    private UUID clefReference;

    @Column(name = "cle", nullable = false, updatable = false)
    private UUID cle;

    @Column(name = "empreinte_requete", nullable = false, length = 64, updatable = false)
    private String empreinteRequete;

    @Column(name = "reference_ressource", nullable = false, updatable = false)
    private UUID referenceRessource;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected IdempotenceApi() {
        // requis par JPA
    }

    public IdempotenceApi(UUID clefReference, UUID cle, String empreinteRequete, UUID referenceRessource,
                          Instant maintenant) {
        this.clefReference = Objects.requireNonNull(clefReference, "clefReference");
        this.cle = Objects.requireNonNull(cle, "cle");
        this.empreinteRequete = Objects.requireNonNull(empreinteRequete, "empreinteRequete");
        this.referenceRessource = Objects.requireNonNull(referenceRessource, "referenceRessource");
        this.createdAt = Objects.requireNonNull(maintenant, "maintenant");
    }

    public boolean memeRequete(String empreinte) {
        return empreinteRequete.equals(empreinte);
    }

    public UUID getReferenceRessource() { return referenceRessource; }
}
