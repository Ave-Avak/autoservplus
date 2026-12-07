package be.autoservplus.reservation.service;

import be.autoservplus.reservation.web.dto.VehiculeVue;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Gestion du parc de vehicules d un membre.
 *
 * <p>Couvre les fonctionnalites F9 a F11. Toutes les operations portant sur un vehicule
 * existant verifient au prealable que le demandeur en est le proprietaire : sans ce
 * controle, connaitre une reference suffirait a consulter ou modifier le vehicule
 * d autrui.</p>
 */
@Service
@Transactional(readOnly = true)
public class VehiculeService {

    /** Limite volontairement large : elle vise l abus, pas l usage normal. */
    private static final int VEHICULES_MAXIMUM = 20;

    private final VehiculeRepository vehicules;
    private final UtilisateurRepository membres;
    /** Horodate la suppression logique : l entite ne lit plus l heure elle-meme. */
    private final Clock horloge;

    public VehiculeService(VehiculeRepository vehicules, UtilisateurRepository membres,
                           Clock horloge) {
        this.vehicules = vehicules;
        this.membres = membres;
        this.horloge = horloge;
    }

    public List<Vehicule> vehiculesDuMembre(String email) {
        return vehicules.findByMembre(email);
    }

    /**
     * Retrouve un vehicule apres verification du proprietaire.
     *
     * @throws RessourceIntrouvableException si la reference est inconnue ou si le
     *                                       demandeur n est pas le proprietaire
     */
    public Vehicule vehiculeDuMembre(UUID reference, String email) {
        Vehicule vehicule = vehicules.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Vehicule", reference));

        // Meme exception que pour une reference inconnue : repondre « acces refuse »
        // confirmerait l existence du vehicule et permettrait de sonder les references.
        if (!vehicule.getMembre().getEmail().equals(email)) {
            throw new RessourceIntrouvableException("Vehicule", reference);
        }
        return vehicule;
    }
    /** Vues destinees a l affichage, converties dans la transaction. */
    public List<VehiculeVue> vuesDuMembre(String email) {
        return vehicules.findByMembre(email).stream().map(VehiculeVue::de).toList();
    }

    /**
     * Véhicules du membre qu'il ne peut pas retirer, avec la clé de la raison : l'écran remplace
     * le bouton par cette phrase (règle 3), le service refuse aussi le retrait.
     */
    public Map<UUID, String> retraitsImpossibles(String email) {
        Map<UUID, String> raisons = new HashMap<>();
        for (Vehicule vehicule : vehicules.findByMembre(email)) {
            raisonDeNePasRetirer(vehicule).ifPresent(cle -> raisons.put(vehicule.getReference(), cle));
        }
        return raisons;
    }

    private Optional<String> raisonDeNePasRetirer(Vehicule vehicule) {
        if (vehicules.aUnRendezVousAVenir(vehicule.getId(), horloge.instant())) {
            return Optional.of("vehicule.retrait-impossible.rendez-vous");
        }
        if (vehicules.aUnDossierOuvert(vehicule.getId())) {
            return Optional.of("vehicule.retrait-impossible.dossier");
        }
        return Optional.empty();
    }

    public VehiculeVue vue(UUID reference, String email) {
        return VehiculeVue.de(vehiculeDuMembre(reference, email));
    }

    /**
     * Enregistre un vehicule au nom du membre.
     *
     * @throws RegleMetierException si la plaque est deja enregistree ou si le membre a
     *                              atteint le nombre maximal de vehicules
     */
    @Transactional
    public Vehicule ajouter(String email, String plaque, String marque, String modele,
                            Motorisation motorisation, Short annee, Integer kilometrage,
                            String numeroChassis) {

        String plaqueNormalisee = Vehicule.normaliserPlaque(plaque);

        // Le préfixe ANON- est la plaque de substitution d'un véhicule anonymisé à la suppression
        // d'un compte (ANON- suivi de l'identifiant). Une plaque saisie ainsi pouvait prendre celle
        // d'un véhicule à anonymiser et faire échouer la suppression de ce compte (AUD-104).
        if (plaqueNormalisee.startsWith("ANON-")) {
            throw new RefusTraduit("vehicule.erreur.plaque-reservee",
                    "La plaque " + plaqueNormalisee + " est réservée par l'application.");
        }
        if (vehicules.existsByPlaqueAndDeletedAtIsNull(plaqueNormalisee)) {
            throw new RefusTraduit("RM-12", "vehicule.erreur.plaque-enregistree",
                    new Object[]{plaqueNormalisee},
                    "Le véhicule immatriculé %s est déjà enregistré.".formatted(plaqueNormalisee));
        }
        if (vehicules.countByMembreEmailAndActifTrueAndDeletedAtIsNull(email) >= VEHICULES_MAXIMUM) {
            throw new RefusTraduit("RM-13", "vehicule.erreur.limite",
                    new Object[]{VEHICULES_MAXIMUM},
                    "Vous avez atteint la limite de %d véhicules.".formatted(VEHICULES_MAXIMUM));
        }

        Utilisateur membre = membres.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));

        Vehicule vehicule = new Vehicule(membre, plaqueNormalisee, marque, modele, motorisation);
        vehicule.setAnnee(annee);
        vehicule.setNumeroChassis(numeroChassis);
        if (kilometrage != null) {
            vehicule.mettreAJourKilometrage(kilometrage);
        }
        return vehicules.save(vehicule);
    }

    /**
     * Modifie les caracteristiques d un vehicule.
     *
     * <p>La plaque n est pas modifiable : elle identifie le vehicule et sert de cle a
     * son historique d entretien. Un changement de plaque correspond a un autre
     * vehicule, donc a un nouvel enregistrement.</p>
     */
    @Transactional
    public Vehicule modifier(UUID reference, String email, String marque, String modele,
                             Motorisation motorisation, Short annee, String numeroChassis) {
        Vehicule vehicule = vehiculeDuMembre(reference, email);
        vehicule.modifier(marque, modele, motorisation, annee, numeroChassis);
        return vehicule;
    }

    @Transactional
    public Vehicule releverKilometrage(UUID reference, String email, int kilometrage) {
        Vehicule vehicule = vehiculeDuMembre(reference, email);
        vehicule.mettreAJourKilometrage(kilometrage);
        return vehicule;
    }

    /**
     * Retire un vehicule du parc par suppression logique.
     *
     * <p>L historique des interventions le referencant reste intact : effacer le
     * vehicule reviendrait a effacer des factures deja emises.</p>
     *
     * <p>Refusé tant qu'un rendez-vous à venir ou un dossier ouvert le désigne (AUD-28) : le
     * créneau resterait pris et le client se présenterait pour un véhicule qu'il ne voit plus.</p>
     *
     * @throws RefusTraduit rendez-vous à venir ou dossier ouvert sur ce véhicule
     */
    @Transactional
    public void supprimer(UUID reference, String email) {
        Vehicule vehicule = vehiculeDuMembre(reference, email);
        Optional<String> raison = raisonDeNePasRetirer(vehicule);
        if (raison.isPresent()) {
            throw new RefusTraduit(raison.get(), "Retrait refusé : rendez-vous à venir ou dossier ouvert.");
        }
        vehicule.marquerSupprime(email, horloge.instant());
    }
}