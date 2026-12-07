package be.autoservplus.reservation.domain;

import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.PrestationChoisie;
import be.autoservplus.common.ReserveAuxTests;
import be.autoservplus.common.entity.BaseEntity;
import be.autoservplus.common.exception.TransitionRefusee;
import be.autoservplus.identite.domain.Utilisateur;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Rendez-vous d un membre : un vehicule, un poste, un intervalle, des prestations.
 *
 * <p>La fin est deduite de la somme des durees des prestations, arrondie au pas de
 * l atelier. La machine a etats est portee par l entite. Le non-chevauchement de deux
 * rendez-vous actifs sur un meme poste est garanti par une contrainte d exclusion
 * PostgreSQL. {@code @Version} protege quant a lui les transitions d etat
 * concurrentes (l admin confirme pendant que le membre annule).</p>
 */
@Entity
@Table(name = "rdv")
@SQLRestriction("deleted_at IS NULL")
public class Rdv extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    @Column(name = "numero", nullable = false, updatable = false, length = 20)
    private String numero;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "membre_id", nullable = false)
    private Utilisateur membre;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicule_id", nullable = false)
    private Vehicule vehicule;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "poste_id", nullable = false)
    private PosteAtelier poste;

    @NotNull
    @Column(name = "debut", nullable = false)
    private Instant debut;

    @NotNull
    @Column(name = "fin", nullable = false)
    private Instant fin;

    /**
     * Créneau prévu d'un rendez-vous honoré à la clôture de son dossier, avant que ses dates
     * ne prennent le moment réel des travaux (V89_8). Nul pour tout autre rendez-vous.
     */
    @Column(name = "debut_prevu")
    private Instant debutPrevu;

    @Column(name = "fin_prevue")
    private Instant finPrevue;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "statut", nullable = false, length = 25)
    private StatutRdv statut = StatutRdv.EN_ATTENTE;

    @Size(max = 2000)
    @Column(name = "commentaire", columnDefinition = "text")
    private String commentaire;

    @Column(name = "motif_refus", columnDefinition = "text")
    private String motifRefus;

    @Column(name = "date_annulation")
    private Instant dateAnnulation;

    /** Auteur de l'annulation, renseigné si et seulement si le rendez-vous est annulé (V1002). */
    @Enumerated(EnumType.STRING)
    @Column(name = "origine_annulation", length = 20)
    private OrigineAnnulation origineAnnulation;

    /**
     * Écrite seulement par la réservation conditionnelle de {@code RdvRepository.reserverRappel},
     * jamais par l'entité : une instance chargée avant l'envoi effacerait sinon la
     * réservation en se sauvegardant, et le rappel repartirait.
     */
    @Column(name = "rappel_envoye_le", insertable = false, updatable = false)
    private Instant rappelEnvoyeLe;

    /**
     * Calculée à la création d'une demande en mode manuel, et à nouveau seulement quand
     * le membre en déplace le créneau ({@link #modifierParLeMembre}). Un changement des
     * plages ou des paramètres ne la déplace pas.
     */
    @Column(name = "echeance_reponse")
    private Instant echeanceReponse;

    /**
     * Début de l'attente d'une réponse du garage, d'où se mesure la relance à mi-délai.
     * Posé à la création et quand un déplacement par le membre remet le rendez-vous en
     * attente, jamais par une autre écriture.
     */
    @Column(name = "en_attente_depuis", nullable = false)
    private Instant enAttenteDepuis;

    /** Même règle que {@link #rappelEnvoyeLe}, écrite par {@code RdvRepository.reserverRelance}. */
    @Column(name = "relance_envoyee_le", insertable = false, updatable = false)
    private Instant relanceEnvoyeeLe;

    @OneToMany(mappedBy = "rdv", cascade = CascadeType.ALL, orphanRemoval = true,
            fetch = FetchType.LAZY)
    private List<LigneRdv> lignes = new ArrayList<>();

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Rdv() {
        // requis par JPA
    }

    /** Pièces fournies par le garage partout où le choix existe. */
    @ReserveAuxTests
    public Rdv(String numero, Utilisateur membre, Vehicule vehicule, PosteAtelier poste,
               Instant debut, Duration pas, Collection<Prestation> prestations,
               String commentaire) {
        this(numero, membre, vehicule, poste, debut, pas,
                prestations == null ? null : prestations.stream().distinct().map(PrestationChoisie::parDefaut).toList(),
                commentaire);
    }

    /**
     * @param prestations une entrée par prestation, avec le choix des pièces que la ligne fige
     *                    avec son prix
     * @throws be.autoservplus.catalogue.domain.ChoixPiecesRefuseException choix absent alors
     *         qu'une prestation le propose, ou donné alors qu'elle ne le propose pas
     */
    public Rdv(String numero, Utilisateur membre, Vehicule vehicule, PosteAtelier poste,
               Instant debut, Duration pas, List<PrestationChoisie> prestations,
               String commentaire) {
        identifier(numero, membre, vehicule, poste, debut);
        if (prestations == null || prestations.isEmpty()) {
            throw new IllegalArgumentException("Un rendez-vous porte sur au moins une prestation.");
        }
        if (prestations.stream().map(PrestationChoisie::prestation).distinct().count() != prestations.size()) {
            // uq_rdv_service : une ligne par prestation, donc un seul choix pour chacune.
            throw new IllegalArgumentException("Une prestation figure deux fois dans le rendez-vous.");
        }
        prestations.forEach(p -> this.lignes.add(new LigneRdv(this, p.prestation(), (short) 1, p.choix())));
        this.fin = debut.plus(dureeArrondie(dureeEstimeeMinutes(), pas));
        this.commentaire = (commentaire == null || commentaire.isBlank()) ? null : commentaire.trim();
    }

    /**
     * Prestation payée en ligne que le rendez-vous exécute, telle que la commande l'a figée.
     *
     * @param ligneCommandeId ligne de commande exécutée, gardée sur la ligne du rendez-vous
     * @param choix           {@code null} quand la prestation ne propose pas de choix
     */
    public record LignePayee(Prestation prestation, short quantite, BigDecimal prixUnitaireHtva,
                             BigDecimal tauxTva, ChoixPieces choix, Long ligneCommandeId) {
        public LignePayee {
            Objects.requireNonNull(prestation, "prestation");
            Objects.requireNonNull(prixUnitaireHtva, "prixUnitaireHtva");
            Objects.requireNonNull(tauxTva, "tauxTva");
            Objects.requireNonNull(ligneCommandeId, "ligneCommandeId");
        }
    }

    /**
     * Rendez-vous qui exécute des prestations déjà payées en ligne : le membre paie, puis
     * choisit sa date. Mêmes invariants qu'une réservation (véhicule du membre, une ligne par
     * prestation), lignes reprises de la commande au prix payé.
     */
    public static Rdv pourLignesPayees(String numero, Utilisateur membre, Vehicule vehicule,
                                       PosteAtelier poste, Instant debut, Duration pas,
                                       List<LignePayee> payees, String commentaire) {
        Rdv rdv = new Rdv();
        rdv.identifier(numero, membre, vehicule, poste, debut);
        if (payees == null || payees.isEmpty()) {
            throw new IllegalArgumentException("Un rendez-vous porte sur au moins une prestation.");
        }
        if (payees.stream().map(LignePayee::prestation).distinct().count() != payees.size()) {
            throw new IllegalArgumentException("Une prestation figure deux fois dans le rendez-vous.");
        }
        payees.forEach(payee -> rdv.lignes.add(new LigneRdv(rdv, payee)));
        rdv.fin = debut.plus(dureeArrondie(rdv.dureeEstimeeMinutes(), pas));
        rdv.commentaire = (commentaire == null || commentaire.isBlank()) ? null : commentaire.trim();
        return rdv;
    }

    private void identifier(String numero, Utilisateur membre, Vehicule vehicule, PosteAtelier poste,
                            Instant debut) {
        this.reference = UUID.randomUUID();
        this.numero = Objects.requireNonNull(numero, "numero");
        this.membre = Objects.requireNonNull(membre, "membre");
        this.vehicule = Objects.requireNonNull(vehicule, "vehicule");
        this.poste = Objects.requireNonNull(poste, "poste");
        this.debut = Objects.requireNonNull(debut, "debut");
        if (!vehicule.appartientA(membre)) {
            throw new IllegalArgumentException("Le vehicule n appartient pas au membre (RM-06).");
        }
    }

    /** Au moins une prestation est déjà payée en ligne : le rendez-vous exécute une commande. */
    public boolean executeUneCommande() {
        return lignes.stream().anyMatch(LigneRdv::estPayeeEnLigne);
    }

    /** Arrondit une duree au multiple superieur du pas : 50 min sur un pas de 30 donne 60. */
    public static Duration dureeArrondie(int minutes, Duration pas) {
        long pasMinutes = pas.toMinutes();
        long blocs = Math.max(1, (minutes + pasMinutes - 1) / pasMinutes);
        return Duration.ofMinutes(blocs * pasMinutes);
    }

    // --- transitions ---------------------------------------------------------------

    /**
     * Confirmation par le garage, possible tant que le rendez-vous n'a pas commencé.
     * Confirmer un créneau déjà entamé n'engage plus rien : une demande restée sans
     * réponse jusque-là ne peut qu'être refusée.
     */
    public void confirmer(Instant maintenant) {
        if (!debut.isAfter(maintenant)) {
            throw new TransitionRefusee("admin.rdv.erreur.confirmation-passee",
                    "Un rendez-vous dont le début est passé ne peut plus être confirmé, seulement refusé.");
        }
        transitionVers(StatutRdv.CONFIRME);
    }

    public boolean peutEtreConfirme(Instant maintenant) {
        return statut.peutPasserA(StatutRdv.CONFIRME) && debut.isAfter(maintenant);
    }

    /**
     * Le client s'est présenté. Possible dès l'heure de début, pas après la fin : le
     * garage le marque présent quand il arrive, l'horodatage réel du travail étant porté
     * par l'intervention.
     */
    public void marquerHonore(Instant maintenant) {
        if (debut.isAfter(maintenant)) {
            throw new IllegalStateException(
                    "Un rendez-vous ne peut être marqué honoré avant l'heure de début.");
        }
        transitionVers(StatutRdv.HONORE);
    }

    /**
     * Le dossier de ce rendez-vous est clos avant sa date : le rendez-vous est honoré, au
     * moment réel des travaux, et son créneau futur se libère (la contrainte d'exclusion ne
     * porte que sur les rendez-vous en attente ou confirmés). Le créneau prévu est gardé.
     *
     * <p>Transition réservée à la clôture : le passage ordinaire à honoré
     * ({@link #marquerHonore}) refuse toujours un rendez-vous dont l'heure n'est pas venue,
     * qui protège contre un « honoré » donné par erreur. Ici, ce sont les travaux faits et
     * clos qui l'établissent, aucun geste sur le rendez-vous lui-même.</p>
     */
    public void honorerALaCloture(Instant debutReel, Instant finReelle) {
        Objects.requireNonNull(debutReel, "debutReel");
        Objects.requireNonNull(finReelle, "finReelle");
        if (statut != StatutRdv.EN_ATTENTE && statut != StatutRdv.CONFIRME) {
            throw new IllegalStateException("Seul un rendez-vous à venir s'honore à la clôture de son dossier.");
        }
        if (!debut.isAfter(finReelle)) {
            throw new IllegalStateException("Le rendez-vous a commencé : il se marque honoré au back-office.");
        }
        this.debutPrevu = debut;
        this.finPrevue = fin;
        this.debut = debutReel.isBefore(finReelle) ? debutReel : finReelle.minus(java.time.Duration.between(debutPrevu, finPrevue));
        this.fin = finReelle;
        this.statut = StatutRdv.HONORE;
    }

    /** Créneau prévu d'un rendez-vous honoré à la clôture, vide pour tout autre rendez-vous. */
    public java.util.Optional<Instant> getDebutPrevu() {
        return java.util.Optional.ofNullable(debutPrevu);
    }

    /** Le rendez-vous exécute au moins une prestation payée en ligne avec une commande. */
    public boolean executeDesLignesPayees() {
        return lignes.stream().anyMatch(LigneRdv::estPayeeEnLigne);
    }

    public boolean peutEtreMarqueHonore(Instant maintenant) {
        return statut.peutPasserA(StatutRdv.HONORE) && !debut.isAfter(maintenant);
    }

    /**
     * Le client ne s'est pas présenté. Seulement après la fin du créneau : tant qu'il
     * dure, le client peut encore arriver en retard.
     */
    public void marquerAbsent(Instant maintenant) {
        if (!fin.isBefore(maintenant)) {
            throw new IllegalStateException(
                    "Un rendez-vous ne peut être marqué absent avant la fin de son créneau.");
        }
        transitionVers(StatutRdv.ABSENT);
    }

    public boolean peutEtreMarqueAbsent(Instant maintenant) {
        return statut.peutPasserA(StatutRdv.ABSENT) && fin.isBefore(maintenant);
    }

    /**
     * Vrai si le rendez-vous, confirmé à {@code maintenant}, est déjà dans la fenêtre de
     * son rappel : le courriel de confirmation vient d'arriver et en tient lieu, un
     * rappel quelques minutes après le doublerait. Un délai de rappel nul ne réserve rien.
     */
    public boolean confirmationTientLieuDeRappel(Instant maintenant, Duration delaiRappel) {
        return statut == StatutRdv.CONFIRME && !delaiRappel.isZero()
                && !maintenant.isBefore(debut.minus(delaiRappel));
    }

    /**
     * Fixe l'échéance de réponse d'une demande en attente. Une seule fois : un
     * changement ultérieur des plages, des paramètres ou du mode ne la déplace pas.
     */
    public void fixerEcheanceReponse(Instant echeance) {
        if (statut != StatutRdv.EN_ATTENTE || echeanceReponse != null) {
            throw new IllegalStateException(
                    "L'échéance de réponse se fixe une seule fois, sur une demande en attente.");
        }
        this.echeanceReponse = echeance;
    }

    /**
     * La demande est restée sans réponse jusqu'à son échéance : le créneau est libéré.
     * Une demande sans échéance (confirmée d'office, ou antérieure à l'échéance) et un
     * rendez-vous confirmé n'expirent jamais.
     *
     * <p>{@code dateAnnulation} reste vide : personne n'a annulé. Le statut et
     * l'échéance enregistrée disent ce qui s'est passé et quand.</p>
     */
    public void expirer(Instant maintenant) {
        if (!peutExpirer(maintenant)) {
            throw new IllegalStateException(
                    "Seule une demande en attente dont l'échéance est atteinte peut expirer.");
        }
        transitionVers(StatutRdv.EXPIRE);
    }

    public boolean peutExpirer(Instant maintenant) {
        return statut == StatutRdv.EN_ATTENTE && echeanceReponse != null
                && !maintenant.isBefore(echeanceReponse);
    }

    /** Refus par le garage, motif obligatoire. */
    public void refuser(String motif, Instant maintenant) {
        if (motif == null || motif.isBlank()) {
            throw new IllegalArgumentException("Un refus doit etre motive.");
        }
        transitionVers(StatutRdv.REFUSE);
        this.motifRefus = motif.trim();
        this.dateAnnulation = maintenant;
    }

    /**
     * Annulation a l initiative du garage, motif obligatoire.
     *
     * <p><b>Depuis EN_ATTENTE comme depuis CONFIRME</b>, la machine a etats autorisant
     * les deux (RM-10). Ce Javadoc disait « apres confirmation » : il decrivait une
     * restriction que le code n a jamais eue, et
     * {@code RdvTest$AnnulationGarage.depuisEnAttente} prouve le contraire depuis le
     * debut. Le cas est reel : le garage peut fermer un jour donne et annuler des
     * demandes qu il n avait pas encore tranchees. Une fois le début passé,
     * l'annulation est refusée.</p>
     *
     * <p>A ne pas confondre avec {@link #refuser} : refuser, c est decliner une demande
     * que l on n accepte pas. Annuler, c est revenir sur un creneau que l on ne peut
     * plus tenir. Les deux liberent le creneau, mais ne disent pas la meme chose au
     * membre et n aboutissent pas au meme statut.</p>
     */
    public void annulerParLeGarage(String motif, Instant maintenant) {
        if (motif == null || motif.isBlank()) {
            throw new IllegalArgumentException("Une annulation par le garage doit etre motivee.");
        }
        if (!debut.isAfter(maintenant)) {
            // Le client est attendu ou présent : l'issue est honoré ou absent, et un
            // créneau entamé ne se libère plus.
            throw new TransitionRefusee("admin.rdv.erreur.annulation-passee",
                    "Un rendez-vous dont le début est passé ne peut plus être annulé, seulement marqué honoré ou absent.");
        }
        transitionVers(StatutRdv.ANNULE);
        this.origineAnnulation = OrigineAnnulation.GARAGE;
        this.motifRefus = motif.trim();
        this.dateAnnulation = maintenant;
    }

    public boolean peutEtreAnnuleParLeGarage(Instant maintenant) {
        return statut.peutPasserA(StatutRdv.ANNULE) && debut.isAfter(maintenant);
    }

    /**
     * Annulation par le membre, au plus tard {@code delaiAnnulation} avant le debut (RM-11).
     * Le delai est un parametre de l atelier, d ou son passage en argument.
     */
    public void annulerParLeMembre(Instant maintenant, Duration delaiAnnulation) {
        if (!statut.estEnCours()) {
            // Distinct du délai : un rendez-vous déjà annulé, refusé ou passé ne redevient
            // pas annulable en contactant le garage, le message du délai le laisserait croire.
            throw new TransitionRefusee("rdv.annulation.terminee",
                    "Ce rendez-vous n'est plus en cours, il ne peut plus être annulé.");
        }
        if (!peutEtreAnnuleParLeMembre(maintenant, delaiAnnulation)) {
            throw new IllegalStateException(
                    // Phrase des journaux. L'écran affiche la clé que porte le refus du
                    // service qui enveloppe, avec le code RM-11.
                    "L'annulation n'est plus possible à moins de %d heures du rendez-vous."
                            .formatted(delaiAnnulation.toHours()));
        }
        transitionVers(StatutRdv.ANNULE);
        // L'auteur est dans sa colonne (V1002) : le membre pourra un jour donner un motif sans
        // que l'annulation passe au compte du garage.
        this.origineAnnulation = OrigineAnnulation.MEMBRE;
        this.dateAnnulation = maintenant;
    }

    /**
     * Annulation d'un rendez-vous à venir quand son client supprime son compte (F23, AUD-389) :
     * le créneau se libère et le garage n'attend plus personne. Sans le délai d'annulation du
     * membre (RM-11), qui protège le planning d'un désistement tardif : un compte supprimé ne
     * viendra pas, tenir le créneau n'aurait plus de sens. Sans motif écrit : l'origine dit la
     * cause, que l'agenda traduit, et le tableau de bord la compte du côté du client.
     */
    public void annulerALaSuppressionDuCompte(Instant maintenant) {
        if (!statut.estEnCours()) {
            throw new IllegalStateException("Seul un rendez-vous en cours s'annule à la suppression du compte.");
        }
        transitionVers(StatutRdv.ANNULE);
        this.origineAnnulation = OrigineAnnulation.SUPPRESSION_COMPTE;
        this.dateAnnulation = Objects.requireNonNull(maintenant, "maintenant");
    }

    public boolean peutEtreAnnuleParLeMembre(Instant maintenant, Duration delaiAnnulation) {
        return statut.estEnCours() && !maintenant.plus(delaiAnnulation).isAfter(debut);
    }

    // --- modification du créneau ------------------------------------------------------

    /**
     * Le membre déplace son rendez-vous, avec les mêmes prestations et la même durée.
     * Mêmes conditions que l'annulation (RM-11), comptées sur l'ancien début : déplacer
     * revient à libérer le créneau, qui doit l'être assez tôt pour être repris.
     *
     * <p>Le rendez-vous prend le statut qu'aurait une réservation neuve dans le mode
     * courant de l'atelier. En confirmation automatique, il est confirmé, même s'il
     * attendait encore une réponse. En mode manuel, il repasse en attente avec une
     * échéance calculée pour le nouveau créneau, même s'il était confirmé : le garage
     * n'a pas accepté ce créneau-là. C'est le seul chemin de CONFIRME vers EN_ATTENTE,
     * d'où son absence de {@link StatutRdv#peutPasserA}, qui l'ouvrirait à toute
     * transition.</p>
     *
     * @param echeance échéance de réponse du nouveau créneau, exigée en mode manuel et
     *                 refusée en confirmation automatique
     */
    public void modifierParLeMembre(Instant nouveauDebut, PosteAtelier nouveauPoste, Instant maintenant,
                                    Duration delaiAnnulation, boolean confirmationAutomatique,
                                    Instant echeance) {
        if (!peutEtreModifieParLeMembre(maintenant, delaiAnnulation)) {
            throw new IllegalStateException(
                    "La modification n'est plus possible à moins de %d heures du rendez-vous."
                            .formatted(delaiAnnulation.toHours()));
        }
        if (confirmationAutomatique == (echeance != null)) {
            throw new IllegalArgumentException(
                    "Une échéance de réponse accompagne le mode manuel, et lui seul.");
        }
        deplacer(nouveauDebut, nouveauPoste, maintenant);
        if (confirmationAutomatique) {
            if (statut == StatutRdv.EN_ATTENTE) {
                transitionVers(StatutRdv.CONFIRME);
            }
            this.echeanceReponse = null;
        } else {
            this.statut = StatutRdv.EN_ATTENTE;
            this.echeanceReponse = echeance;
            this.enAttenteDepuis = maintenant;
        }
    }

    public boolean peutEtreModifieParLeMembre(Instant maintenant, Duration delaiAnnulation) {
        return peutEtreAnnuleParLeMembre(maintenant, delaiAnnulation);
    }

    /**
     * Le garage déplace un rendez-vous, motif obligatoire, sans le délai que subit le
     * membre : c'est lui qui sait ce qu'il peut tenir. Le rendez-vous en sort confirmé,
     * le garage ayant choisi le créneau. Plus possible une fois le début passé, comme
     * l'annulation : l'issue est alors honoré ou absent.
     *
     * <p>Le motif n'est pas conservé sur le rendez-vous. {@code motifRefus} le
     * présenterait comme la raison d'un refus ou d'une annulation. Il part dans le
     * courriel au membre et au journal.</p>
     */
    public void modifierParLeGarage(Instant nouveauDebut, PosteAtelier nouveauPoste, String motif,
                                    Instant maintenant) {
        if (motif == null || motif.isBlank()) {
            throw new IllegalArgumentException("Une modification par le garage doit être motivée.");
        }
        if (!peutEtreModifieParLeGarage(maintenant)) {
            throw new IllegalStateException(
                    "Un rendez-vous terminé ou déjà commencé ne peut plus être déplacé.");
        }
        deplacer(nouveauDebut, nouveauPoste, maintenant);
        if (statut == StatutRdv.EN_ATTENTE) {
            transitionVers(StatutRdv.CONFIRME);
        }
    }

    public boolean peutEtreModifieParLeGarage(Instant maintenant) {
        return statut.estEnCours() && debut.isAfter(maintenant);
    }

    /**
     * Le rendez-vous passe sur un autre poste, à la même heure : le poste qu'il occupait est
     * désactivé. Le client n'en est pas averti, le poste ne figure sur rien de ce qu'il lit.
     */
    public void changerDePoste(PosteAtelier nouveauPoste, Instant maintenant) {
        Objects.requireNonNull(nouveauPoste, "nouveauPoste");
        if (!peutEtreModifieParLeGarage(maintenant)) {
            throw new IllegalStateException("Un rendez-vous terminé ou déjà commencé garde son poste.");
        }
        this.poste = nouveauPoste;
    }

    /** Même durée sur le nouveau créneau : les prestations ne changent pas. */
    private void deplacer(Instant nouveauDebut, PosteAtelier nouveauPoste, Instant maintenant) {
        Objects.requireNonNull(nouveauDebut, "nouveauDebut");
        Objects.requireNonNull(nouveauPoste, "nouveauPoste");
        if (!nouveauDebut.isAfter(maintenant)) {
            throw new IllegalArgumentException("Le nouveau créneau doit commencer après maintenant.");
        }
        Duration duree = duree();
        this.debut = nouveauDebut;
        this.fin = nouveauDebut.plus(duree);
        this.poste = nouveauPoste;
    }

    private void transitionVers(StatutRdv cible) {
        if (!statut.peutPasserA(cible)) {
            throw new IllegalStateException(
                    "Transition interdite : %s vers %s (RM-10).".formatted(statut, cible));
        }
        this.statut = cible;
    }

    /**
     * À la création, l'attente commence avec le rendez-vous. L'instant vient de
     * {@code created_at}, posé juste avant par l'audit avec l'horloge injectée : le
     * constructeur n'en connaît aucune.
     */
    @PrePersist
    void debutDeLAttente() {
        if (enAttenteDepuis == null) {
            enAttenteDepuis = getCreatedAt();
        }
    }

    // --- calculs -------------------------------------------------------------------

    /** Somme des durees des lignes, avant arrondi (RM-09). */
    public int dureeEstimeeMinutes() {
        return lignes.stream().mapToInt(LigneRdv::dureeMinutes).sum();
    }

    public Duration duree() {
        return Duration.between(debut, fin);
    }

    public BigDecimal montantHtva() {
        return lignes.stream().map(LigneRdv::totalHtva).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal montantTvac() {
        return lignes.stream().map(LigneRdv::totalTvac).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Part du montant déjà payée en ligne avec une commande. */
    public BigDecimal montantPayeEnLigneTvac() {
        return lignes.stream().filter(LigneRdv::estPayeeEnLigne).map(LigneRdv::totalTvac)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public boolean appartientA(Utilisateur candidat) {
        return membre != null && candidat != null
                && membre.getEmail().equals(candidat.getEmail());
    }

    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public String getNumero() { return numero; }
    public Utilisateur getMembre() { return membre; }
    public Vehicule getVehicule() { return vehicule; }
    public PosteAtelier getPoste() { return poste; }
    public Instant getDebut() { return debut; }
    public Instant getFin() { return fin; }
    public StatutRdv getStatut() { return statut; }
    public String getCommentaire() { return commentaire; }
    public String getMotifRefus() { return motifRefus; }
    public OrigineAnnulation getOrigineAnnulation() { return origineAnnulation; }
    public Instant getDateAnnulation() { return dateAnnulation; }
    public Instant getRappelEnvoyeLe() { return rappelEnvoyeLe; }
    public Instant getEcheanceReponse() { return echeanceReponse; }
    public Instant getRelanceEnvoyeeLe() { return relanceEnvoyeeLe; }
    public Instant getEnAttenteDepuis() { return enAttenteDepuis; }
    public List<LigneRdv> getLignes() { return Collections.unmodifiableList(lignes); }
    public long getVersion() { return version; }

    @Override
    public boolean equals(Object autre) {
        if (this == autre) return true;
        if (!(autre instanceof Rdv rdv)) return false;
        // Par l'accesseur : l'autre objet peut être un mandataire Hibernate, dont les champs restent nuls.
        return id != null && id.equals(rdv.getId());
    }

    @Override
    public int hashCode() {
        return Rdv.class.hashCode();
    }
}