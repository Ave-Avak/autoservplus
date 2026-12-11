package be.autoservplus.identite.service;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.communication.service.LiensCourriel;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.identite.domain.TypeEvenementSecurite;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;

/**
 * Pouvoirs du super-administrateur sur les comptes du back-office (CdC 5.2.3) : créer un
 * administrateur, lui renvoyer son lien, réinitialiser un second facteur.
 *
 * <p><b>Aucun mot de passe ne transite par courriel.</b> Le compte naît avec l'empreinte
 * d'un secret aléatoire aussitôt jeté, le patron de l'anonymisation : la colonne est
 * NOT NULL et la vérification passe par l'encodeur, une valeur hors format échouerait
 * sur une exception au lieu d'un refus. Le titulaire choisit le sien en suivant un lien
 * à usage unique. Un mot de passe envoyé par courriel resterait lisible dans une boîte de
 * réception pendant des années. Un lien consomme ne vaut plus rien.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('SUPER_ADMINISTRATEUR')")
public class ComptesAdministrateursService {

    private static final Logger JOURNAL = LoggerFactory.getLogger(ComptesAdministrateursService.class);
    private static final SecureRandom ALEA = new SecureRandom();
    private static final String CHEMIN_DEFINITION = "/compte/definition?jeton=";

    private final UtilisateurRepository utilisateurs;
    private final PasswordEncoder encodeur;
    private final AuteurCourant auteurCourant;
    private final JournalSecuriteCompte journal;
    private final SecondFacteurService secondFacteur;
    private final RevocationSessions revocation;
    private final ServiceCourriel courriel;
    private final Clock horloge;
    private final LiensCourriel liens;

    public ComptesAdministrateursService(UtilisateurRepository utilisateurs, PasswordEncoder encodeur,
                                         AuteurCourant auteurCourant, JournalSecuriteCompte journal,
                                         SecondFacteurService secondFacteur,
                                         RevocationSessions revocation, ServiceCourriel courriel,
                                         Clock horloge, LiensCourriel liens) {
        this.utilisateurs = utilisateurs;
        this.liens = liens;
        this.encodeur = encodeur;
        this.auteurCourant = auteurCourant;
        this.journal = journal;
        this.secondFacteur = secondFacteur;
        this.revocation = revocation;
        this.courriel = courriel;
        this.horloge = horloge;
    }

    /**
     * Crée un administrateur sans mot de passe utilisable et lui envoie son lien.
     *
     * <p>Le compte reste {@code EN_ATTENTE_VALIDATION}, donc refusé à la connexion, tant
     * que le lien n'a pas été suivi. Le changement imposé est armé dès maintenant :
     * même si un mot de passe lui était posé par un autre chemin, il ne serait pas le
     * sien.</p>
     */
    @Transactional
    public Utilisateur creerAdministrateur(String email, String prenom, String nom, String fonction) {
        Utilisateur auteur = exigerAuteur();
        String adresse = AdresseCourriel.normaliser(email);
        if (utilisateurs.existsByEmail(adresse)) {
            // Le super-administrateur peut apprendre qu'une adresse est prise : il n'est
            // pas l'anonyme que la neutralité des formulaires publics protège.
            throw new RefusTraduit("admin.administrateurs.erreur.adresse-prise",
                    "Un compte utilise deja cette adresse.");
        }
        Utilisateur administrateur = new Utilisateur(adresse, hachageInerte(), nom.strip(),
                prenom.strip(), TypeUtilisateur.ADMINISTRATEUR);
        administrateur.setFonction(fonction == null || fonction.isBlank() ? null : fonction.strip());
        JetonLien jeton = JetonLien.tirer();
        administrateur.preparerDefinitionMotDePasse(jeton.empreinte(),
                horloge.instant().plus(PremierMotDePasseService.VALIDITE_LIEN));
        try {
            utilisateurs.saveAndFlush(administrateur);
        } catch (DataIntegrityViolationException refus) {
            if (AdresseCourriel.violeLaCasse(refus)) {
                // La contrainte de casse de V55 : un message sous le champ, pas une erreur.
                throw new RefusTraduit(AdresseCourriel.CLE_REFUS_CASSE,
                        "Cette adresse contient un caractère qui ne peut pas être enregistré. Vérifiez-la ou utilisez-en une autre.");
            }
            throw refus;
        }

        journal.consigner(administrateur, TypeEvenementSecurite.ADMINISTRATEUR_CREE, auteur);
        journal.consigner(administrateur, TypeEvenementSecurite.LIEN_DEFINITION_ENVOYE, auteur);
        courriel.envoyerLienDefinitionMotDePasse(administrateur, liens.vers(CHEMIN_DEFINITION + jeton.clair()));
        JOURNAL.info("Administrateur {} cree par {}", administrateur.getReference(),
                auteur.getReference());
        return administrateur;
    }

    /** Renvoie le lien : le nouveau jeton remplace l'ancien, qui cesse aussitôt de valoir. */
    @Transactional
    public void renvoyerLienDefinition(UUID reference) {
        Utilisateur auteur = exigerAuteur();
        Utilisateur cible = parReference(reference);
        if (!cible.motDePasseADefinir()) {
            throw new RefusTraduit("admin.compte.lien.erreur.deja-defini",
                    "Ce compte a deja defini son mot de passe.");
        }
        JetonLien jeton = JetonLien.tirer();
        cible.preparerDefinitionMotDePasse(jeton.empreinte(),
                horloge.instant().plus(PremierMotDePasseService.VALIDITE_LIEN));
        journal.consigner(cible, TypeEvenementSecurite.LIEN_DEFINITION_ENVOYE, auteur);
        courriel.envoyerLienDefinitionMotDePasse(cible, liens.vers(CHEMIN_DEFINITION + jeton.clair()));
    }

    /**
     * Retire le second facteur d'un compte qui a perdu son téléphone et ses codes.
     *
     * <p>Toutes les sessions du compte tombent, et le titulaire est averti : une
     * réinitialisation demandée par un usurpateur doit se voir. Pour un compte du
     * back-office, la connexion suivante impose un nouvel enrôlement.</p>
     *
     * <p>Le délai de 48 h que la Stratégie (§17.4.3) prévoit avant qu'une réinitialisation
     * prenne effet n'est pas implémenté. Il supposerait une réinitialisation en attente, une
     * tâche planifiée qui l'applique et un moyen pour le titulaire de l'annuler. En V1, la
     * trace au journal, la coupure des sessions et l'avis au titulaire en tiennent lieu.</p>
     */
    @Transactional
    public void reinitialiserSecondFacteur(UUID reference) {
        Utilisateur auteur = exigerAuteur();
        Utilisateur cible = parReference(reference);
        if (auteur.getId().equals(cible.getId())) {
            // Son propre second facteur se retire depuis son profil, après mot de passe
            // et code. Le permettre ici en ferait un raccourci sans ces deux gardes.
            throw new RefusTraduit("admin.compte.mfa.erreur.soi-meme",
                    "Vous ne pouvez pas reinitialiser votre propre second facteur.");
        }
        if (!cible.secondFacteurActif() && !cible.enrolementEnCours()) {
            throw new RefusTraduit("admin.compte.mfa.erreur.inactif",
                    "Ce compte n a pas de second facteur.");
        }
        secondFacteur.retirer(cible);
        journal.consigner(cible, TypeEvenementSecurite.MFA_REINITIALISE, auteur);
        revocation.revoquer(cible.getEmail());
        courriel.envoyerAvisReinitialisationSecondFacteur(cible);
        JOURNAL.info("Second facteur du compte {} reinitialise par {}", cible.getReference(),
                auteur.getReference());
    }

    private Utilisateur parReference(UUID reference) {
        return utilisateurs.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Compte", reference.toString()));
    }

    private Utilisateur exigerAuteur() {
        Utilisateur auteur = auteurCourant.resoudre();
        if (auteur == null) {
            throw new IllegalStateException(
                    "Aucun auteur authentifie : une decision sur un compte doit etre imputable.");
        }
        return auteur;
    }

    private String hachageInerte() {
        byte[] secret = new byte[32];
        ALEA.nextBytes(secret);
        return encodeur.encode(Base64.getEncoder().encodeToString(secret));
    }
}
