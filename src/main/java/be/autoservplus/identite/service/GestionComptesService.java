package be.autoservplus.identite.service;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.identite.domain.ChampCompte;
import be.autoservplus.identite.domain.ChangementChamp;
import be.autoservplus.identite.domain.HistoriqueStatutUtilisateur;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.identite.domain.ModificationCompte;
import be.autoservplus.identite.domain.StatutUtilisateur;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.HistoriqueStatutUtilisateurRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Gestion des comptes depuis le back-office (CdC 5.2.3).
 *
 * <p><b>La suspension n'a rien à faire du chemin d'authentification.</b>
 * {@code UtilisateurDetailsService} construit déjà le {@code UserDetails} avec
 * {@code .disabled(statut != ACTIF)} : écrire {@code SUSPENDU} suffit à refuser toute
 * nouvelle connexion. Ce service écrit donc le statut, le journalise, et rien de
 * plus, aucune garde à ajouter ailleurs.</p>
 *
 * <p><b>Ce qu'il ne fait PAS, et qu'il faut savoir dire.</b> {@code disabled} est lu
 * dans {@code loadUserByUsername}, donc <b>à l'authentification seulement</b> : une
 * session déjà ouverte survit à la suspension jusqu'à son expiration. C'est la limite
 * que le registre de sessions traite, et c'est la même cause que la session non
 * coupée au changement d'adresse.</p>
 *
 * <p><b>Les quatre gardes, et pourquoi chacune.</b></p>
 * <ul>
 *   <li><b>Pas d'auto-suspension</b> : un administrateur qui se suspend se ferme la
 *       porte, et personne d'autre ne peut nécessairement la rouvrir. Le refus est
 *       plus utile que la liberté.</li>
 *   <li><b>Il doit rester un super-administrateur actif</b> : suspendre le dernier
 *       rendrait la création d'administrateurs définitivement impossible, un système
 *       dont on ne peut plus sortir sans accès à la base.</li>
 *   <li><b>Un administrateur n'agit pas sur un autre compte privilégié</b> : les
 *       pouvoirs sur le back-office sont exclusifs au super-administrateur. Sans
 *       cela, deux administrateurs pourraient se suspendre mutuellement.</li>
 *   <li><b>Le motif est obligatoire à la suspension</b> : c'est ce que le journal
 *       aura à montrer des mois plus tard, quand le geste ne sera plus dans la
 *       mémoire de personne.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMINISTRATEUR')")
public class GestionComptesService {

    private static final Logger JOURNAL = LoggerFactory.getLogger(GestionComptesService.class);

    private final UtilisateurRepository utilisateurs;
    private final HistoriqueStatutUtilisateurRepository historique;
    private final AuteurCourant auteurCourant;
    private final RevocationSessions revocation;
    private final HistoriqueModificationsCompte historiqueCompte;
    private final GardeAdresseCommande gardeAdresse;
    private final ServiceCourriel courriel;
    private final Clock horloge;

    public GestionComptesService(UtilisateurRepository utilisateurs,
                                 HistoriqueStatutUtilisateurRepository historique,
                                 AuteurCourant auteurCourant, RevocationSessions revocation,
                                 HistoriqueModificationsCompte historiqueCompte,
                                 GardeAdresseCommande gardeAdresse, ServiceCourriel courriel,
                                 Clock horloge) {
        this.utilisateurs = utilisateurs;
        this.historique = historique;
        this.auteurCourant = auteurCourant;
        this.revocation = revocation;
        this.historiqueCompte = historiqueCompte;
        this.gardeAdresse = gardeAdresse;
        this.courriel = courriel;
        this.horloge = horloge;
    }

    // --- lectures ---------------------------------------------------------------------

    /**
     * Membres dont le nom, le prénom ou l'adresse contient le filtre, dans le statut
     * demandé ou dans tous les statuts.
     */
    public Page<Utilisateur> membres(String filtre, StatutUtilisateur statut, Pageable pagination) {
        // Motif composé ICI : sans recherche il vaut simplement %, ce qui rend tout le
        // monde sans qu'aucun paramètre nul n'ait à être typé par la base.
        String motif = filtre == null || filtre.isBlank()
                ? "%"
                : "%" + filtre.strip().toLowerCase(Locale.ROOT) + "%";
        return utilisateurs.rechercherMembres(motif,
                statut == null ? EnumSet.allOf(StatutUtilisateur.class) : EnumSet.of(statut), pagination);
    }

