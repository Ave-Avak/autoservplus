package be.autoservplus.messagerie.domain;

import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.common.entity.BaseEntity;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.intervention.domain.Intervention;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.SQLRestriction;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Fil de discussion entre un membre et l administration du garage (BL-5). Table
 * {@code conversation} du socle V7, restee vide jusqu ici.
 *
 * <p><b>Membre et garage, jamais membre et membre.</b> Le schema le dit deja : un seul
 * {@code membre_id}, et le camp d en face est designe par un role
 * ({@link RoleExpediteur#ADMINISTRATEUR}) et non par un second titulaire. Il n existe
 * donc aucun chemin par lequel deux clients se parleraient, et rien a bloquer entre
 * eux.</p>
 *
 * <p><b>Rattachement a une intervention, facultatif.</b> {@code intervention_id} est
 * la seule accroche prevue au socle et elle est nullable : un fil peut donc porter sur
 * des travaux precis ou rester libre. <b>Aucun rattachement a un rendez-vous ni a une
 * commande</b> : le schema n a pas ces colonnes, et le membre qui veut parler d une
 * commande ouvre un fil libre en citant sa reference dans le message. Ajouter ces
 * accroches supposerait une migration et un ecran qui fasse choisir le contexte
 * (evolution documentee, arbitree en faveur de l option sans migration).</p>
 *
 * <p><b>Cloture reversible.</b> {@code cloturee} ferme le fil sans le supprimer : la
 * trace reste lisible, et le garage peut rouvrir si le sujet revient. Un fil clos
 * n accepte plus de message : la garde vit ici et non dans le service, pour qu aucun
 * appelant ne puisse l oublier.</p>
 */
@Entity
@Table(name = "conversation")
@SQLRestriction("deleted_at IS NULL")
public class Conversation extends BaseEntity {

    /** Longueur de la colonne {@code sujet} du socle V7. */
    public static final int LONGUEUR_SUJET = 150;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", nullable = false, updatable = false)
    private UUID reference;

    /**
     * Désignation du fil hors de l'espace du membre (V71). La notification d'un
     * administrateur ne cite que lui : le sujet, texte libre du membre, y survivrait à la
     * suppression du compte.
     */
    @Column(name = "numero", length = 20, nullable = false, updatable = false)
    private String numero;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "membre_id", nullable = false, updatable = false)
    private Utilisateur membre;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "intervention_id", updatable = false)
    private Intervention intervention;

    /**
     * Rendez-vous dont parle le fil tant qu'il n'a pas de dossier (V89_8). Exclusif de
     * {@link #intervention} : un fil ouvert quand le dossier existe se rattache au dossier,
     * qui retrouve aussi celui de son rendez-vous.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rdv_id", updatable = false)
    private Rdv rdv;

    @Column(name = "sujet", length = LONGUEUR_SUJET, nullable = false, updatable = false)
    private String sujet;

    @Column(name = "cloturee", nullable = false)
    private boolean cloturee;

    @OneToMany(mappedBy = "conversation", cascade = CascadeType.ALL, orphanRemoval = true,
            fetch = FetchType.LAZY)
    @OrderBy("dateEnvoi ASC, id ASC")
    private List<Message> messages = new ArrayList<>();

    protected Conversation() {
        // requis par JPA
    }

    /**
     * Ouvre un fil au nom du membre.
     *
     * @param numero       numéro {@code FIL-AAAA-NNNN} attribué par le compteur annuel
     * @param intervention travaux concernes, ou {@code null} pour un fil libre
     * @throws IllegalArgumentException sujet vide
     */
    public Conversation(String numero, Utilisateur membre, Intervention intervention, String sujet) {
        this.numero = Objects.requireNonNull(numero, "numero");
        this.membre = Objects.requireNonNull(membre, "membre");
        Objects.requireNonNull(sujet, "sujet");
        String titre = sujet.strip();
        if (titre.isEmpty()) {
            throw new IllegalArgumentException("Le sujet est obligatoire.");
        }
        this.sujet = titre.length() <= LONGUEUR_SUJET ? titre : titre.substring(0, LONGUEUR_SUJET);
        this.intervention = intervention;
        this.reference = UUID.randomUUID();
        this.cloturee = false;
    }

    /**
     * Ouvre le fil d'un rendez-vous qui n'a pas encore de dossier.
     *
     * @throws IllegalArgumentException sujet vide
     */
    public static Conversation duRendezVous(String numero, Utilisateur membre,
                                            Rdv rdv, String sujet) {
        Conversation fil = new Conversation(numero, membre, null, sujet);
        fil.rdv = Objects.requireNonNull(rdv, "rdv");
        return fil;
    }

    /**
     * Ajoute un message au fil.
     *
     * @throws IllegalStateException fil clos : rouvrir est un geste explicite du
     *                               garage, pas un effet de bord de la reponse
     */
    public Message ajouter(Utilisateur expediteur, RoleExpediteur role, String corps,
                           Instant maintenant) {
        if (cloturee) {
            throw new IllegalStateException("Ce fil de discussion est clôturé.");
        }
        Message message = new Message(this, expediteur, role, corps, maintenant);
        messages.add(message);
        return message;
    }

    /** Marque lus les messages venus du camp oppose au lecteur. */
    public void marquerLuPar(RoleExpediteur lecteur, Instant maintenant) {
        messages.forEach(message -> message.marquerLuPar(lecteur, maintenant));
    }

    /**
     * Le dernier message du membre appelle-t-il un avis au garage ? Au plus un avis par
     * intervalle : un membre qui écrit trois messages en cinq minutes ne produit qu'un
     * courriel.
     *
     * <p>Les avis ne sont pas enregistrés, ils se rejouent : le premier message du membre en
     * appelle un, puis chaque message écrit au moins un intervalle après le dernier avis.
     * Le résultat est celui qu'aurait donné un horodatage conservé, sans colonne de plus.</p>
     */
    public boolean dernierMessageAppelleUnAvis(Duration intervalle) {
        Instant dernierAvis = null;
        boolean avis = false;
        for (Message message : messages) {
            if (message.getRole() != RoleExpediteur.MEMBRE) {
                continue;
            }
            avis = dernierAvis == null
                    || !message.getDateEnvoi().isBefore(dernierAvis.plus(intervalle));
            if (avis) {
                dernierAvis = message.getDateEnvoi();
            }
        }
        return avis && !messages.isEmpty() && messages.get(messages.size() - 1).getRole() == RoleExpediteur.MEMBRE;
    }

    public long nombreNonLusPar(RoleExpediteur lecteur) {
        return messages.stream().filter(message -> message.estNonLuPar(lecteur)).count();
    }

    public void cloturer() {
        this.cloturee = true;
    }

    public void rouvrir() {
        this.cloturee = false;
    }

    public boolean appartientA(String email) {
        return membre.getEmail().equals(email);
    }

    public Long getId() { return id; }
    public UUID getReference() { return reference; }
    public String getNumero() { return numero; }
    public Utilisateur getMembre() { return membre; }
    public Intervention getIntervention() { return intervention; }
    public Rdv getRdv() { return rdv; }
    public String getSujet() { return sujet; }
    public boolean isCloturee() { return cloturee; }
    public List<Message> getMessages() { return List.copyOf(messages); }
}
