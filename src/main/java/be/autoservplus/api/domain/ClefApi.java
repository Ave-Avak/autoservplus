package be.autoservplus.api.domain;

import be.autoservplus.common.entity.BaseEntity;
import jakarta.persistence.*;
import org.hibernate.annotations.SQLRestriction;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Clé d'API qui ouvre l'écriture du catalogue (D1, Q-S-8).
 *
 * <p>La clé en clair n'est montrée qu'une fois, à la création. La ligne n'en garde que
 * l'empreinte SHA-256 et le préfixe affichable. SHA-256 et non BCrypt comme les mots de
 * passe : la clé porte plus de 200 bits tirés au hasard, aucune attaque par dictionnaire ne
 * la vise, et l'empreinte doit se retrouver par égalité à chaque requête, ce qu'un sel
 * interdirait.</p>
 *
 * <p><b>Jamais supprimée</b> : une clé révoquée garde sa ligne, trace de son usage, comme un
 * code de secours consommé. Révoquer deux fois garde la première date et le premier
 * auteur : deux administrateurs qui retirent la même clé à la fois ne sont pas une
 * erreur.</p>
 *
 * <p>Le journal d'audit lit cette ligne, sans table d'historique : libellé, empreinte,
 * préfixe, portées et jeton de création ne changent plus après l'insertion, et la base le
 * refuse elle aussi (V86).</p>
 */
@Entity
@Table(name = "clef_api")
@SQLRestriction("deleted_at IS NULL")
public class ClefApi extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    @Column(name = "libelle", nullable = false, length = 120, updatable = false)
    private String libelle;

    @Column(name = "clef_hachee", nullable = false, length = 64, updatable = false)
    private String empreinte;

    @Column(name = "prefixe", nullable = false, length = 16, updatable = false)
    private String prefixe;

    @Column(name = "quota_minute", nullable = false)
    private int quotaMinute;

    @Column(name = "portee_ecriture", nullable = false, updatable = false)
    private boolean porteeEcriture;

    @Column(name = "portee_suppression", nullable = false, updatable = false)
    private boolean porteeSuppression;

    @Column(name = "actif", nullable = false)
    private boolean actif = true;

    @Column(name = "date_expiration")
    private Instant dateExpiration;

    @Column(name = "revoquee_le")
    private Instant revoqueeLe;

    @Column(name = "revoquee_par", length = 120)
    private String revoqueePar;

    /** Jeton du formulaire de création : son unicité en base refuse un second envoi. */
    @Column(name = "jeton_creation", nullable = false, updatable = false)
    private UUID jetonCreation;

    @Column(name = "derniere_utilisation")
    private Instant derniereUtilisation;

    protected ClefApi() {
        // requis par JPA
    }

    public ClefApi(String libelle, String empreinte, String prefixe, int quotaMinute,
                   Set<PorteeClefApi> portees, Instant dateExpiration, UUID jetonCreation) {
        if (libelle == null || libelle.isBlank()) {
            throw new IllegalArgumentException("libellé requis");
        }
        if (quotaMinute <= 0) {
            throw new IllegalArgumentException("quota par minute strictement positif");
        }
        if (portees == null || portees.isEmpty()) {
            throw new IllegalArgumentException("au moins une portée : une clé sans portée n'ouvrirait rien");
        }
        this.reference = UUID.randomUUID();
        this.libelle = libelle.strip();
        this.empreinte = Objects.requireNonNull(empreinte, "empreinte");
        this.prefixe = Objects.requireNonNull(prefixe, "prefixe");
        this.quotaMinute = quotaMinute;
        this.porteeEcriture = portees.contains(PorteeClefApi.ECRITURE);
        this.porteeSuppression = portees.contains(PorteeClefApi.SUPPRESSION);
        this.dateExpiration = dateExpiration;
        this.jetonCreation = Objects.requireNonNull(jetonCreation, "jetonCreation");
    }

    /** Ni révoquée ni expirée. */
    public boolean estUtilisable(Instant maintenant) {
        return actif && (dateExpiration == null || maintenant.isBefore(dateExpiration));
    }

    public boolean autorise(PorteeClefApi portee) {
        return portees().contains(portee);
    }

    public Set<PorteeClefApi> portees() {
        Set<PorteeClefApi> portees = EnumSet.noneOf(PorteeClefApi.class);
        if (porteeEcriture) {
            portees.add(PorteeClefApi.ECRITURE);
        }
        if (porteeSuppression) {
            portees.add(PorteeClefApi.SUPPRESSION);
        }
        return portees;
    }

    /** @param auteur adresse de l'administrateur, lue par le journal d'audit */
    public void revoquer(Instant maintenant, String auteur) {
        Objects.requireNonNull(maintenant, "maintenant");
        Objects.requireNonNull(auteur, "auteur");
        if (revoqueeLe == null) {
            this.revoqueeLe = maintenant;
            this.revoqueePar = auteur;
            this.actif = false;
        }
    }

    public void noterUtilisation(Instant maintenant) {
        this.derniereUtilisation = Objects.requireNonNull(maintenant, "maintenant");
    }

    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public String getLibelle() { return libelle; }
    public String getEmpreinte() { return empreinte; }
    public String getPrefixe() { return prefixe; }
    public int getQuotaMinute() { return quotaMinute; }
    public boolean isActif() { return actif; }
    public Instant getDateExpiration() { return dateExpiration; }
    public Instant getRevoqueeLe() { return revoqueeLe; }
    public String getRevoqueePar() { return revoqueePar; }
    public UUID getJetonCreation() { return jetonCreation; }
    public Instant getDerniereUtilisation() { return derniereUtilisation; }
}
