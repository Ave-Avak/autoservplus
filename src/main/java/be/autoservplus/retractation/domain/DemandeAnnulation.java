package be.autoservplus.retractation.domain;

import be.autoservplus.common.entity.BaseEntity;
import be.autoservplus.facturation.domain.Avoir;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.vente.domain.Commande;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.validation.constraints.NotNull;
import org.hibernate.annotations.SQLRestriction;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Demande de rétractation d'une commande de marchandises (F30, RM-23), tranchée par
 * l'administrateur.
 *
 * <p><b>Pourquoi deux temps.</b> Le contrôle automatique sait vérifier ce que le
 * système connaît : la commande appartient bien au demandeur, elle est payée, les
 * quatorze jours légaux courent encore, aucune demande n'est déjà pendante. Il ne
 * sait rien de l'état physique de la pièce : montée sur le véhicule, déballée,
 * abîmée. Ce constat appartient à l'atelier, et c'est lui qui fonde les exceptions
 * légales au droit de rétractation. La demande porte donc la part automatisable de
 * la décision et laisse l'autre à un humain, qui peut refuser avec motif.</p>
 *
 * <p><b>Machine a états dans l'entité</b>, comme partout dans le projet : seules
 * {@code EN_ATTENTE -> VALIDEE} et {@code EN_ATTENTE -> REFUSEE} passent, et la garde
 * vit ici plutôt que dans le service. Un second appelant (reprise, tache planifiée,
 * test) ne peut pas la contourner en oubliant de la recopier.</p>
 *
 * <p><b>Validation et avoir posés d'un seul geste</b> ({@link #valider}) : la base
 * exige par {@code ck_demande_annulation_avoir} qu'une demande validée porte son
 * avoir. Transitionner d'abord puis rattacher l'avoir ensuite produirait, entre les
 * deux écritures, un état que le CHECK refuse. L'invariant impose donc une seule
 * mutation, pas deux.</p>
 *
 * <p>{@code @Version} : la validation est une ressource critique concurrente. Un
 * double-clic de l'administrateur, ou deux administrateurs sur le même dossier,
 * rembourseraient deux fois. Le verrou optimiste fait perdre le second, avant même
 * que l'index unique de l'avoir n'ait à trancher.</p>
 *
 * <p><b>Périmètre V1 : annulation totale.</b> Aucune ligne n'est désignée. La
 * demande porte sur la commande entière. L'annulation partielle par ligne (V2)
 * ajoutera une table de lignes et devra lever l'unicité {@code uq_avoir_facture}.</p>
 */
