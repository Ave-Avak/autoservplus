package be.autoservplus.reservation.domain;

import be.autoservplus.common.entity.BaseEntity;
import be.autoservplus.identite.domain.Utilisateur;
import jakarta.persistence.*;
import jakarta.validation.constraints.*;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Véhicule appartenant à un membre.
 *
 * <p>La plaque d'immatriculation est unique parmi les véhicules non supprimés : une
 * plaque peut être reattribuee par la DIV après radiation, donc l'unicité ne peut pas
 * porter sur l'ensemble de l'historique.</p>
 *
 * <p>Écart assumé à la règle du soft delete filtré par défaut (registre, AUD-28, Q-I4-1 a) :
 * pas de {@code @SQLRestriction} ici. Un véhicule retiré reste désigné par ses rendez-vous, ses
 * dossiers et ses factures pendant sept ans, et la restriction le faisait disparaître de toute
 * jointure : un rendez-vous ou un dossier d'un véhicule retiré quittait l'agenda et les listes du
 * garage, ou sa page répondait 404. Le parc actif du membre se filtre explicitement dans
 * {@code VehiculeRepository}.</p>
 */
@Entity
@Table(name = "vehicule")
public class Vehicule extends BaseEntity {

    /** Format belge courant : 1-ABC-123, ou anciens formats sur demande. */
    private static final String MOTIF_PLAQUE = "^[0-9]-[A-Z]{3}-[0-9]{3}$|^[A-Z0-9-]{1,15}$";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "membre_id", nullable = false)
    private Utilisateur membre;

    @NotBlank
    @Size(max = 15)
    @Pattern(regexp = MOTIF_PLAQUE, message = "{validation.plaque.format}")
    @Column(name = "plaque", nullable = false, length = 15)
    private String plaque;

    @NotBlank
    @Size(max = 60)
    @Column(name = "marque", nullable = false, length = 60)
    private String marque;

    @NotBlank
    @Size(max = 80)
    @Column(name = "modele", nullable = false, length = 80)
    private String modele;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "motorisation", nullable = false, length = 20)
    private Motorisation motorisation;

    @Min(1900)
    @Max(2100)
    @Column(name = "annee")
    private Short annee;

    @PositiveOrZero
    @Column(name = "kilometrage")
    private Integer kilometrage;

    @Size(max = 20)
    @Column(name = "numero_chassis", length = 20)
    private String numeroChassis;

    @Column(name = "actif", nullable = false)
    private boolean actif = true;

    protected Vehicule() {
        // requis par JPA
    }

    public Vehicule(Utilisateur membre, String plaque, String marque, String modele,
                    Motorisation motorisation) {
        this.reference = UUID.randomUUID();
        this.membre = Objects.requireNonNull(membre, "membre");
        this.plaque = normaliserPlaque(plaque);
        this.marque = Objects.requireNonNull(marque, "marque").trim();
        this.modele = Objects.requireNonNull(modele, "modele").trim();
        this.motorisation = Objects.requireNonNull(motorisation, "motorisation");
    }

    /** Met la plaque en majuscules et retire les espaces : 1-abc-123 devient 1-ABC-123. */
    public static String normaliserPlaque(String saisie) {
        Objects.requireNonNull(saisie, "plaque");
        return saisie.trim().toUpperCase().replace(" ", "");
    }

    /**
     * Numéro de châssis sans aucun espace et en majuscules, saisie vide ramenée à NULL
     * (Q-H-54) : un VIN ne contient jamais d'espace, et une chaîne vide enregistrée se lirait
     * comme un numéro connu. Aucun contrôle du format ISO 3779 (Q-H-55) : les véhicules
     * d'avant 1981 et certains véhicules importés ont un numéro hors norme, seule la longueur
     * de la colonne (20) borne la saisie.
     */
    public static String normaliserChassis(String saisie) {
        if (saisie == null) {
            return null;
        }
        String chassis = saisie.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        return chassis.isEmpty() ? null : chassis;
    }

    /**
     * Vérifie que le membre indiqué est bien le propriétaire.
     *
     * <p>La comparaison porte sur l'adresse et non sur l'identifiant technique : deux
     * entités non encore persistées ont un identifiant nul et ne seraient jamais
     * reconnues comme égales, ce qui rendrait la règle intestable.</p>
     */
    public boolean appartientA(Utilisateur candidat) {
        return membre != null && candidat != null
                && membre.getEmail().equals(candidat.getEmail());
    }

    public String designation() {
        return "%s %s (%s)".formatted(marque, modele, plaque);
    }

    /**
     * Met à jour le kilometrage.
     *
     * <p>Un compteur ne recule pas : une valeur inférieure à la précédente signale une
     * erreur de saisie ou une manipulation, et doit être refusée.</p>
     */
    public void mettreAJourKilometrage(int nouveauKilometrage) {
        if (nouveauKilometrage < 0) {
            throw new IllegalArgumentException("Le kilometrage ne peut pas etre negatif.");
        }
        if (kilometrage != null && nouveauKilometrage < kilometrage) {
            throw new IllegalArgumentException(
                    "Le kilometrage ne peut pas diminuer : %d releve, %d enregistre."
                            .formatted(nouveauKilometrage, kilometrage));
        }
        this.kilometrage = nouveauKilometrage;
    }

    /**
     * Reporte le kilométrage que le garage relève à la clôture d'un dossier, s'il dépasse le
     * dernier connu. Un relevé plus bas ne corrige pas le véhicule et n'est pas refusé non
     * plus : le chiffre connu vient souvent du membre, qui l'a saisi de mémoire, et c'est le
     * compteur lu à l'atelier qui s'imprime sur la facture.
     */
    public void reporterReleve(int kilometrageReleve) {
        if (kilometrage == null || kilometrageReleve > kilometrage) {
            this.kilometrage = kilometrageReleve;
        }
    }

    public void modifier(String marque, String modele, Motorisation motorisation,
                         Short annee, String numeroChassis) {
        this.marque = Objects.requireNonNull(marque, "marque").trim();
        this.modele = Objects.requireNonNull(modele, "modele").trim();
        this.motorisation = Objects.requireNonNull(motorisation, "motorisation");
        this.annee = annee;
        this.numeroChassis = normaliserChassis(numeroChassis);
    }

    /**
     * Vide le véhicule de ses données identifiantes et le retire du parc (F23).
     *
     * <p>Appliqué aux véhicules qu'un historique conservé empêche de supprimer
     * physiquement (rendez-vous, intervention, réservation de parking, toutes en
     * {@code ON DELETE RESTRICT}). La plaque est une donnée a caractère personnel :
     * elle identifie indirectement une personne auprès de la DIV. Le numéro de
     * châssis en est une autre, et le kilometrage renseigne sur les habitudes de
     * déplacement. Les trois partent.</p>
     *
     * <p><b>Marque, modèle, motorisation et année restent</b> : ils décrivent un
     * objet technique, ne désignent personne, et sont ce qui rend l'historique encore
     * lisible pour le garage.</p>
     *
     * <p><b>L'année a longtemps été effacée ici, par exces de prudence.</b> C'était une
     * incohérence : elle relève de la même catégorie que la marque et le modèle, une
     * caracteristique du véhicule, pas de son propriétaire. « Golf diesel de 2015 » ne
     * designe pas davantage quelqu'un que « Golf diesel ». Le critère retenu est net :
     * part ce qui identifie une personne (plaque, châssis) ou renseigne sur son
     * comportement (kilometrage). Reste ce qui décrit l'objet.</p>
     *
     * <p>La plaque de substitution doit rester unique : {@code uq_vehicule_plaque_active}
     * s'applique à tout véhicule non supprimé logiquement, y compris anonymisé.
     * L'appelant la dérive de l'identifiant technique.</p>
     */
    public void anonymiser(String plaqueMarqueur) {
        this.plaque = Objects.requireNonNull(plaqueMarqueur, "plaqueMarqueur");
        this.numeroChassis = null;
        // Le kilometrage part : il renseigne sur les habitudes de déplacement, donc
        // sur la personne. L'année reste : elle décrit l'objet, comme marque et
        // modèle. Voir le Javadoc pour le critère complet.
        this.kilometrage = null;
        this.actif = false;
    }

    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public Utilisateur getMembre() { return membre; }
    public String getPlaque() { return plaque; }
    public String getMarque() { return marque; }
    public String getModele() { return modele; }
    public Motorisation getMotorisation() { return motorisation; }
    public Short getAnnee() { return annee; }
    public void setAnnee(Short annee) { this.annee = annee; }
    public Integer getKilometrage() { return kilometrage; }
    public String getNumeroChassis() { return numeroChassis; }
    public void setNumeroChassis(String numeroChassis) { this.numeroChassis = normaliserChassis(numeroChassis); }
    public boolean isActif() { return actif; }

    @Override
    public boolean equals(Object autre) {
        if (this == autre) return true;
        if (!(autre instanceof Vehicule vehicule)) return false;
        // Par l'accesseur : l'autre objet peut être un mandataire Hibernate, dont les champs restent nuls.
        return id != null && id.equals(vehicule.getId());
    }

    @Override
    public int hashCode() {
        return Vehicule.class.hashCode();
    }
}