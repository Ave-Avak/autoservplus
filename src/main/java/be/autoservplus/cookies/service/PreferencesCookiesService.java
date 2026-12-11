package be.autoservplus.cookies.service;

import be.autoservplus.cookies.domain.PreferencesCookies;
import be.autoservplus.identite.domain.Consentement;
import be.autoservplus.identite.domain.TypeDocumentConsentement;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.ConsentementRepository;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.service.VersionsDocumentsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Enregistrement du choix de l'utilisateur sur les cookies (F25).
 *
 * <p><b>Deux supports, deux rôles.</b> Le cookie de préférence porte l <i>état
 * courant</i> et sert à décider, à chaque page, s'il faut reposer la question. La
 * table {@code consentement} porte l <i>historique</i> : une ligne par finalité et
 * par décision, jamais modifiée. Le premier se remplace, la seconde s'empile : ce
 * n'est pas une redondance, ce sont deux besoins différents. Un cookie efface par
 * le navigateur ne doit pas emporter la preuve avec lui.</p>
 *
 * <p><b>Le visiteur non connecté ne laisse aucune trace en base.</b> La table exige
 * un titulaire ({@code utilisateur_id NOT NULL}), et il n'y aurait de toute façon
 * rien à rattacher : créer une ligne pour un anonyme supposerait de l'identifier
 * d'une manière ou d'une autre, c'est-à-dire de collecter une donnée personnelle
 * pour prouver qu'il a refusé d'être suivi. Son choix vit dans son navigateur, ce
 * qui est exactement le principe de minimisation (art. 5.1.c RGPD).</p>
 */
@Service
public class PreferencesCookiesService {

    /**
     * Durée de mémorisation du choix, imposée par le cahier des charges (P412) et
     * alignée sur la recommandation de l'Autorité de Protection des Données. Passe
     * ce délai le bandeau reapparait : un consentement ne vaut pas indéfiniment.
     */
    private static final int MOIS_DE_MEMORISATION = 6;

    private final UtilisateurRepository utilisateurs;
    private final ConsentementRepository consentements;
    private final VersionsDocumentsService versionsDocuments;
    private final Clock horloge;

    public PreferencesCookiesService(UtilisateurRepository utilisateurs,
                                     ConsentementRepository consentements,
                                     VersionsDocumentsService versionsDocuments,
                                     Clock horloge) {
        this.utilisateurs = utilisateurs;
        this.consentements = consentements;
        this.versionsDocuments = versionsDocuments;
        this.horloge = horloge;
    }

    /**
     * Consigne la décision d'un membre connecté : une ligne par finalité
     * optionnelle, accordée ou refusée.
     *
     * <p>Les deux lignes portent le <b>même instant</b>, pris une seule fois : elles
     * décrivent un geste unique, et deux horodatages voisins mais différents
     * laisseraient croire à deux décisions successives.</p>
     *
     * <p>Aucune ligne n'est écrite pour les cookies strictement nécessaires : ils ne
     * se refusent pas, donc ils ne se consentent pas.</p>
     *
     * @param email      titulaire du choix, {@code null} pour un visiteur non
     *                   connecté, le choix reste alors dans son seul navigateur
     * @param adresseIp  adresse de la requête, conservée comme élément de preuve.
     *                   Peut être absente
     */
    @Transactional
    public void enregistrer(String email, PreferencesCookies preferences, String adresseIp) {
        if (email == null || email.isBlank()) {
            return;
        }
        Optional<Utilisateur> titulaire = utilisateurs.findByEmail(email);
        if (titulaire.isEmpty()) {
            // Compte disparu entre l'affichage de la page et l'envoi du formulaire
            // (suppression de compte, session survivante) : le cookie a déjà été posé
            // par le contrôleur, le choix est donc respecté côté navigateur. Rien à
            // rattacher en base, et surtout pas d'erreur à montrer pour un bandeau.
            return;
        }
        Instant maintenant = horloge.instant();
        // Une seule résolution pour les deux lignes, comme pour l'instant : les deux
        // finalités sont consenties sur UN document unique, et deux lectures pourraient
        // en theorie encadrer une publication et attribuer au même geste deux versions
        // différentes.
        String version = versionsDocuments.versionCourante(TypeDocumentVersionne.COOKIES);
        consentements.save(preuve(titulaire.get(), TypeDocumentConsentement.COOKIES_ANALYTIQUE,
                preferences.analytique(), adresseIp, maintenant, version));
        consentements.save(preuve(titulaire.get(), TypeDocumentConsentement.COOKIES_MARKETING,
                preferences.marketing(), adresseIp, maintenant, version));
    }

    /**
     * Durée de vie du cookie de préférence, calculée sur l'horloge injectée plutôt
     * qu'approchée par un nombre de jours fixe : six mois calendaires n'ont pas tous
     * la même longueur, et la durée annoncée à l'utilisateur doit être celle qui
     * s'applique.
     */
    public Duration dureeDeMemorisation() {
        Instant maintenant = horloge.instant();
        return Duration.between(maintenant,
                maintenant.atZone(horloge.getZone()).plusMonths(MOIS_DE_MEMORISATION).toInstant());
    }

    private Consentement preuve(Utilisateur titulaire, TypeDocumentConsentement finalite,
                                boolean accorde, String adresseIp, Instant maintenant,
                                String version) {
        return Consentement.decision(titulaire, finalite, version, accorde, adresseIp, maintenant);
    }
}
