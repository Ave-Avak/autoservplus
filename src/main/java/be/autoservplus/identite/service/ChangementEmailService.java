package be.autoservplus.identite.service;

import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.communication.service.DetailsChangementEmailCourriel;
import be.autoservplus.communication.service.LiensCourriel;
import be.autoservplus.communication.service.ServiceCourriel;
import be.autoservplus.identite.domain.ChampCompte;
import be.autoservplus.identite.domain.ChangementChamp;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Changement d'adresse de courriel avec vérification préalable (CdC 5.2.2).
 *
 * <p><b>L'adresse ne bascule qu'une fois la nouvelle prouvée.</b> L'alternative
 * (appliquer tout de suite, vérifier ensuite) enferme hors de son compte tout membre
 * qui se trompe d'une lettre : l'adresse en base ne lui appartient plus, la
 * réinitialisation de mot de passe part vers une boîte qui n'existe pas, et plus rien
 * ne le rattache à sa ligne. L'erreur de saisie n'est pas un cas rare, c'est le cas
 * ordinaire.</p>
 *
 * <p><b>Trois gardes, de natures différentes.</b> Le mot de passe etablit QUI agit :
 * une session volée ne suffit pas à déplacer l'adresse, qui est la clé de toutes les
 * récupérations ultérieures. L'exigence d'une adresse d'origine déjà vérifiée empêche
 * d'enchaîner les adresses sans jamais en prouver aucune. Le lien envoyé à la nouvelle
 * adresse établit enfin qu'elle est joignable et contrôlée.</p>
 *
 * <p><b>Neutralité.</b> Le membre qui demande ne doit jamais apprendre si l'adresse
 * visée appartient déjà à quelqu'un : la réponse serait un oracle d'existence de
 * compte, sur un formulaire accessible à tout inscrit. Le service se comporte donc à
 * l'identique (même écran, même avis à l'ancienne adresse) et se contente de ne pas
 * envoyer le lien. Même parti que {@link MotDePasseService#demanderReinitialisation}
 * et {@link InscriptionService#demanderRenvoiVerification}.</p>
 */
@Service
public class ChangementEmailService {

    private static final Logger JOURNAL = LoggerFactory.getLogger(ChangementEmailService.class);

    /**
     * Validité volontairement courte. Ce jeton ne donne pas accès au compte (il
     * déplace seulement l'adresse) mais une demande qui traîne est une prise ouverte :
     * un lien reçu il y a des semaines s'applique encore alors que le membre a oublié
     * l'avoir demandé, et le simple fait de le suivre par curiosité ferait basculer le
     * compte.
     */
    public static final Duration VALIDITE_JETON = Duration.ofHours(2);

    private final UtilisateurRepository repository;
    private final ServiceCourriel courriel;
    private final PasswordEncoder encodeur;
    private final LimiteurDemandesCourriel limiteur;
    private final Clock horloge;
    private final LiensCourriel liens;
    private final HistoriqueModificationsCompte historique;

    public ChangementEmailService(UtilisateurRepository repository, ServiceCourriel courriel,
                                  PasswordEncoder encodeur,
                                  LimiteurDemandesCourriel limiteur, Clock horloge,
                                  LiensCourriel liens, HistoriqueModificationsCompte historique) {
        this.repository = repository;
        this.historique = historique;
        this.liens = liens;
        this.courriel = courriel;
        this.encodeur = encodeur;
        this.limiteur = limiteur;
        this.horloge = horloge;
    }

    /**
     * Enregistre une demande de changement et envoie les deux courriels.
     *
     * <p>Ne rend rien, et c'est le point : un résultat exploitable par l'appelant
     * finirait par être affiché, donc par distinguer les cas que la neutralité doit
     * confondre.</p>
     *
     * <p>Les refus portent une phrase française affichable, conformément au contrat de
     * {@link RegleMetierException}, et la clé i18n que le contrôleur rend à l'écran.
     * Aucun code RM : aucune règle du CdC ne les porte.</p>
     *
     * @throws ChangementEmailRefuseException si le mot de passe est faux, l'adresse
     *                              d'origine non vérifiée, l'adresse identique à
     *                              l'actuelle, ou le plafond de demandes atteint,
     *                              tous des refus qui ne parlent que du compte de
     *                              l'appelant
     */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public void demander(String emailCourant, String nouvelleAdresse, String motDePasse, String ip) {
        Utilisateur membre = repository.findByEmail(normaliser(emailCourant))
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", emailCourant));

        if (motDePasse == null || motDePasse.isEmpty()
                || !encodeur.matches(motDePasse, membre.getMotDePasseHache())) {
            JOURNAL.warn("Changement d adresse refuse : re-authentification echouee pour {}",
                    membre.getReference());
            throw new ChangementEmailRefuseException("changement-email.erreur.mot-de-passe",
                    "Mot de passe incorrect.");
        }

        // Une adresse d'origine non prouvée ne permet pas de conclure que le demandeur
        // contrôle le compte : il pourrait s'être inscrit avec l'adresse d'autrui et
        // s'en détacher avant que le titulaire ne s'en aperçoive.
        if (!membre.isEmailVerifie()) {
            throw new ChangementEmailRefuseException("changement-email.erreur.non-verifiee",
                    "Verifiez d abord votre adresse actuelle.");
        }

        String cible = normaliser(nouvelleAdresse);
        if (cible.equals(normaliser(membre.getEmail()))) {
            throw new ChangementEmailRefuseException("changement-email.erreur.identique",
                    "Cette adresse est deja la votre.");
        }

        // Le plafond précède toute lecture liée à la cible, comme pour les formulaires
        // publics : un décompte qui dépendrait de l'existence de l'adresse rendrait le
        // refus bavard.
        if (!limiteur.autoriser(cible, ip)) {
            throw new ChangementEmailRefuseException("changement-email.erreur.trop-de-demandes",
                    "Trop de demandes. Reessayez dans quelques minutes.");
        }

        String prenom = membre.getPrenom();
        String ancienne = membre.getEmail();

        if (adresseIndisponible(cible)) {
            // Rien vers la cible : l'aviser permettrait à tout inscrit d'expédier un
            // message a n'importe quel membre en devinant son adresse, plafond ou non.
            // Le journal garde le fait pour l'exploitant.
            JOURNAL.info("Changement d adresse sans effet pour {} : adresse cible indisponible.",
                    membre.getReference());
        } else {
            JetonLien jeton = JetonLien.tirer();
            membre.demanderChangementEmail(cible, jeton.empreinte(),
                    Instant.now(horloge).plus(VALIDITE_JETON));
            enregistrer(membre);
            courriel.envoyerConfirmationNouvelleAdresse(
                    new DetailsChangementEmailCourriel(cible, prenom, membre.getLangue(), ancienne, cible),
                    liens.vers("/changement-adresse/confirmation?jeton=" + jeton.clair()));
        }

        // L'avis part dans les DEUX cas, et dès la demande. Dans les deux cas, parce
        // que son absence trahirait l'indisponibilité de la cible. Dès la demande,
        // parce qu'averti seulement à la bascule le titulaire légitime n'aurait plus
        // aucun moyen de reprendre la main.
        courriel.envoyerAvisChangementAdresse(
                new DetailsChangementEmailCourriel(ancienne, prenom, membre.getLangue(), ancienne,
                        cible));
    }

    /**
     * Applique un changement dont le lien vient d'être suivi.
     *
     * <p>Contrairement a {@link #demander}, ce point d'entrée NOMME la situation : son
     * appelant est le porteur d'un jeton, qui sait déjà de quel compte il s'agit
     * puisqu'il a reçu le lien. Taire l'expiration ne protégerait personne et
     * laisserait le membre sans explication.</p>
     *
     * @return l'ancienne adresse, pour que l'appelant puisse la journaliser
     * @throws RessourceIntrouvableException  si aucune demande ne porte ce jeton
     * @throws ChangementEmailRefuseException si le lien a expiré, ou si l'adresse a
     *                                        été prise entre la demande et la
     *                                        confirmation
     */
    /**
     * Écrit la demande tout de suite : un refus de la contrainte de casse (V55) devient un
     * message sous le champ, et non une erreur au moment de la validation.
     */
    private void enregistrer(Utilisateur membre) {
        try {
            repository.saveAndFlush(membre);
        } catch (DataIntegrityViolationException refus) {
            if (AdresseCourriel.violeLaCasse(refus)) {
                throw new ChangementEmailRefuseException(AdresseCourriel.CLE_REFUS_CASSE,
                        "Cette adresse contient un caractère qui ne peut pas être enregistré. Vérifiez-la ou utilisez-en une autre.");
            }
            throw refus;
        }
    }

    @Transactional
    public String confirmer(String jeton) {
        Utilisateur membre = repository.findByJetonChangementEmailHache(JetonLien.empreinte(jeton))
                // Le jeton ne figure pas dans le message : il ouvrirait le lien à qui lit
                // les journaux d'erreur.
                .orElseThrow(() -> new RessourceIntrouvableException("Changement d adresse", "inconnu"));

        if (membre.jetonChangementExpire(Instant.now(horloge))) {
            membre.annulerChangementEmail();
            throw new ChangementEmailRefuseException("lien-courriel.invalide",
                    "Ce lien a expire. Refaites la demande depuis votre profil.");
        }

        // Revalidation obligatoire : l'index partiel réserve l'adresse contre une autre
        // DEMANDE, pas contre une INSCRIPTION intervenue depuis. Sans ce contrôle, la
        // bascule échouerait sur uq_utilisateur_email au flush, c'est-à-dire par une
        // erreur technique, au pire moment et sans message exploitable.
        if (repository.existsByEmail(membre.getEmailEnAttente())) {
            membre.annulerChangementEmail();
            throw new ChangementEmailRefuseException("lien-courriel.invalide",
                    "Cette adresse n est plus disponible.");
        }

        String ancienne = membre.appliquerChangementEmail();
        // Le titulaire est l'auteur, même si le lien est ouvert sans session : c'est lui
        // qui a demandé le changement, mot de passe à l'appui, et lui seul a reçu le lien.
        historique.consigner(membre,
                List.of(new ChangementChamp(ChampCompte.EMAIL, ancienne, membre.getEmail())),
                membre, null);
        JOURNAL.info("Adresse de courriel changee pour le compte {}", membre.getReference());
        return ancienne;
    }

    /** Une adresse déjà portée par un compte, ou déjà réservée par une demande. */
    private boolean adresseIndisponible(String adresse) {
        return repository.existsByEmail(adresse)
                || repository.existsByEmailEnAttente(adresse);
    }

    private static String normaliser(String email) {
        return AdresseCourriel.normaliser(email);
    }
}
