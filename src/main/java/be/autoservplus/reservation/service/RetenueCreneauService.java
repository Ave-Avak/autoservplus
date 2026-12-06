package be.autoservplus.reservation.service;

import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.RetenueCreneau;
import be.autoservplus.reservation.domain.RetenueCreneau.MotifLiberation;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import be.autoservplus.reservation.repository.RetenueCreneauRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.List;

/**
 * Retenue du créneau choisi pendant le paiement d'une prestation (V993).
 *
 * <p>La retenue suit la commande et n'a pas de durée propre : elle compte tant que la
 * commande attend son paiement, est libérée quand la commande est annulée faute de paiement
 * et devient le rendez-vous au paiement. Un paiement commencé avant l'échéance et encore en
 * cours chez le prestataire retrouve donc toujours son créneau. Sa date d'expiration n'est
 * qu'une borne, la limite haute de l'attente, que l'appelant fixe : au-delà, la commande est
 * annulée de toute façon. Durée propre écartée : à 65 minutes, elle annonçait au client un
 * second délai, différent de celui de la commande.</p>
 */
@Service
public class RetenueCreneauService {

    private final RetenueCreneauRepository retenues;
    private final DisponibiliteService disponibilites;
    private final ParametreAtelierRepository parametres;
    private final Clock horloge;

    public RetenueCreneauService(RetenueCreneauRepository retenues, DisponibiliteService disponibilites,
                                 ParametreAtelierRepository parametres, Clock horloge) {
        this.retenues = retenues;
        this.disponibilites = disponibilites;
        this.parametres = parametres;
        this.horloge = horloge;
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
     *
     * @param limite borne de la retenue, la plus longue attente possible de la commande
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RetenueCreneau> retenir(Long commande, Long vehicule, Long membre, Instant debut,
                                            int dureeMinutes, Duration limite) {
        Instant fin = debut.plus(Rdv.dureeArrondie(dureeMinutes, parametres.courants().pas()));
        Optional<PosteAtelier> poste = disponibilites.premierPosteLibre(debut, fin);
        if (poste.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(retenues.saveAndFlush(new RetenueCreneau(commande, vehicule, membre,
                poste.get().getId(), debut, fin, horloge.instant(), limite)));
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

    /** La commande annulée faute de paiement rend ses créneaux, dans la transaction de l'annulation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void libererALAnnulation(Long commande) {
        Instant maintenant = horloge.instant();
        List<RetenueCreneau> aLiberer = retenues.nonLibereesDeLaCommande(commande);
        aLiberer.forEach(r -> r.liberer(MotifLiberation.EXPIREE, maintenant));
        retenues.flush();
    }

    /** Un créneau est-il encore retenu pour la commande ? */
    @Transactional(readOnly = true)
    public boolean retientEncore(Long commande) {
        return !retenues.activesDeLaCommande(commande, horloge.instant()).isEmpty();
    }
}