@Entity
@Table(name = "demande_annulation")
@SQLRestriction("deleted_at IS NULL")
public class DemandeAnnulation extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "commande_id", nullable = false, updatable = false)
    private Commande commande;

    @Enumerated(EnumType.STRING)
    @Column(name = "origine", nullable = false, length = 10, updatable = false)
    private OrigineAnnulation origine = OrigineAnnulation.MEMBRE;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "statut", nullable = false, length = 20)
    private StatutDemandeAnnulation statut = StatutDemandeAnnulation.EN_ATTENTE;

    /**
     * Facultatif : le droit de rétractation est inconditionnel, le consommateur n'a
     * pas a se justifier (CDE, art. VI.47). Exiger un motif reviendrait à poser une
     * condition là où la loi n'en pose aucune.
     */
    @Column(name = "motif_membre", columnDefinition = "text")
    private String motifMembre;

    /** Renseigne surtout au refus : le membre doit connaître le constat qu'on lui oppose. */
    @Column(name = "motif_decision", columnDefinition = "text")
    private String motifDecision;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decide_par")
    private Utilisateur decidePar;

    @Column(name = "decide_le")
    private Instant decideLe;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "avoir_id")
    private Avoir avoir;

    @Column(name = "date_demande", nullable = false, updatable = false)
    private Instant dateDemande;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected DemandeAnnulation() {
        // requis par JPA
    }

    /**
     * Ouvre une demande EN_ATTENTE. Les conditions d'éligibilité ne sont PAS
     * vérifiées ici : elles portent sur la commande, l'horloge et l'historique des
     * demandes, c'est-à-dire sur un contexte que l'entité ne voit pas. Le service
     * les tranche avant d'appeler ce constructeur.
     */
    public DemandeAnnulation(Commande commande, String motifMembre, Instant dateDemande) {
        this.reference = UUID.randomUUID();
        this.commande = Objects.requireNonNull(commande, "commande");
        this.dateDemande = Objects.requireNonNull(dateDemande, "dateDemande");
        this.motifMembre = normaliser(motifMembre);
    }

    /**
     * Annulation décidée par le garage : aucune demande du membre ne la précède, elle naît
     * validée, avec sa note de crédit. Le motif est obligatoire : c'est le garage qui défait
     * le contrat, et le client lit ce motif dans le courriel qui l'en informe.
     */
    public static DemandeAnnulation parLeGarage(Commande commande, String motif, Avoir avoir,
                                                Utilisateur administrateur, Instant maintenant) {
        String motifNettoye = normaliser(motif);
        if (motifNettoye == null) {
            throw new IllegalArgumentException("Une annulation par le garage doit être motivée.");
        }
        DemandeAnnulation annulation = new DemandeAnnulation(commande, null, maintenant);
        annulation.origine = OrigineAnnulation.GARAGE;
        annulation.motifDecision = motifNettoye;
        annulation.valider(avoir, administrateur, maintenant);
        return annulation;
    }

    // --- transitions -----------------------------------------------------------------

    /**
     * L'administrateur accepte la rétractation : la demande porte désormais l'avoir
     * qui contre-passe la facture, son auteur et sa date.
     *
     * @param avoir la note de crédit émise dans la même transaction : obligatoire,
     *              {@code ck_demande_annulation_avoir} refuse une validation sans elle
     */
    public void valider(Avoir avoir, Utilisateur administrateur, Instant maintenant) {
        transitionVers(StatutDemandeAnnulation.VALIDEE);
        this.avoir = Objects.requireNonNull(avoir, "avoir");
        this.decidePar = Objects.requireNonNull(administrateur, "administrateur");
        this.decideLe = Objects.requireNonNull(maintenant, "maintenant");
    }

    /**
     * L'administrateur oppose une exception au droit de rétractation (pièce montée,
     * déballée, abîmée). Le motif est <b>obligatoire</b>, à l'inverse de celui du
     * membre : c'est le garage qui doit se justifier quand il refuse, pas le
     * consommateur quand il demande.
     */
    public void refuser(String motif, Utilisateur administrateur, Instant maintenant) {
        String motifNettoye = normaliser(motif);
        if (motifNettoye == null) {
            throw new IllegalArgumentException(
                    "Un refus de retractation doit etre motive.");
        }
        transitionVers(StatutDemandeAnnulation.REFUSEE);
        this.motifDecision = motifNettoye;
        this.decidePar = Objects.requireNonNull(administrateur, "administrateur");
        this.decideLe = Objects.requireNonNull(maintenant, "maintenant");
    }

    private void transitionVers(StatutDemandeAnnulation cible) {
        if (!statut.peutPasserA(cible)) {
            throw new IllegalStateException(
                    "Transition de demande d annulation interdite : %s vers %s."
                            .formatted(statut, cible));
        }
        this.statut = cible;
    }

    /** Une chaîne vide ou blanche vaut absence : la colonne reste NULL, pas « ». */
    private static String normaliser(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.strip();
    }

    public boolean estEnAttente() {
        return statut == StatutDemandeAnnulation.EN_ATTENTE;
    }

    /**
     * Refuse tout de suite une demande déjà tranchée, <b>avant</b> le moindre effet de
     * bord.
     *
     * <p>La garde qui fait autorité reste celle de {@link #valider} et
     * {@link #refuser} : cette méthode ne redit pas la table des transitions, elle
     * s'appuie sur {@link #estEnAttente}. Elle existe parce que la validation
     * contre-passe une facture et rembourse un paiement avant d'en arriver à la
     * transition : sans fail-fast, un second clic de l'administrateur échouerait
     * bien, mais sur « aucun paiement encaisse » (le paiement étant déjà
     * REMBOURSE) au lieu de dire que la demande est déjà traitée. Le résultat
     * serait le même, le message serait faux.</p>
     */
    public void exigerEnAttente() {
        if (!estEnAttente()) {
            throw new IllegalStateException(
                    "Cette demande d annulation a deja ete tranchee : %s.".formatted(statut));
        }
    }

    public OrigineAnnulation getOrigine() { return origine; }
    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public Commande getCommande() { return commande; }
    public StatutDemandeAnnulation getStatut() { return statut; }
    public String getMotifMembre() { return motifMembre; }
    public String getMotifDecision() { return motifDecision; }
    public Utilisateur getDecidePar() { return decidePar; }
    public Instant getDecideLe() { return decideLe; }
    public Avoir getAvoir() { return avoir; }
    public Instant getDateDemande() { return dateDemande; }
    public long getVersion() { return version; }

    @Override
    public boolean equals(Object autre) {
        if (this == autre) return true;
        if (!(autre instanceof DemandeAnnulation demande)) return false;
        // Par l'accesseur : l'autre objet peut être un mandataire Hibernate, dont les champs restent nuls.
        return id != null && id.equals(demande.getId());
    }

    @Override
    public int hashCode() {
        return DemandeAnnulation.class.hashCode();
    }
}
