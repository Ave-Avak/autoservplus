package be.autoservplus.reservation.service;

import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.RetenueCreneau;
import be.autoservplus.reservation.domain.RetenueCreneau.MotifLiberation;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import be.autoservplus.reservation.repository.RetenueCreneauRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Retenue du créneau choisi pendant le paiement d'une prestation (V993).
 *
 * <p>La durée vient de la configuration : la plus longue vie d'un paiement ouvert chez
 * Mollie parmi les moyens proposés (Bancontact, une heure, documentation « Handling payment
 * status » lue le 5 décembre 2026), plus une marge. Un client qui paie dans le délai de
 * Mollie retrouve donc toujours son créneau. Le paiement arrivé après l'expiration, créneau
 * pris entre-temps, ne reste possible que sur incident, une notification du prestataire en
 * retard par exemple : la prestation reste alors payée et à planifier.</p>
 */
@Service
public class RetenueCreneauService {

    private final RetenueCreneauRepository retenues;
    private final DisponibiliteService disponibilites;
    private final ParametreAtelierRepository parametres;
    private final Clock horloge;
    private final Duration duree;

    public RetenueCreneauService(RetenueCreneauRepository retenues, DisponibiliteService disponibilites,
                                 ParametreAtelierRepository parametres, Clock horloge,
                                 @Value("${autoservplus.reservation.retenue-pendant-le-paiement:PT65M}") Duration duree) {
        this.retenues = retenues;
        this.disponibilites = disponibilites;
        this.parametres = parametres;
        this.horloge = horloge;
        this.duree = duree;
    }

    /**
     * Avant de retenir les créneaux d'une nouvelle commande : verrou de l'agenda, retenues
     * expirées libérées pour la contrainte d'exclusion, et celles d'une commande précédente
     * du même client, non payée, remplacées. Le client ne se bloque jamais lui-même.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void preparerPour(Long membre) {
        retenues.verrouillerLAgenda();
        Instant maintenant = horloge.instant();
        retenues.libererLesExpirees(maintenant);
        retenues.nonLibereesDuMembre(membre).forEach(r -> r.liberer(MotifLiberation.REMPLACEE, maintenant));
        retenues.flush();
    }

    /**
     * Retient le créneau pour un véhicule de la commande, sur le premier poste libre. Vide si
     * aucun poste n'est libre : un autre client l'a retenu ou réservé depuis l'affichage.
     * Dans la transaction de la commande : un refus l'annule entière, retenues comprises.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RetenueCreneau> retenir(Long commande, Long vehicule, Long membre, Instant debut,
                                            int dureeMinutes) {
        Instant fin = debut.plus(Rdv.dureeArrondie(dureeMinutes, parametres.courants().pas()));
        Optional<PosteAtelier> poste = disponibilites.premierPosteLibre(debut, fin);
        if (poste.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(retenues.saveAndFlush(new RetenueCreneau(commande, vehicule, membre,
                poste.get().getId(), debut, fin, horloge.instant(), duree)));
    }

    /** Le paiement est arrivé : la retenue cède la place au rendez-vous, dans la même transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ceder(Long commande, Long vehicule) {
        retenues.nonLibereeDe(commande, vehicule).ifPresent(r -> {
            r.liberer(MotifLiberation.PAYEE, horloge.instant());
            retenues.flush();
        });
    }

    /** Le paiement est arrivé mais le rendez-vous n'a pas pu être créé : le créneau est rendu. */
    @Transactional
    public void rendreApresEchec(Long commande, Long vehicule) {
        retenues.nonLibereeDe(commande, vehicule).ifPresent(r -> r.liberer(MotifLiberation.ECHOUEE, horloge.instant()));
    }

    /** Fin de la retenue la plus proche de la commande, si un créneau lui est encore retenu. */
    @Transactional(readOnly = true)
    public Optional<Instant> retenuJusqua(Long commande) {
        return retenues.activesDeLaCommande(commande, horloge.instant()).stream()
                .map(RetenueCreneau::getExpireLe)
                .min(Instant::compareTo);
    }

    public Duration duree() {
        return duree;
    }
}
