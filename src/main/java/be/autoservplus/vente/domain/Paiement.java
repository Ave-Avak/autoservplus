package be.autoservplus.vente.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Tentative de paiement d'une commande auprès du prestataire (F14).
 *
 * <p>La machine à états est portée par l'entité ({@link StatutPaiement#peutPasserA}).
 * {@code @Version} (V24) protège la course entre le webhook et le job d'expiration.
 * La clé d'idempotence, générée à la création et unique en base, accompagne l'appel
 * au prestataire pour qu'une requête rejouée ne débite pas deux fois.</p>
 *
 * <p>Un échec ou une expiration est terminal : re-essayer, c'est créer un NOUVEAU
 * paiement pour la même commande. Pas de soft delete en base.</p>
 */
@Entity
@Table(name = "paiement")
@EntityListeners(AuditingEntityListener.class)
public class Paiement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    // commande_id est nullable en base (un paiement pourra couvrir une réservation
    // de parking). Dans ce bloc, le constructeur la pose toujours.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "commande_id")
    private Commande commande;

    @Column(name = "reference_mollie", length = 64)
    private String referenceMollie;

    /**
     * Page de paiement rendue par le prestataire à la création (V89). Après un essai
     * manqué, il garde le paiement ouvert mais ne rend plus cette adresse à la relecture :
     * c'est elle qui ramène alors le membre au choix du moyen.
     */
    @Column(name = "url_paiement", columnDefinition = "text")
    private String urlPaiement;

    /**
     * Identifiant du Refund chez le prestataire (V27), contrepartie de
     * {@link #referenceMollie}. Seul point de rapprochement avec l'extrait du
     * prestataire si le membre conteste n'avoir jamais été remboursé.
     */
    @Column(name = "reference_remboursement", length = 64)
    private String referenceRemboursement;

    @NotNull
    @Column(name = "cle_idempotence", nullable = false, updatable = false, length = 64)
    private String cleIdempotence;

    @NotNull
    @Column(name = "montant", nullable = false, precision = 10, scale = 2)
    private BigDecimal montant;

    @NotNull
    @Column(name = "devise", nullable = false, length = 3)
    private String devise = "EUR";

    /**
     * Moyen effectivement employé (Bancontact, carte, virement...), tel que le
     * prestataire le rapporte. Affiché au détail d'une commande (F32, CdC P384).
     *
     * <p><b>Écrit à la relecture, jamais à la création</b> : le moyen n'est pas choisi
     * par AutoServ+ mais constaté chez le prestataire, qui ne le connaît qu'une fois le
     * client passé par sa page. La colonne reste donc nulle à l'insertion et se
     * renseigne quand la relecture du statut le rapporte.</p>
     *
     * <p><b>Correction d'une promesse non tenue.</b> Le champ était mappé
     * {@code insertable = false, updatable = false} en annonçant qu'il « se remplirait
     * de lui-même le jour où MollieGateway serait câblé ». C'était faux : ainsi mappé,
     * Hibernate ne l'écrit jamais, et l'écran aurait continué d'afficher « moyen non
     * communiqué » avec un prestataire réel branché. Un commentaire faux coûte plus
     * cher qu'un commentaire absent, car il dispense de vérifier.</p>
     *
     * <p>Un prestataire bouchonné n'en rapporte aucun : la valeur reste nulle et
     * l'écran le dit, plutôt que d'inventer un moyen.</p>
     */
    @Column(name = "methode", length = 30)
    private String methode;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "statut", nullable = false, length = 25)
    private StatutPaiement statut = StatutPaiement.INITIE;

    @Column(name = "date_initiation", nullable = false, updatable = false)
    private Instant dateInitiation;

    @Column(name = "date_finalisation")
    private Instant dateFinalisation;

    /**
     * Instant où l'encaissement a été constaté sur une commande déjà annulée (V64), nul
     * pour un paiement ordinaire. Un tel paiement n'a ni commande à honorer ni facture :
     * il attend qu'un administrateur le rembourse.
     */
    @Column(name = "recu_apres_annulation_le")
    private Instant recuApresAnnulationLe;

    /** Date du remboursement d'un paiement reçu après annulation (V64). */
    @Column(name = "rembourse_le")
    private Instant rembourseLe;

    /** Administrateur qui a remboursé un paiement reçu après annulation (V64). */
    @Column(name = "rembourse_par", length = 120)
    private String remboursePar;

    /** Comment le paiement a été rendu, renseigné si et seulement s'il est remboursé (V1003). */
    @Enumerated(EnumType.STRING)
    @Column(name = "mode_remboursement", length = 20)
    private ModeRemboursement modeRemboursement;

    /**
     * Dernier refus ou échec du remboursement constaté chez le prestataire. C'est lui qui ouvre le
     * remboursement par virement : le virement reste l'exception (CDE art. VI.51, § 1).
     */
    @Column(name = "echec_remboursement_le")
    private Instant echecRemboursementLe;

    @Column(name = "virement_le")
    private LocalDate virementLe;

    @Column(name = "reference_virement", length = VirementClient.REFERENCE_MAX)
    private String referenceVirement;

    @Column(name = "accord_virement_le")
    private LocalDate accordVirementLe;

    @Column(name = "virement_note_le")
    private Instant virementNoteLe;

    @Column(name = "virement_note_par", length = 120)
    private String virementNotePar;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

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

    protected Paiement() {
        // requis par JPA
    }

    public Paiement(Commande commande, BigDecimal montant, Instant dateInitiation) {
        this.reference = UUID.randomUUID();
        this.commande = Objects.requireNonNull(commande, "commande");
        this.montant = Objects.requireNonNull(montant, "montant");
        this.dateInitiation = Objects.requireNonNull(dateInitiation, "dateInitiation");
        this.cleIdempotence = UUID.randomUUID().toString();
    }

    /**
     * Référence attribuée par le prestataire, posée UNE fois à l'initiation.
     * Elle identifie le paiement dans les notifications entrantes. La réécrire
     * casserait ce lien.
     */
    public void enregistrerReferencePrestataire(String referencePrestataire) {
        if (this.referenceMollie != null) {
            throw new IllegalStateException(
                    "La reference prestataire est deja posee : " + this.referenceMollie);
        }
        this.referenceMollie = Objects.requireNonNull(referencePrestataire, "referencePrestataire");
    }

    /**
     * Garde la page de paiement de la tentative, posée UNE fois à l'initiation avec la
     * référence du prestataire. Elle ne vaut que pour ce paiement : la réécrire enverrait
     * le membre payer autre chose que sa tentative.
     */
    public void garderPageDePaiement(String urlPaiement) {
        if (this.urlPaiement != null) {
            throw new IllegalStateException("La page de paiement est déjà posée.");
        }
        this.urlPaiement = Objects.requireNonNull(urlPaiement, "urlPaiement");
    }

    // --- transitions -----------------------------------------------------------------

    public void mettreEnCours() {
        transitionVers(StatutPaiement.EN_COURS);
    }

    /** Paiement encaissé : irréversible, le remboursement sera un Refund distinct. */
    public void confirmer(Instant maintenant) {
        transitionVers(StatutPaiement.REUSSI);
        this.dateFinalisation = Objects.requireNonNull(maintenant, "maintenant");
    }

    /**
     * Le prestataire rapporte un encaissement alors que la commande est déjà annulée.
     *
     * <p>Seule transition qui rouvre une tentative close : ECHOUE et EXPIRE sont
     * terminaux partout ailleurs. Une tentative que le job RM-21 a expirée de notre
     * côté, avant de lire le statut chez le prestataire, a pu aboutir chez lui. Refuser
     * la transition laisserait un encaissement réel sans aucune trace en base. La
     * commande, elle, ne ressuscite pas.</p>
     */
    public void constaterEncaissementApresAnnulation(Instant maintenant) {
        if (statut == StatutPaiement.REUSSI || statut == StatutPaiement.REMBOURSE
                || statut == StatutPaiement.REMBOURSEMENT_ECHOUE) {
            throw new IllegalStateException(
                    "Encaissement déjà constaté pour le paiement %s.".formatted(reference));
        }
        this.statut = StatutPaiement.REUSSI;
        this.dateFinalisation = Objects.requireNonNull(maintenant, "maintenant");
        this.recuApresAnnulationLe = maintenant;
    }

    /**
     * Un administrateur rembourse un paiement reçu après annulation. Sans facture, donc
     * sans note de crédit : l'auteur et la date posés ici sont la trace du geste.
     */
    public void rembourserApresAnnulation(String referencePrestataire, Instant maintenant,
                                          String auteur) {
        if (recuApresAnnulationLe == null) {
            throw new IllegalStateException(
                    "Le paiement %s n'a pas été reçu après une annulation.".formatted(reference));
        }
        rembourser(referencePrestataire);
        this.rembourseLe = Objects.requireNonNull(maintenant, "maintenant");
        this.remboursePar = Objects.requireNonNull(auteur, "auteur");
    }

    /**
     * Moment où le client a été remboursé, par le prestataire depuis les paiements à rembourser
     * ou par un virement noté, ou {@code null} : un remboursement non abouti ne l'a pas été.
     */
    public Instant rembourseAuClientLe() {
        if (statut != StatutPaiement.REMBOURSE) {
            return null;
        }
        return modeRemboursement == ModeRemboursement.VIREMENT ? virementNoteLe : rembourseLe;
    }

    public boolean estRecuApresAnnulation() {
        return recuApresAnnulationLe != null;
    }

    /** Reçu après annulation et pas encore remboursé. */
    public boolean estARembourser() {
        return recuApresAnnulationLe != null && statut == StatutPaiement.REUSSI;
    }

    /**
     * Paiement de l'écran « Paiements à rembourser » : reçu après l'annulation de sa commande, ou
     * remboursé par le prestataire puis non abouti (V1003). Un refus du prestataire au moment d'une
     * décision se traite sur l'écran de cette décision, qui émet la note de crédit.
     */
    public boolean figureAuxPaiementsARembourser() {
        return recuApresAnnulationLe != null || (referenceRemboursement != null && echecRemboursementLe != null);
    }

    public void echouer(Instant maintenant) {
        transitionVers(StatutPaiement.ECHOUE);
        this.dateFinalisation = Objects.requireNonNull(maintenant, "maintenant");
    }

    public void expirer(Instant maintenant) {
        transitionVers(StatutPaiement.EXPIRE);
        this.dateFinalisation = Objects.requireNonNull(maintenant, "maintenant");
    }

    /**
     * Le prestataire a accepté le Refund (F30) : l'encaissement est contre-passé.
     *
     * <p>{@code dateFinalisation} n'est PAS réécrite : elle date l'encaissement, et
     * c'est cette date-là que porte la facture immuable. La date du remboursement
     * vit sur la demande d'annulation qui l'a déclenché ({@code decide_le}) et sur
     * la note de crédit ({@code date_emission}) : trois événements distincts, trois
     * horodatages distincts, aucun écrasé par le suivant.</p>
     *
     * @param referencePrestataire identifiant du Refund, pour le rapprochement
     */
    public void rembourser(String referencePrestataire) {
        transitionVers(StatutPaiement.REMBOURSE);
        this.referenceRemboursement =
                Objects.requireNonNull(referencePrestataire, "referencePrestataire");
        this.modeRemboursement = ModeRemboursement.PRESTATAIRE;
    }

    /**
     * Le prestataire a refusé de rembourser (réponse 4xx) : rien n'est remboursé, mais le garage
     * peut désormais noter un virement. Seul un paiement encaissé se rembourse.
     */
    public void constaterRefusDuRemboursement(Instant maintenant) {
        if (statut != StatutPaiement.REUSSI) {
            throw new IllegalStateException(
                    "Seul un paiement encaissé se rembourse (paiement %s, %s).".formatted(reference, statut));
        }
        this.echecRemboursementLe = Objects.requireNonNull(maintenant, "maintenant");
    }

    /**
     * Un remboursement accepté a échoué chez le prestataire (statut « failed » ou « canceled » du
     * Refund). L'argent est revenu au garage : le paiement n'est plus remboursé, et la note de
     * crédit déjà émise reste telle quelle.
     */
    public void constaterEchecDuRemboursement(Instant maintenant) {
        transitionVers(StatutPaiement.REMBOURSEMENT_ECHOUE);
        this.modeRemboursement = null;
        this.echecRemboursementLe = Objects.requireNonNull(maintenant, "maintenant");
    }

    /** Vrai après un refus ou un échec du prestataire, tant que le paiement n'est pas rendu. */
    public boolean peutEtreRembourseParVirement() {
        return echecRemboursementLe != null
                && (statut == StatutPaiement.REUSSI || statut == StatutPaiement.REMBOURSEMENT_ECHOUE);
    }

    /**
     * Le garage note qu'il a rendu le paiement par virement. Proposé seulement après un refus ou
     * un échec du prestataire, et avec l'accord exprès du client : le même moyen de paiement
     * reste la règle (CDE art. VI.51, § 1, CGV art. 7).
     *
     * @param auteur adresse de l'administrateur, lue du contexte de sécurité
     */
    public void rembourserParVirement(VirementClient virement, Instant maintenant, String auteur) {
        Objects.requireNonNull(virement, "virement");
        if (!peutEtreRembourseParVirement()) {
            throw new IllegalStateException(
                    "Le paiement %s ne se rembourse par virement qu'après un refus ou un échec du prestataire."
                            .formatted(reference));
        }
        transitionVers(StatutPaiement.REMBOURSE);
        this.modeRemboursement = ModeRemboursement.VIREMENT;
        this.virementLe = virement.le();
        this.referenceVirement = virement.reference();
        this.accordVirementLe = virement.accordLe();
        this.virementNoteLe = Objects.requireNonNull(maintenant, "maintenant");
        this.virementNotePar = Objects.requireNonNull(auteur, "auteur");
    }

    /**
     * Enregistre le moyen rapporté par le prestataire, une seule fois.
     *
     * <p>Ne réécrit jamais une valeur déjà posée, et ignore une valeur vide : la
     * relecture du statut est rejouée à chaque notification et à chaque retour du
     * membre. Sans cette garde, un prestataire qui cesserait de rapporter le moyen
     * effacerait une donnée que la facture émise a peut-être déjà opposée.</p>
     */
    public void enregistrerMethode(String methodeRapportee) {
        if (this.methode == null && methodeRapportee != null && !methodeRapportee.isBlank()) {
            this.methode = methodeRapportee;
        }
    }

    /**
     * Clé d'idempotence du remboursement, <b>dérivée</b> de la référence du paiement
     * et donc stable : deux appels pour le même paiement portent la même clé, et le
     * prestataire ne rembourse qu'une fois même si la requête est rejouée. Une clé
     * tirée au hasard à chaque appel offrirait exactement la garantie inverse.
     * Distincte de {@link #cleIdempotence}, qui couvre l'encaissement : ce sont deux
     * opérations différentes chez le prestataire.
     */
    public String cleIdempotenceRemboursement() {
        return "remboursement-" + reference;
    }

    private void transitionVers(StatutPaiement cible) {
        if (!statut.peutPasserA(cible)) {
            throw new IllegalStateException(
                    "Transition de paiement interdite : %s vers %s.".formatted(statut, cible));
        }
        this.statut = cible;
    }

    public boolean estTermine() {
        return statut == StatutPaiement.REUSSI || statut == StatutPaiement.ECHOUE
                || statut == StatutPaiement.EXPIRE || statut == StatutPaiement.REMBOURSE
                || statut == StatutPaiement.REMBOURSEMENT_ECHOUE;
    }

    /**
     * Un remboursement passé par le prestataire, réussi ou échoué depuis : la notification du
     * paiement peut alors porter un changement de ce remboursement, qu'il faut relire.
     */
    public boolean aUnRemboursementChezLePrestataire() {
        return referenceRemboursement != null
                && (statut == StatutPaiement.REMBOURSE || statut == StatutPaiement.REMBOURSEMENT_ECHOUE);
    }

    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public Commande getCommande() { return commande; }
    public String getReferenceMollie() { return referenceMollie; }
    public String getUrlPaiement() { return urlPaiement; }
    public String getReferenceRemboursement() { return referenceRemboursement; }
    public String getCleIdempotence() { return cleIdempotence; }
    public BigDecimal getMontant() { return montant; }
    public String getDevise() { return devise; }
    public String getMethode() { return methode; }
    public StatutPaiement getStatut() { return statut; }
    public Instant getDateInitiation() { return dateInitiation; }
    public Instant getDateFinalisation() { return dateFinalisation; }
    public long getVersion() { return version; }
    public Instant getRecuApresAnnulationLe() { return recuApresAnnulationLe; }
    public Instant getRembourseLe() { return rembourseLe; }
    public String getRemboursePar() { return remboursePar; }
    public ModeRemboursement getModeRemboursement() { return modeRemboursement; }
    public Instant getEchecRemboursementLe() { return echecRemboursementLe; }
    public LocalDate getVirementLe() { return virementLe; }
    public String getReferenceVirement() { return referenceVirement; }
    public LocalDate getAccordVirementLe() { return accordVirementLe; }
    public Instant getVirementNoteLe() { return virementNoteLe; }
    public String getVirementNotePar() { return virementNotePar; }

    @Override
    public boolean equals(Object autre) {
        if (this == autre) return true;
        if (!(autre instanceof Paiement paiement)) return false;
        // Par l'accesseur : l'autre objet peut être un mandataire Hibernate, dont les champs restent nuls.
        return id != null && id.equals(paiement.getId());
    }

    @Override
    public int hashCode() {
        return Paiement.class.hashCode();
    }
}