    /** Comptes du back-office : les deux natures privilégiées, jamais les membres. */
    @PreAuthorize("hasRole('SUPER_ADMINISTRATEUR')")
    public List<Utilisateur> comptesPrivilegies() {
        return utilisateurs.findByTypeUtilisateurInOrderByNomAscPrenomAsc(
                List.of(TypeUtilisateur.ADMINISTRATEUR, TypeUtilisateur.SUPER_ADMINISTRATEUR));
    }

    public Utilisateur parReference(UUID reference) {
        return utilisateurs.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Compte", reference.toString()));
    }

    public List<HistoriqueStatutUtilisateur> historiqueDe(Utilisateur compte) {
        return historique.historiqueDe(compte.getId());
    }

    public List<ModificationCompte> modificationsDe(Utilisateur compte) {
        return historiqueCompte.historiqueDe(compte);
    }

    /**
     * Membre dont l'administrateur peut modifier les coordonnées.
     *
     * @throws RefusTraduit compte du back-office, réservé au super-administrateur et
     *                      hors de ce formulaire, ou compte supprimé
     */
    public Utilisateur membreModifiable(UUID reference) {
        Utilisateur cible = parReference(reference);
        if (cible.getTypeUtilisateur() != TypeUtilisateur.MEMBRE) {
            throw new RefusTraduit("admin.compte.modification.erreur.membre",
                    "Seules les coordonnées d'un membre se modifient ici.");
        }
        if (cible.getStatut() == StatutUtilisateur.SUPPRIME) {
            throw new RefusTraduit("admin.compte.modification.erreur.supprime",
                    "Ce compte est supprimé : ses coordonnées ne se modifient plus.");
        }
        return cible;
    }

    // --- écritures --------------------------------------------------------------------

    /**
     * Suspend un compte : il ne pourra plus se connecter.
     *
     * @param motif obligatoire : voir la garde correspondante
     * @throws RegleMetierException si une des quatre gardes s'y oppose
     */
    @Transactional
    public Utilisateur suspendre(UUID reference, String motif) {
        Utilisateur cible = parReference(reference);
        Utilisateur auteur = exigerAuteur();

        exigerPouvoirSurLaCible(auteur, cible);
        exigerNonSoiMeme(auteur, cible);

        if (motif == null || motif.isBlank()) {
            throw new RefusTraduit(
                    "admin.comptes.erreur.motif",
                    "Indiquez le motif de la suspension : il figurera au journal.");
        }
        if (cible.getStatut() == StatutUtilisateur.SUSPENDU) {
            throw new RefusTraduit(
                    "admin.comptes.erreur.deja-suspendu",
                    "Ce compte est deja suspendu.");
        }
        if (cible.getStatut() == StatutUtilisateur.SUPPRIME) {
            throw new RefusTraduit(
                    "admin.comptes.erreur.supprime",
                    "Ce compte est supprime : il ne se suspend plus.");
        }

        // Le dernier super-administrateur actif ne se suspend pas : le décompte
        // EXCLUT la cible, donc il rend ce qu'il resterait après le geste.
        if (cible.estSuperAdministrateur()
                && utilisateurs.compterSuperAdministrateursActifsSauf(cible.getId()) == 0) {
            throw new RefusTraduit(
                    "admin.comptes.erreur.dernier-super-admin",
                    "C est le dernier super-administrateur actif : le suspendre fermerait "
                            + "definitivement la gestion des comptes.");
        }

        Utilisateur suspendu = transiter(cible, Utilisateur::suspendre, auteur,
                motif.strip());

        // Les sessions déjà ouvertes tombent AUSSI. Sans cela, la suspension serait
        // immédiate pour toute nouvelle connexion et differee pour celle qui est en
        // cours : l'inverse de ce qu'on attend d'une mesure prise en urgence. Le
        // registre ne porte que des sessions de cette instance : voir la limite
        // enoncee a RegistreSessionsConfig.
        revocation.revoquer(suspendu.getEmail());
        return suspendu;
    }

    /** Réactive un compte suspendu. Le motif n'a pas d'objet ici. */
    @Transactional
    public Utilisateur reactiver(UUID reference) {
        Utilisateur cible = parReference(reference);
        Utilisateur auteur = exigerAuteur();

        exigerPouvoirSurLaCible(auteur, cible);

        if (cible.getStatut() != StatutUtilisateur.SUSPENDU) {
            throw new RefusTraduit(
                    "admin.comptes.erreur.non-suspendu",
                    "Seul un compte suspendu se reactive.");
        }

        return transiter(cible, Utilisateur::reactiver, auteur, null);
    }

