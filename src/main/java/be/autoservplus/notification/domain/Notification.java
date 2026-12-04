package be.autoservplus.notification.domain;

import be.autoservplus.common.entity.BaseEntity;
import be.autoservplus.identite.domain.Utilisateur;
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
import jakarta.persistence.Table;
import org.hibernate.annotations.SQLRestriction;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Notification in-app adressee a un membre (BL-6). Table {@code notification} du
 * socle V7, restee vide jusqu ici.
 *
 * <p><b>Append-only du point de vue du contenu.</b> Le type, le membre, l argument et
 * la date d envoi sont poses a la creation et ne changent plus : une notification
 * relate un fait passe, le reecrire reviendrait a falsifier ce qui a ete annonce.
 * Seule la lecture evolue ({@link #marquerLue}), et une seule fois.</p>
 *
 * <p><b>Valeurs, pas de phrase.</b> La notification garde jusqu'à trois valeurs (numéros
 * métier, motif saisi par le garage) et compose son texte à l'affichage, dans la langue
 * du lecteur. Jamais un montant, une adresse ni une plaque. Le motif d'une annulation par
 * le garage y entre depuis V89_6 : il est lu sur la page authentifiée des notifications,
 * la même que celle de la commande où il figure déjà, et le courriel le porte aussi.</p>
 *
 * <p><b>Cible.</b> Le type et la référence de l'objet dont elle parle, d'où se construit
 * son lien ({@link CibleNotification}). Une notification d'avant V89_6 n'en a pas et
 * s'affiche sans lien.</p>
 *
 * <p>La suppression logique de {@link BaseEntity} est filtree par
 * {@code @SQLRestriction}, comme partout dans le projet.</p>
 */
@Entity
@Table(name = "notification")
@SQLRestriction("deleted_at IS NULL")
public class Notification extends BaseEntity {

    /** Longueur de la colonne {@code titre} du socle V7 : la trace y est tronquee. */
    private static final int LONGUEUR_TITRE = 150;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "membre_id", nullable = false, updatable = false)
    private Utilisateur membre;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", length = 40, nullable = false, updatable = false)
    private TypeNotification type;

    @Column(name = "titre", length = LONGUEUR_TITRE, nullable = false, updatable = false)
    private String titre;

    /**
     * Argument metier du message (numero de commande, de rendez-vous...), stocke dans la
     * colonne {@code corps} du socle. Ce n est pas une phrase : le texte affiche est
     * resolu a la lecture depuis {@link TypeNotification}, dans la langue du lecteur.
     */
    @Column(name = "corps", nullable = false, updatable = false)
    private String corps;

    @Column(name = "valeur_2", updatable = false)
    private String valeur2;

    @Column(name = "valeur_3", updatable = false)
    private String valeur3;

    @Enumerated(EnumType.STRING)
    @Column(name = "cible_type", length = 20, updatable = false)
    private CibleNotification.Objet cibleType;

    @Column(name = "cible_reference", updatable = false)
    private UUID cibleReference;

    @Enumerated(EnumType.STRING)
    @Column(name = "statut", length = 20, nullable = false)
    private StatutNotification statut;

    @Enumerated(EnumType.STRING)
    @Column(name = "canal", length = 20, nullable = false, updatable = false)
    private CanalNotification canal;

    @Column(name = "date_envoi")
    private Instant dateEnvoi;

    @Column(name = "date_lecture")
    private Instant dateLecture;

    protected Notification() {
        // requis par JPA
    }

    /**
     * Cree une notification applicative non lue.
     *
     * @param traceFr libelle francais conserve dans la colonne {@code titre}, tronque
     *                a la longueur du socle. Sert de trace lisible en base, pas
     *                d affichage
     * @param argument numero metier passe au message i18n. Jamais de donnee sensible
     */
    public Notification(Utilisateur membre, TypeNotification type, String traceFr,
                        String argument, Instant maintenant) {
        this(membre, type, traceFr, null, List.of(Objects.requireNonNull(argument, "argument")), maintenant);
    }

    /**
     * Crée une notification applicative non lue qui mène à son objet.
     *
     * @param cible  objet dont elle parle, nul s'il n'y a rien à ouvrir
     * @param valeurs une à trois valeurs du texte, dans l'ordre de ses arguments
     */
    public Notification(Utilisateur membre, TypeNotification type, String traceFr,
                        CibleNotification cible, List<String> valeurs, Instant maintenant) {
        Objects.requireNonNull(valeurs, "valeurs");
        if (valeurs.isEmpty() || valeurs.size() > 3) {
            throw new IllegalArgumentException("Une notification porte une à trois valeurs.");
        }
        this.membre = Objects.requireNonNull(membre, "membre");
        this.type = Objects.requireNonNull(type, "type");
        this.corps = Objects.requireNonNull(valeurs.get(0), "argument");
        this.valeur2 = valeurs.size() > 1 ? valeurs.get(1) : null;
        this.valeur3 = valeurs.size() > 2 ? valeurs.get(2) : null;
        if (cible != null) {
            this.cibleType = cible.objet();
            this.cibleReference = cible.reference();
        }
        this.titre = tronquer(Objects.requireNonNull(traceFr, "traceFr"));
        this.statut = StatutNotification.NON_LUE;
        this.canal = CanalNotification.APPLICATION;
        this.dateEnvoi = Objects.requireNonNull(maintenant, "maintenant");
    }

    /**
     * Marque la notification lue. <b>Idempotent</b> : un second appel ne deplace pas la
     * date de lecture. Le membre peut rouvrir sa liste ou rejouer le formulaire. La
     * premiere lecture est celle qui compte, et l ecraser fausserait la seule donnee
     * temporelle de la ligne.
     */
    public void marquerLue(Instant maintenant) {
        if (statut == StatutNotification.NON_LUE) {
            this.statut = StatutNotification.LUE;
            this.dateLecture = Objects.requireNonNull(maintenant, "maintenant");
        }
    }

    public boolean estNonLue() {
        return statut == StatutNotification.NON_LUE;
    }

    private static String tronquer(String valeur) {
        return valeur.length() <= LONGUEUR_TITRE ? valeur : valeur.substring(0, LONGUEUR_TITRE);
    }

    public Long getId() { return id; }
    public Utilisateur getMembre() { return membre; }
    public TypeNotification getType() { return type; }
    public String getTitre() { return titre; }
    public String getCorps() { return corps; }

    /** Valeurs du texte, dans l'ordre de ses arguments : la première, puis les autres s'il y en a. */
    public List<String> valeurs() {
        List<String> valeurs = new ArrayList<>(3);
        valeurs.add(corps);
        if (valeur2 != null) {
            valeurs.add(valeur2);
        }
        if (valeur3 != null) {
            valeurs.add(valeur3);
        }
        return valeurs;
    }

    /** Objet de la notification, vide pour une notification sans lien. */
    public java.util.Optional<CibleNotification> cible() {
        return cibleType == null ? java.util.Optional.empty()
                : java.util.Optional.of(new CibleNotification(cibleType, cibleReference));
    }
    public StatutNotification getStatut() { return statut; }
    public CanalNotification getCanal() { return canal; }
    public Instant getDateEnvoi() { return dateEnvoi; }
    public Instant getDateLecture() { return dateLecture; }
}
