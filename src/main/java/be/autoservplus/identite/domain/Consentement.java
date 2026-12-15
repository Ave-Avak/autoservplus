package be.autoservplus.identite.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;
import java.util.Objects;

/**
 * Preuve horodatée de l'acceptation d'un document par un utilisateur.
 *
 * <p><b>Append-only</b> : une ligne s'écrit, ne se modifie jamais et ne se
 * supprime jamais. C'est une preuve (pas de soft delete en base, aucun setter
 * ici). Un refus ou un retrait s'exprime par une <i>nouvelle</i> ligne
 * {@code accorde = false}, jamais en retouchant celle-ci : voir la fabrique
 * {@link #decision}, employée par le consentement aux cookies (F25) ou l'on
 * change d'avis autant de fois qu'on veut.</p>
 *
 * <p>Pour les CGV à la commande (F24), il s'agit d'une preuve <b>contractuelle</b> :
 * l'acceptation des conditions exigée avant la vente (exécution du contrat,
 * art. 6.1.b RGPD), pas d'un consentement optionnel : elle conditionne la
 * commande, elle ne se « refuse » pas après coup. L'adresse IP est une donnée
 * personnelle conservée ici pour ce seul usage de preuve : elle ne transite ni
 * par les URL ni par les journaux.</p>
 */
@Entity
@Table(name = "consentement")
@EntityListeners(AuditingEntityListener.class)
public class Consentement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "utilisateur_id", nullable = false, updatable = false)
    private Utilisateur utilisateur;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "type_document", nullable = false, length = 30, updatable = false)
    private TypeDocumentConsentement typeDocument;

    /**
     * Version du document acceptée, figée sur la preuve.
     *
     * <p>Depuis F24 cette valeur n'est plus tirée d'une constante compilée mais
     * <b>résolue en base</b> par {@code VersionsDocumentsService}, et elle désigne une
     * ligne réelle de {@code version_document} dont le texte est archivé langue par
     * langue. C'est ce qui manquait : la colonne existait depuis le socle, mais rien ne
     * reliait le numéro qu'elle porte au texte qu'il designe. Une preuve pouvait dire
     * QU'ON avait accepté, jamais QUOI.</p>
     *
     * <p>Aucune FK vers {@code version_document} : la preuve doit survivre à tout,
     * y compris à une ligne d'archive retirée par erreur. Une contrainte référentielle
     * ferait dépendre l'existence de la preuve de celle du texte, alors que c'est la
     * preuve qui prime.</p>
     */
    @NotNull
    @Column(name = "version_acceptee", nullable = false, length = 20, updatable = false)
    private String versionAcceptee;

    @Column(name = "accorde", nullable = false, updatable = false)
    private boolean accorde;

    @Column(name = "date_consentement", nullable = false, updatable = false)
    private Instant dateConsentement;

    @Column(name = "adresse_ip", length = 45, updatable = false)
    private String adresseIp;

    /**
     * Commande pour laquelle les CGV ont été acceptées ou la renonciation décidée (V52),
     * nulle pour les cookies et pour les CGV acceptées à l'inscription. Un identifiant et non une relation : le consentement relève
     * de l'identité, qui n'a pas à dépendre du module de vente.
     */
    @Column(name = "commande_id", updatable = false)
    private Long commandeId;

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

    protected Consentement() {
        // requis par JPA
    }

    private Consentement(Utilisateur utilisateur, TypeDocumentConsentement typeDocument,
                         String versionAcceptee, boolean accorde, String adresseIp,
                         Instant dateConsentement) {
        this.utilisateur = Objects.requireNonNull(utilisateur, "utilisateur");
        this.typeDocument = Objects.requireNonNull(typeDocument, "typeDocument");
        this.versionAcceptee = Objects.requireNonNull(versionAcceptee, "versionAcceptee");
        this.accorde = accorde;
        this.adresseIp = adresseIp;
        this.dateConsentement = Objects.requireNonNull(dateConsentement, "dateConsentement");
    }

    /**
     * Preuve d'acceptation d'un document. L'instant vient de l'horloge injectée de
     * l'appelant, jamais de {@code Instant.now()}. L'adresse IP peut être absente
     * (colonne nullable) si la requête ne permet pas de la determiner.
     */
    public static Consentement acceptation(Utilisateur utilisateur,
                                           TypeDocumentConsentement typeDocument,
                                           String versionAcceptee,
                                           String adresseIp,
                                           Instant dateConsentement) {
        return decision(utilisateur, typeDocument, versionAcceptee, true,
                adresseIp, dateConsentement);
    }

    /**
     * Preuve d'un choix, accordé ou refusé (F25).
     *
     * <p>Distincte de {@link #acceptation} parce que les deux issues sont ici
     * legitimes et doivent toutes deux se prouver : démontrer qu'un consentement a
     * été recueilli suppose de pouvoir montrer aussi bien le oui que le non, faute
     * de quoi l'absence de ligne resterait ambiguë, refus explicite ou visiteur
     * jamais interrogé ? Un refus s'enregistre donc, il ne s'omet pas.</p>
     */
    public static Consentement decision(Utilisateur utilisateur,
                                        TypeDocumentConsentement typeDocument,
                                        String versionAcceptee,
                                        boolean accorde,
                                        String adresseIp,
                                        Instant dateConsentement) {
        return new Consentement(utilisateur, typeDocument, versionAcceptee, accorde,
                adresseIp, dateConsentement);
    }

    /**
     * Rattache le consentement à la commande pour laquelle il est donné, avant son
     * enregistrement. Le lien est une preuve : il ne se pose qu'une fois et ne change
     * plus, comme le reste de la ligne.
     */
    public Consentement pourLaCommande(Long idCommande) {
        if (this.commandeId != null) {
            throw new IllegalStateException("Le consentement est déjà rattaché à une commande.");
        }
        this.commandeId = Objects.requireNonNull(idCommande, "idCommande");
        return this;
    }

    public Long getId() { return id; }
    public Long getCommandeId() { return commandeId; }
    public Utilisateur getUtilisateur() { return utilisateur; }
    public TypeDocumentConsentement getTypeDocument() { return typeDocument; }
    public String getVersionAcceptee() { return versionAcceptee; }
    public boolean isAccorde() { return accorde; }
    public Instant getDateConsentement() { return dateConsentement; }
    public String getAdresseIp() { return adresseIp; }

    @Override
    public boolean equals(Object autre) {
        if (this == autre) return true;
        if (!(autre instanceof Consentement consentement)) return false;
        // Par l'accesseur : l'autre objet peut être un mandataire Hibernate, dont les champs restent nuls.
        return id != null && id.equals(consentement.getId());
    }

    @Override
    public int hashCode() {
        return Consentement.class.hashCode();
    }
}