    /**
     * Modifie les coordonnées d'un membre, à sa demande explicite (A12).
     *
     * <p>Chaque champ changé laisse une ligne d'historique avec le motif, qui note la
     * demande. Le titulaire reçoit ensuite un avis qui nomme les champs sans leurs
     * valeurs : il apprend qu'on a touché à son compte, et un courriel lu par un tiers
     * ne livre pas sa nouvelle adresse. Un formulaire renvoyé sans changement n'écrit
     * rien et n'avertit personne.</p>
     *
     * @return les champs modifiés, vide si rien n'a changé
     * @throws RefusTraduit         cible hors des membres, compte supprimé, motif absent
     *                              ou trop long
     * @throws RegleMetierException adresse effacée alors qu'une commande attend son paiement
     */
    @Transactional
    public List<ChampCompte> modifierMembre(UUID reference, String motif, String prenom,
                                            String nom, String telephone, String rue,
                                            String numeroRue, String codePostal,
                                            String localite, String pays, Langue langue) {
        Utilisateur cible = membreModifiable(reference);
        Utilisateur auteur = exigerAuteur();
        if (motif == null || motif.isBlank()) {
            throw new RefusTraduit("admin.compte.modification.motif.obligatoire",
                    "Indiquez la demande du membre : elle figurera à l'historique.");
        }
        if (motif.strip().length() > ModificationCompte.MOTIF_MAX) {
            throw new RefusTraduit("admin.compte.modification.motif.longueur",
                    "Le motif dépasse 500 caractères.");
        }
        gardeAdresse.exigerAdresseConservee(cible, rue, codePostal, localite);

        List<ChangementChamp> changements = cible.modifierProfil(prenom, nom, telephone, rue,
                numeroRue, codePostal, localite, pays, langue);
        if (changements.isEmpty()) {
            return List.of();
        }
        historiqueCompte.consigner(cible, changements, auteur, motif.strip());
        List<ChampCompte> champs = changements.stream().map(ChangementChamp::champ).toList();
        courriel.envoyerAvisModificationCompte(cible, champs);
        JOURNAL.info("Compte {} : {} champ(s) modifie(s) par {}",
                cible.getReference(), champs.size(), auteur.getReference());
        return champs;
    }

    private Utilisateur transiter(Utilisateur cible, Consumer<Utilisateur> geste,
                                  Utilisateur auteur, String motif) {
        StatutUtilisateur avant = cible.getStatut();
        geste.accept(cible);
        StatutUtilisateur vers = cible.getStatut();

        // Même transaction que la transition : un journal écrit après coup pourrait
        // manquer si la transaction échoue, et un statut sans trace est précisément
        // ce que cette table existe pour empêcher.
        historique.save(new HistoriqueStatutUtilisateur(
                cible, avant, vers, Instant.now(horloge), auteur, motif));

        JOURNAL.info("Compte {} : {} -> {} par {}",
                cible.getReference(), avant, vers, auteur.getReference());
        return cible;
    }

    // --- gardes -----------------------------------------------------------------------

    /**
     * L'auteur doit être identifiable. Contrairement aux journaux d'intervention, dont
     * l'auteur peut être nul parce qu'une tache planifiée les alimente, une suspension
     * est toujours une décision humaine : une trace sans auteur y serait un défaut.
     */
    private Utilisateur exigerAuteur() {
        Utilisateur auteur = auteurCourant.resoudre();
        if (auteur == null) {
            throw new IllegalStateException(
                    "Aucun auteur authentifie : une decision sur un compte doit etre imputable.");
        }
        return auteur;
    }

    /**
     * Un administrateur ordinaire n'agit que sur des membres. Les comptes du
     * back-office sont réservés au super-administrateur.
     */
    private void exigerPouvoirSurLaCible(Utilisateur auteur, Utilisateur cible) {
        if (cible.estAdministrateur() && !auteur.estSuperAdministrateur()) {
            throw new RefusTraduit(
                    "admin.comptes.erreur.pouvoir",
                    "Seul un super-administrateur agit sur un compte du back-office.");
        }
    }

    /**
     * Personne ne se suspend soi-même. Un super-administrateur qui le ferait se
     * fermerait la porte, et rien ne garantit qu'un autre puisse la rouvrir.
     */
    private void exigerNonSoiMeme(Utilisateur auteur, Utilisateur cible) {
        if (auteur.getId().equals(cible.getId())) {
            throw new RefusTraduit(
                    "admin.comptes.erreur.soi-meme",
                    "Vous ne pouvez pas suspendre votre propre compte.");
        }
    }
}
