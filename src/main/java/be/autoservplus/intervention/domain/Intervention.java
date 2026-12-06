package be.autoservplus.intervention.domain;

import be.autoservplus.common.exception.TransitionRefusee;
import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.common.ReserveAuxTests;
import be.autoservplus.common.entity.BaseEntity;
import be.autoservplus.reservation.domain.LigneRdv;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.reservation.domain.Vehicule;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Travail effectue sur un vehicule au garage. Peut naitre d un rendez-vous
 * (constructeur ici) ou d une entree directe (constructeur futur, hors V1).
 *
 * <p>La machine a etats est portee par l entite. Les transitions autorisees
 * sont encapsulees dans {@link StatutIntervention#peutPasserA} et une transition
 * interdite leve {@link IllegalStateException}. {@code @Version} protege les
 * ecritures concurrentes : deux mecaniciens ne peuvent pas modifier la meme
 * intervention en meme temps.</p>
 *
 * <p>Le mot cle {@code commentaireAdmin} est visible du client dans son ecran
 * de suivi (F17). {@link #noteInterne} est son pendant réservé au garage (A16).</p>
 */
@Entity
@Table(name = "intervention")
@SQLRestriction("deleted_at IS NULL")
public class Intervention extends BaseEntity {

    /**
     * Coefficient de RM-15 : « un depassement de plus de dix pour cent du devis
     * exige un accord expres du client avant poursuite » (dictionnaire, commentaire
     * de {@code intervention.depassement_notifie}).
     */
    private static final BigDecimal SEUIL_RM15 = new BigDecimal("1.10");

    /** Borne de {@code intervention.note_interne}, en caractères (V44). */
    public static final int LONGUEUR_NOTE_INTERNE = 2000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    @Column(name = "numero", nullable = false, updatable = false, length = 20)
    private String numero;

    // rdv_id est NULLABLE en base : une intervention peut naitre d une entree
    // directe au garage. En V1, ce constructeur n en cree que depuis un RDV.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rdv_id")
    private Rdv rdv;

    /**
     * Commande de services payee dont cette intervention execute les lignes (F12-b).
     *
     * <p><b>Seconde origine, exclusive de {@link #rdv}</b> : CHECK
     * {@code ck_intervention_origine_unique}. Les deux nuls restent admis : c est
     * l entree directe au garage que le socle prevoit. Ce lien est ce qui permet a F30
     * de savoir si un service vendu sous renonciation VI.53 a ete pleinement
     * execute.</p>
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "commande_id")
    private Commande commande;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicule_id", nullable = false)
    private Vehicule vehicule;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "statut", nullable = false, length = 30)
    private StatutIntervention statut = StatutIntervention.PLANIFIEE;

    @Column(name = "commentaire_admin", columnDefinition = "text")
    private String commentaireAdmin;

    /**
     * Note de l'atelier, jamais montrée au membre (A16). Aucune vue, aucun gabarit ni
     * aucune notification destinés au membre ne la lisent. Elle reste pourtant une
     * donnée personnelle de celui-ci : l'export F22 la restitue et la suppression de
     * compte F23 la vide.
     *
     * <p>Colonne propre plutôt que {@code diagnostic}, que le socle a posée et que rien
     * n'emploie : ce nom est gardé pour un diagnostic que le membre lira un jour.</p>
     */
    @Column(name = "note_interne", length = LONGUEUR_NOTE_INTERNE)
    private String noteInterne;

    /**
     * Devis initial HTVA, fige a la creation depuis les lignes du RDV. Reference de
     * comparaison de RM-15 : le seuil se calcule sur ce montant, jamais sur un total
     * recalcule apres coup, sinon chaque ajout deplacerait la base de comparaison et
     * aucun depassement ne serait jamais atteint.
     *
     * <p>Colonne {@code montant_devis_htva} posee des V5 (dictionnaire, RM-15) et
     * restee vide jusqu au mapping de ce lot. V21 la passe NOT NULL : une intervention
     * sans devis rendrait le seuil incalculable, et la regle s eteindrait sans bruit.
     * {@link #devisReferenceHtva()} conserve un repli pour l instance encore transiente,
     * avant que la base n ait son mot a dire.</p>
     */
    @Column(name = "montant_devis_htva", nullable = false, precision = 10, scale = 2)
    private BigDecimal montantDevisInitialHtva;

    @Column(name = "debut_reel")
    private Instant debutReel;

    @Column(name = "fin_reelle")
    private Instant finReelle;

    /**
     * Kilométrage lu au compteur à la clôture. La colonne existe depuis V5 et n'était pas
     * lue : la facture d'atelier en a besoin (arrêté royal du 30 septembre 2004, art. 1).
     */
    @Column(name = "kilometrage_releve")
    private Integer kilometrageReleve;

    /**
     * Plaque et numéro de châssis du véhicule à la clôture (V89_4), imprimés sur le document
     * de fin de travaux avec le kilométrage relevé. Figés ici parce que le membre peut
     * ensuite corriger son véhicule. Vidés avec lui à l'effacement du compte : ce document
     * n'est pas une pièce comptable, contrairement à la facture, qui garde les siens.
     */
    @Column(name = "plaque_cloture", length = 15)
    private String plaqueCloture;

    @Column(name = "chassis_cloture", length = 20)
    private String chassisCloture;

    /** Châssis du véhicule remplacé par celui saisi à la clôture, confirmé par le garage (V89_8). */
    @Column(name = "chassis_remplace", length = 20)
    private String chassisRemplace;

    /**
     * Administrateur qui a confirmé un relevé inférieur au relevé précédent du véhicule
     * (V89_3), nul sinon. Trace du garage : elle ne s'affiche pas au client.
     */
    @Column(name = "releve_inferieur_confirme_par", length = 120)
    private String releveInferieurConfirmePar;

    @OneToMany(mappedBy = "intervention", cascade = CascadeType.ALL, orphanRemoval = true,
            fetch = FetchType.LAZY)
    private List<LigneIntervention> lignes = new ArrayList<>();

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    /**
     * Langue des libellés figés sur les lignes, fixée à la création : celle du membre si
     * le siège du garage l'admet, sinon sa langue par défaut. Une ligne saisie en texte
     * libre reste telle que l'atelier l'écrit.
     */
    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "langue_document", nullable = false, updatable = false, length = 2)
    private Langue langueDocument = Langue.fr;

    protected Intervention() {
        // requis par JPA
    }

    /**
     * Cree une intervention PLANIFIEE liee au rendez-vous fourni, avec une ligne
     * de main d oeuvre pre-remplie par prestation reservee. Prix et taux sont
     * recopies de la ligne du RDV, ils ont deja ete figes a la reservation.
     *
     * <p>Les lignes naissent {@code ajouteeEnCours = false}, donc {@code accordMembre}
     * a {@code null} et pour toujours : le membre les a acceptees en reservant, on ne
     * lui redemande pas un accord sur ce qu il a commande. Ce devis est
     * fige ici dans {@link #montantDevisInitialHtva} : c est l invariant que RM-15
     * compare. Le figer dans l entite plutot que dans le service garantit qu aucun
     * chemin de creation ne puisse produire une intervention sans devis de reference.</p>
     */
    @ReserveAuxTests
    public Intervention(String numero, Rdv rdv) {
        this(numero, rdv, Langue.fr);
    }

    /**
     * @param langueDocument langue dans laquelle les lignes tirées du catalogue se figent,
     *                       décidée par l'appelant comme pour une commande
     *                       ({@code IdentiteGarage.langueDuDocument})
     */
    public Intervention(String numero, Rdv rdv, Langue langueDocument) {
        this.langueDocument = Objects.requireNonNull(langueDocument, "langueDocument");
        this.reference = UUID.randomUUID();
        this.numero = Objects.requireNonNull(numero, "numero");
        this.rdv = Objects.requireNonNull(rdv, "rdv");
        this.vehicule = Objects.requireNonNull(rdv.getVehicule(), "rdv.vehicule");
        for (LigneRdv l : rdv.getLignes()) {
            LigneIntervention ligne = new LigneIntervention(this, l.getPrestation(),
                    BigDecimal.valueOf(l.getQuantite()), l.getPrixUnitaireHtva(), l.getTauxTva(), false,
                    l.getChoixPieces().orElse(null));
            ligne.executer(l.getLigneCommandeId());
            this.lignes.add(ligne);
        }
        this.montantDevisInitialHtva = totalDevisInitialHtva();
    }

    /**
     * Intervention nee d une commande de services payee (F12-b).
     *
     * <p><b>S ajoute a la creation depuis un RDV, ne la remplace pas.</b> Le constructeur
     * public reste celui du rendez-vous honore, et son invariant de creation atomique
     * (RM-14/15/16) est inchange. La machine a etats est la MEME quelle que soit
     * l origine : on n a pas dedouble les statuts.</p>
     *
     * <p>Les lignes reprennent les valeurs <b>figees a la commande</b> (prix, libelle,
     * taux) et non le catalogue du jour : c est ce que le client a paye qui fait foi,
     * comme partout ailleurs (RM-30).</p>
     *
     * <p>Le vehicule est <b>choisi par le garage</b> a la creation : la colonne est
     * {@code NOT NULL} et une prestation achetee en ligne n est rattachee a aucun
     * vehicule au moment de l achat. C est aussi le bon moment pour le demander :
     * l atelier sait sur quoi il va travailler.</p>
     *
     * @param lignes lignes de service de la commande, deja filtrees par l appelant
     */
    public static Intervention pourCommande(String numero, Commande commande,
                                            Vehicule vehicule, List<LignePanier> lignes) {
        Intervention it = new Intervention();
        it.reference = UUID.randomUUID();
        it.numero = Objects.requireNonNull(numero, "numero");
        it.commande = Objects.requireNonNull(commande, "commande");
        // Née d'une commande, l'intervention en reprend la langue : mêmes libellés.
        it.langueDocument = commande.getLangueDocument();
        it.vehicule = Objects.requireNonNull(vehicule, "vehicule");
        Objects.requireNonNull(lignes, "lignes");
        if (lignes.isEmpty()) {
            throw new IllegalArgumentException(
                    "Une intervention doit executer au moins une ligne de service.");
        }
        for (LignePanier ligne : lignes) {
            if (!ligne.estService()) {
                throw new IllegalArgumentException(
                        "Seules les lignes de service donnent lieu a une intervention.");
            }
            LigneIntervention executee = new LigneIntervention(it, ligne.getPrestation(),
                    BigDecimal.valueOf(ligne.getQuantite()), ligne.getPrixUnitaireHtva(), ligne.getTauxTva(),
                    false, ligne.getChoixPieces().orElse(null));
            executee.executer(ligne.getId());
            it.lignes.add(executee);
        }
        it.montantDevisInitialHtva = it.totalDevisInitialHtva();
        return it;
    }

    /**
     * Membre concerné, quelle que soit l'origine : celui du rendez-vous, celui de la
     * commande, ou à défaut le propriétaire du véhicule.
     *
     * <p>Centralise ce que plusieurs appelants faisaient à la main via
     * {@code getRdv().getMembre()}, expression qui levait une NPE dès qu'une intervention
     * ne venait pas d'un rendez-vous.</p>
     *
     * <p>Une intervention sans rendez-vous ni commande, l'entrée directe au garage que le
     * schéma admet (V32), a pour titulaire le propriétaire du véhicule. Il la lit déjà dans
     * l'historique de son véhicule : lui en refuser le suivi et la validation d'un
     * dépassement n'avait pas de sens. Rend {@code null} si le véhicule n'a plus de
     * propriétaire joignable, compte anonymisé compris : personne n'est alors prévenu.</p>
     */
    public Utilisateur titulaire() {
        if (rdv != null) {
            return rdv.getMembre();
        }
        if (commande != null) {
            return commande.getMembre();
        }
        Utilisateur proprietaire = vehicule == null ? null : vehicule.getMembre();
        return proprietaire == null || proprietaire.estAnonymise() ? null : proprietaire;
    }

    // --- transitions ---------------------------------------------------------------

    public void demarrer(Instant maintenant) {
        transitionVers(StatutIntervention.EN_COURS);
        if (debutReel == null) {
            debutReel = Objects.requireNonNull(maintenant, "maintenant");
        }
    }

    public void suspendre() {
        transitionVers(StatutIntervention.SUSPENDUE);
    }

    /**
     * Reprend le travail depuis SUSPENDUE ou ATTENTE_VALIDATION_MEMBRE. La
     * machine a etats garde les deux cas via {@code peutPasserA}. Le domaine
     * n a pas besoin de distinguer, le service peut proposer deux boutons
     * distincts a l ecran si necessaire.
     *
     * <p><b>RM-15</b> : le garage ne peut pas reprendre la main tant qu une ligne
     * attend la reponse du membre. La garde vit ici, pas dans le DTO qui masque
     * deja le bouton : masquer un bouton n empeche pas un POST direct.</p>
     */
    public void reprendre() {
        if (aDesLignesEnAttente()) {
            throw new IllegalStateException(
                    "Le membre doit d abord se prononcer sur le depassement de devis (RM-15).");
        }
        transitionVers(StatutIntervention.EN_COURS);
    }

    /**
     * Terminaison de l intervention. Ne peut se faire qu apres passage par
     * EN_COURS (la machine a etats interdit PLANIFIEE -> TERMINEE), donc
     * {@code debutReel} est toujours pose lorsqu on arrive ici. Le module
     * facturation (post-V1) branchera sa generation de facture sur cette
     * transition (RM-17).
     *
     * <p>Le kilométrage relevé se pose ici et ne change plus. Il est exigé de toute clôture,
     * qu'une ligne soit à facturer ou non : le document remis au client à la fin des travaux
     * le porte, et c'est le seul à le porter pour un travail payé d'avance. La machine à
     * états refuse en premier, pour qu'un dossier qui ne peut pas se clore le dise avant de
     * réclamer un relevé.</p>
     *
     * <p>La plaque et le numéro de châssis du véhicule se figent au même moment. Le châssis
     * doit donc être connu : le service l'enregistre sur le véhicule avant d'arriver ici.</p>
     *
     * @param kilometrageReleve kilométrage lu au compteur
     */
    public void terminer(Instant maintenant, Integer kilometrageReleve) {
        exigerTransition(StatutIntervention.TERMINEE);
        Objects.requireNonNull(maintenant, "maintenant");
        if (kilometrageReleve != null && kilometrageReleve < 0) {
            throw new IllegalArgumentException("Le kilométrage relevé ne peut pas être négatif.");
        }
        if (kilometrageReleve == null) {
            throw new IllegalStateException("Une intervention ne se clôt pas sans kilométrage relevé.");
        }
        if (vehicule.getNumeroChassis() == null) {
            throw new IllegalStateException(
                    "Une intervention ne se clôt pas sans le numéro de châssis de son véhicule.");
        }
        transitionVers(StatutIntervention.TERMINEE);
        this.finReelle = maintenant;
        this.kilometrageReleve = kilometrageReleve;
        this.plaqueCloture = vehicule.getPlaque();
        this.chassisCloture = vehicule.getNumeroChassis();
    }

    /** Annulation definitive de l intervention (avant, pendant, ou en pause). */
    public void annuler() {
        transitionVers(StatutIntervention.ANNULEE);
    }

    /**
     * Note que le relevé de la clôture, inférieur au relevé précédent du véhicule, a été
     * confirmé. Après la clôture seulement, et une fois : la trace ne se réécrit pas.
     */
    public void confirmerReleveInferieur(String administrateur) {
        if (statut != StatutIntervention.TERMINEE || releveInferieurConfirmePar != null) {
            throw new IllegalStateException("La confirmation d'un relevé suit sa clôture, une seule fois.");
        }
        this.releveInferieurConfirmePar = Objects.requireNonNull(administrateur, "administrateur");
    }

    private void transitionVers(StatutIntervention cible) {
        exigerTransition(cible);
        this.statut = cible;
    }

    private void exigerTransition(StatutIntervention cible) {
        if (!statut.peutPasserA(cible)) {
            throw new IllegalStateException(
                    "Transition d intervention interdite : %s vers %s.".formatted(statut, cible));
        }
    }

    // --- gestion des lignes et du commentaire (uniquement si editable) ---

    public void modifierCommentaireAdmin(String texte) {
        exigerEditable();
        this.commentaireAdmin = (texte == null || texte.isBlank()) ? null : texte.trim();
    }

    /**
     * Remplace la note interne. Ouverte dans tous les statuts, terminaux compris : la
     * note ne touche ni au travail ni à ce que le membre a accepté, et le garage peut
     * avoir à consigner un constat après la clôture. Un texte vide efface la note.
     *
     * @throws IllegalArgumentException au-delà de {@link #LONGUEUR_NOTE_INTERNE}
     *         caractères, avant toute modification
     */
    public void modifierNoteInterne(String texte) {
        String nettoye = (texte == null || texte.isBlank()) ? null : texte.strip();
        if (nettoye != null && nettoye.length() > LONGUEUR_NOTE_INTERNE) {
            throw new IllegalArgumentException(
                    "La note interne dépasse %d caractères.".formatted(LONGUEUR_NOTE_INTERNE));
        }
        this.noteInterne = nettoye;
    }

    /**
     * Ajoute une prestation au dossier, au prix du catalogue pour le choix des pièces retenu
     * par le garage. Refuse hors EN_COURS (RM-14) : voir {@link #exigerAjoutEnCours()}.
     *
     * @param choix choix des pièces, {@code null} quand la prestation n'en propose pas
     * @throws be.autoservplus.catalogue.domain.ChoixPiecesRefuseException choix absent alors
     *         qu'il est proposé, ou l'inverse
     */
    public LigneIntervention ajouterLigneMainOeuvre(Prestation prestation, BigDecimal quantite,
                                                    ChoixPieces choix) {
        exigerAjoutEnCours();
        return ajouter(new LigneIntervention(this, prestation, quantite,
                prestation.prixHtvaPour(choix), prestation.getTauxTva(), true, choix));
    }

    /** Prix fourni par l'appelant, pièces fournies par le garage si la prestation propose le choix. */
    @ReserveAuxTests
    public LigneIntervention ajouterLigneMainOeuvre(Prestation prestation, BigDecimal quantite,
                                                    BigDecimal prixUnitaireHtva, BigDecimal tauxTva) {
        exigerAjoutEnCours();
        return ajouter(new LigneIntervention(this, prestation, quantite,
                prixUnitaireHtva, tauxTva, true, prestation.choixParDefaut()));
    }

    private LigneIntervention ajouter(LigneIntervention ligne) {
        this.lignes.add(ligne);
        appliquerSeuilDepassement(ligne);
        return ligne;
    }

    /** Ajoute une piece detachee au dossier. Meme garde que la main d oeuvre (RM-14). */
    public LigneIntervention ajouterLignePiece(be.autoservplus.catalogue.domain.Piece piece,
                                               int quantite) {
        exigerAjoutEnCours();
        LigneIntervention ligne = new LigneIntervention(this, piece, quantite, true);
        this.lignes.add(ligne);
        appliquerSeuilDepassement(ligne);
        return ligne;
    }

    /**
     * <b>RM-14</b> : le CdC n autorise l ajout d une ligne que « en cours de
     * realisation ». La garde est ici, et non dans le service, pour la meme raison
     * que le blocage de {@link #reprendre()} : un invariant metier ne se defend pas
     * a la couche web.
     *
     * <p>Elle est plus stricte que {@link StatutIntervention#estEditable()}, qui
     * reste la regle du commentaire admin et du retrait de ligne. Trois etats
     * editables perdent donc le droit d ajout, chacun pour une raison propre :</p>
     * <ul>
     *   <li>PLANIFIEE : rien n a commence. C etait le trou de RM-15 : un ajout ici
     *       echappait au controle de seuil (voir {@link #appliquerSeuilDepassement}),
     *       et le devis pouvait grossir sans que le membre ne soit jamais consulte.</li>
     *   <li>SUSPENDUE : le travail est a l arret, le garage reprend d abord.</li>
     *   <li>ATTENTE_VALIDATION_MEMBRE : une question est deja posee au membre. On
     *       n en empile pas une seconde avant sa reponse.</li>
     * </ul>
     *
     * <p>Consequence structurelle : la seule facon d obtenir une ligne hors EN_COURS
     * est le devis initial, pose par le constructeur depuis les lignes du RDV. Toute
     * ligne passee par {@code ajouterLigne*} l a donc ete en EN_COURS, ou le seuil
     * RM-15 est evalue sans exception. Le controle couvre tous les cas par
     * construction, pas par enumeration.</p>
     */
    private void exigerAjoutEnCours() {
        if (!statut.accepteAjoutDeLigne()) {
            throw new IllegalStateException(
                    "Une ligne ne peut être ajoutée qu'en cours d'intervention (RM-14). "
                            + (statut == StatutIntervention.PLANIFIEE
                                    ? "Démarrez l'intervention d'abord."
                                    : "Statut actuel : %s.".formatted(statut)));
        }
    }

    // --- RM-15 : depassement de devis -----------------------------------------------

    /**
     * Applique RM-15 a la ligne qui vient d etre ajoutee : le total facturable est
     * compare au devis majore, et au-dela la ligne bascule en attente d accord,
     * l intervention avec elle.
     *
     * <p>Aucune garde de statut ici : {@link #exigerAjoutEnCours()} a deja etabli
     * que l intervention est EN_COURS. C est ce qui ferme le trou de RM-15, tant
     * que l ajout etait ouvert a PLANIFIEE, une exemption de statut vivait dans
     * cette methode et laissait passer un devis gonfle sans accord du membre.</p>
     *
     * <p>La comparaison est <b>cumulative</b> et porte sur le total, pas sur l apport
     * de la ligne seule : trois ajouts de 4 % chacun declenchent la regle, alors
     * qu aucun ne la declencherait isolement.</p>
     */
    private void appliquerSeuilDepassement(LigneIntervention nouvelle) {
        // La ligne naît sans réponse. Sous le seuil, le garage tranche d office : le
        // membre a accepte cette marge en acceptant le devis, on ne l interrompt pas
        // pour 2 %. Au-dela, la ligne reste sans reponse : c est la question posee.
        // Aucune ligne ne sort d ici indecise par omission : les deux cas ecrivent.
        if (totalProposeHtva().compareTo(seuilDepassementHtva()) <= 0) {
            nouvelle.accepter();
            return;
        }
        nouvelle.mettreEnAttente();
        transitionVers(StatutIntervention.ATTENTE_VALIDATION_MEMBRE);
    }

    /**
     * Devis de reference majore de 10 %, en HTVA. Le depassement est franchi
     * <b>strictement au-dela</b> : le CdC parle d un depassement « de plus de dix
     * pour cent », donc un total pile a 110 % du devis ne declenche rien. La
     * comparaison passe par {@code compareTo} et non {@code equals}, qui tiendrait
     * compte de l echelle et distinguerait a tort 53.90 de 53.900.
     */
    public BigDecimal seuilDepassementHtva() {
        return devisReferenceHtva().multiply(SEUIL_RM15).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Le membre accepte le depassement : les lignes en attente passent
     * {@code accordMembre = true}, entrent dans le total facturable, et le garage
     * reprend la main.
     */
    public void validerDepassement() {
        exigerAttenteValidation();
        lignesEnAttente().forEach(LigneIntervention::accepter);
        transitionVers(StatutIntervention.EN_COURS);
    }

    /**
     * Le membre refuse le depassement : les lignes proposees passent
     * {@code accordMembre = false} (conservees comme trace du defaut constate, hors
     * total, non executees) et le travail reprend sur le perimetre initial.
     */
    public void refuserDepassement() {
        exigerAttenteValidation();
        lignesEnAttente().forEach(LigneIntervention::refuser);
        transitionVers(StatutIntervention.EN_COURS);
    }

    private void exigerAttenteValidation() {
        if (statut != StatutIntervention.ATTENTE_VALIDATION_MEMBRE) {
            throw new IllegalStateException(
                    "Aucun depassement de devis n est en attente de reponse (statut %s)."
                            .formatted(statut));
        }
    }

    public List<LigneIntervention> lignesEnAttente() {
        return lignes.stream().filter(LigneIntervention::estEnAttenteValidation).toList();
    }

    public boolean aDesLignesEnAttente() {
        return lignes.stream().anyMatch(LigneIntervention::estEnAttenteValidation);
    }

    /**
     * Retire une ligne du dossier. Une ligne payée en ligne avec la commande ne se retire
     * pas : le client l'a payée et sa facture la porte. La défaire passe par l'annulation
     * de la commande, qui rembourse et émet la note de crédit.
     *
     * <p>Le retrait de la dernière ligne qui attend l'accord du client fait reprendre le
     * dossier : la question posée au client n'a plus d'objet (RM-15). Sans cette reprise, le
     * dossier restait en attente d'une réponse que rien ne demandait plus, et seule
     * l'annulation l'en sortait.</p>
     *
     * @throws TransitionRefusee ligne payée en ligne
     */
    public boolean retirerLigne(Long ligneId) {
        exigerEditable();
        if (lignes.stream().anyMatch(l -> ligneId.equals(l.getId()) && l.estPayeeEnLigne())) {
            throw new TransitionRefusee("admin.intervention.erreur.ligne-payee",
                    "Une ligne payée en ligne ne se retire pas du dossier.");
        }
        boolean retiree = this.lignes.removeIf(l -> ligneId.equals(l.getId()));
        if (retiree && statut == StatutIntervention.ATTENTE_VALIDATION_MEMBRE && !aDesLignesEnAttente()) {
            transitionVers(StatutIntervention.EN_COURS);
        }
        return retiree;
    }

    /** Total TVAC des lignes déjà payées en ligne avec la commande, que sa facture porte. */
    public BigDecimal totalPayeEnLigneTvac() {
        return lignes.stream().filter(LigneIntervention::estPayeeEnLigne)
                .map(LigneIntervention::totalTvac).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // --- pièces incluses (V77) -------------------------------------------------------

    public Optional<LigneIntervention> ligne(Long ligneId) {
        Objects.requireNonNull(ligneId, "ligneId");
        return lignes.stream().filter(l -> ligneId.equals(l.getId())).findFirst();
    }

    /**
     * Ajoute une pièce incluse à une ligne de forfait, ou change sa quantité. Ouvert tant que
     * l'intervention n'est ni terminée ni annulée, comme le retrait d'une ligne : les pièces
     * incluses ne changent pas le prix, elles n'ont pas la garde de RM-14, qui protège le devis.
     * Le garage les ajuste au travail réellement fait, jusqu'à la clôture qui les sort du stock.
     *
     * @throws PieceIncluseRefuseeException intervention close, ligne qui ne porte pas de pièces
     *                                      incluses, ou quantité inférieure à un
     */
    public ChangementPieceIncluse fixerPieceIncluse(LigneIntervention ligne, be.autoservplus.catalogue.domain.Piece piece,
                                                    int quantite) {
        return exigerLigneModifiable(ligne).fixerPieceIncluse(piece, quantite);
    }

    /** @throws PieceIncluseRefuseeException intervention close, ou pièce absente de la ligne */
    public ChangementPieceIncluse retirerPieceIncluse(LigneIntervention ligne, be.autoservplus.catalogue.domain.Piece piece) {
        return exigerLigneModifiable(ligne).retirerPieceIncluse(piece);
    }

    /** Copies de la composition sur toutes les lignes, pour le journal de la création. */
    public List<ChangementPieceIncluse> copieDesPiecesIncluses() {
        return lignes.stream().flatMap(l -> l.copie().stream()).toList();
    }

    private LigneIntervention exigerLigneModifiable(LigneIntervention ligne) {
        if (!statut.estEditable()) {
            throw PieceIncluseRefuseeException.close();
        }
        if (!lignes.contains(ligne)) {
            throw new IllegalArgumentException("La ligne n'appartient pas à cette intervention.");
        }
        return ligne;
    }

    private void exigerEditable() {
        if (!statut.estEditable()) {
            throw new IllegalStateException(
                    "L intervention est %s, ses lignes et son commentaire ne peuvent plus etre modifies."
                            .formatted(statut));
        }
    }

    // --- calculs -----------------------------------------------------------------

    /**
     * Devis initial recalcule : somme HTVA des seules lignes issues du RDV.
     * Sert a figer {@link #montantDevisInitialHtva} a la creation et de repli pour
     * les interventions anterieures au mapping de la colonne.
     */
    public BigDecimal totalDevisInitialHtva() {
        return sommeHtva(l -> !l.isAjouteeEnCours());
    }

    /**
     * Devis initial taxe comprise, sommé ligne à ligne comme {@link #totalProposeTvac()}, pour
     * que l'écart annoncé au membre soit la différence de deux montants calculés de la même
     * façon. Le seuil de RM-15 reste mesuré hors TVA sur {@link #devisReferenceHtva()}.
     */
    public BigDecimal totalDevisInitialTvac() {
        return lignes.stream()
                .filter(l -> !l.isAjouteeEnCours())
                .map(LigneIntervention::totalTvac)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Montant de reference de RM-15 : le devis fige, ou a defaut le devis recalcule
     * depuis les lignes d origine. Le repli couvre les interventions creees avant que
     * la colonne ne soit mappee. Sans lui, un {@code null} rendrait tout seuil
     * incalculable et desactiverait la regle sans que personne ne le voie.
     */
    public BigDecimal devisReferenceHtva() {
        return montantDevisInitialHtva != null ? montantDevisInitialHtva : totalDevisInitialHtva();
    }

    /**
     * Ce qui sera reellement facture : le devis initial, plus les seuls ajouts que le
     * membre a acceptes. Exclut donc a la fois les lignes <b>en attente</b> de sa
     * reponse et celles qu il a <b>refusees</b> : la premiere n est pas encore acquise,
     * la seconde ne le sera jamais. C est ce total, et lui seul, qui s affiche au
     * membre comme au garage.
     */
    public BigDecimal totalFacturableHtva() {
        return sommeHtva(LigneIntervention::estFacturable);
    }

    /**
     * Lignes de la facture d'atelier émise à la clôture (A15, RM-17, Q-H-41). Née d'une
     * commande payée, l'intervention a déjà sa facture pour les prestations achetées : seuls
     * les ajouts acceptés restent à facturer. Née d'un rendez-vous, toutes les lignes
     * facturables, sauf celles déjà payées en ligne avec leur commande. Une liste vide
     * signifie qu'aucune facture n'est émise.
     */
    public List<LigneIntervention> lignesAFacturer() {
        return lignes.stream()
                .filter(commande != null ? LigneIntervention::estAcceptee
                        : ligne -> ligne.estFacturable() && !ligne.estPayeeEnLigne())
                .toList();
    }

    /**
     * Total HTVA si le membre accepte tout ce qui lui est propose : facturable +
     * lignes en attente. Sert a lui presenter le montant sur lequel il se prononce.
     */
    public BigDecimal totalProposeHtva() {
        return sommeHtva(l -> !l.estRefusee());
    }

    /**
     * Ce que le membre paierait, taxe comprise, s'il accepte tout ce qui lui est proposé. Le
     * seuil de RM-15 se mesure hors TVA, mais c'est un montant à payer qu'il accepte.
     */
    public BigDecimal totalProposeTvac() {
        return lignes.stream()
                .filter(l -> !l.estRefusee())
                .map(LigneIntervention::totalTvac)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal totalFacturableTvac() {
        return lignes.stream()
                .filter(LigneIntervention::estFacturable)
                .map(LigneIntervention::totalTvac)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal sommeHtva(java.util.function.Predicate<LigneIntervention> filtre) {
        return lignes.stream()
                .filter(filtre)
                .map(LigneIntervention::totalHtva)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Date à laquelle l'intervention se range dans l'historique d'un véhicule (F21) :
     * le début réel du travail, à défaut le début du rendez-vous d'origine, à défaut
     * l'ouverture du dossier. Une intervention planifiée n'a pas encore de début réel
     * et doit pourtant prendre sa place dans la liste.
     */
    public Instant dateDeReference() {
        if (debutReel != null) {
            return debutReel;
        }
        if (rdv != null) {
            return rdv.getDebut();
        }
        return getCreatedAt();
    }

    // --- getters -----------------------------------------------------------------

    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public Langue getLangueDocument() { return langueDocument; }

    /** Langue dans laquelle une ligne tirée du catalogue fige son libellé. */
    Locale langueDesLibelles() {
        return Locale.forLanguageTag(langueDocument.name());
    }
    public String getNumero() { return numero; }
    public Rdv getRdv() { return rdv; }

    /**
     * Le dossier planifié suit le rendez-vous qui remplace le sien, tombé avant les travaux
     * (annulé, refusé, expiré, ou client absent) : même véhicule, mêmes prestations payées.
     * Un seul dossier par prestation, au lieu d'un dossier abandonné par rendez-vous manqué.
     */
    public void suivreLeRendezVous(Rdv nouveau) {
        Objects.requireNonNull(nouveau, "nouveau");
        if (statut != StatutIntervention.PLANIFIEE || rdv == null) {
            throw new IllegalStateException("Seul un dossier planifié né d'un rendez-vous suit le suivant.");
        }
        if (!vehicule.getId().equals(nouveau.getVehicule().getId())) {
            throw new IllegalStateException("Le rendez-vous suivant porte sur un autre véhicule.");
        }
        this.rdv = nouveau;
    }

    /** Lignes de commande payées en ligne que ce dossier exécute. */
    public java.util.Set<Long> lignesDeCommandeExecutees() {
        return lignes.stream().map(LigneIntervention::getLigneCommandeId)
                .filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet());
    }
    public Commande getCommande() { return commande; }
    public Vehicule getVehicule() { return vehicule; }
    public StatutIntervention getStatut() { return statut; }
    public String getCommentaireAdmin() { return commentaireAdmin; }
    public String getNoteInterne() { return noteInterne; }
    public Instant getDebutReel() { return debutReel; }
    public Instant getFinReelle() { return finReelle; }
    public Integer getKilometrageReleve() { return kilometrageReleve; }
    public String getReleveInferieurConfirmePar() { return releveInferieurConfirmePar; }
    public String getPlaqueCloture() { return plaqueCloture; }
    public String getChassisCloture() { return chassisCloture; }
    public String getChassisRemplace() { return chassisRemplace; }

    /**
     * Garde le numéro de châssis que le relevé de clôture remplace, confirmé par le garage :
     * le document de fin de travaux porte le nouveau, le dossier garde la trace de l'ancien.
     */
    public void garderChassisRemplace(String ancien) {
        this.chassisRemplace = Objects.requireNonNull(ancien, "ancien");
    }

    /**
     * Le dossier porte-t-il de quoi délivrer son document de fin de travaux : clos, avec la
     * plaque, le numéro de châssis et le kilométrage relevé ? Faux pour un dossier clos avant
     * que le relevé n'existe, et après l'effacement du compte de son titulaire.
     */
    public boolean porteSonDocumentDeCloture() {
        return statut == StatutIntervention.TERMINEE && kilometrageReleve != null
                && plaqueCloture != null && chassisCloture != null;
    }
    public BigDecimal getMontantDevisInitialHtva() { return montantDevisInitialHtva; }
    public List<LigneIntervention> getLignes() { return Collections.unmodifiableList(lignes); }
    public long getVersion() { return version; }

    @Override
    public boolean equals(Object autre) {
        if (this == autre) return true;
        if (!(autre instanceof Intervention intervention)) return false;
        // Par l'accesseur : l'autre objet peut être un mandataire Hibernate, dont les champs restent nuls.
        return id != null && id.equals(intervention.getId());
    }

    @Override
    public int hashCode() {
        return Intervention.class.hashCode();
    }
}
