package be.autoservplus.vente.service;

import be.autoservplus.reservation.domain.RetenueCreneau.MotifLiberation;
import be.autoservplus.reservation.service.RetenueCreneauService;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.MotifAnnulationCommande;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * <b>RM-21</b> : une commande non payée sous {@link #DELAI_PAIEMENT} est annulée
 * (motif TIMEOUT_PAIEMENT), sauf paiement encore en cours chez le prestataire, au plus
 * {@link #LIMITE_HAUTE}. Rien n'est décrémenté. Les créneaux choisis, retenus tant que la
 * commande attend, sont libérés avec l'annulation.
 *
 * <p><b>Règle du cahier des charges précisée : l'annulation n'est plus prononcée à
 * trente minutes fixes.</b> Un paiement Bancontact reste valable une heure chez Mollie,
 * une carte quinze minutes, comptées depuis la création du paiement (documentation
 * Mollie, « Handling payment status », qui conseille d'attendre le statut plutôt que de
 * prédire l'expiration). Annuler à trente minutes devançait donc le prestataire, et un
 * paiement pouvait aboutir sur une commande déjà annulée. À l'échéance, le job lit
 * chaque tentative encore ouverte chez le prestataire, et décide sur cette lecture :</p>
 * <ul>
 *   <li>payée : même traitement que la notification, la commande passe PAYEE.</li>
 *   <li>ouverte et annulable : annulée chez le prestataire, puis la commande.</li>
 *   <li>ouverte non annulable, ou en cours de traitement : la commande attend le statut
 *       définitif, que la notification ou un passage suivant constatera.</li>
 *   <li>échouée, annulée ou expirée : la commande est annulée.</li>
 *   <li>prestataire injoignable : rien, le passage suivant relit.</li>
 * </ul>
 *
 * <p>Passé l'échéance, le membre peut encore finir la tentative ouverte mais plus en
 * créer une ({@code PaiementService.initierPaiement}) : l'attente est bornée par
 * l'expiration de cette tentative. Au-delà de {@link #LIMITE_HAUTE}, sans statut définitif
 * ou sans réponse du prestataire, la commande est annulée quoi qu'il arrive, avec une trace
 * au journal. Un paiement qui aboutirait ensuite est enregistré et signalé au garage, qui le
 * rembourse depuis le back-office (V64).</p>
 *
 * <p>La lecture chez le prestataire se fait hors transaction. La commande est ensuite
 * verrouillée et relue avant toute écriture : payée ou reprise entre-temps, elle est
 * laissée. Un paiement qui aboutirait malgré tout sur une commande annulée est
 * enregistré et signalé au garage par {@code PaiementService}.</p>
 *
 * <p>Le déclenchement est planifié. La date vient de l'horloge injectée : le job se
 * teste en appelant la méthode avec une horloge figée. Le premier passage attend une
 * minute, pour ne pas balayer la base au milieu du démarrage.</p>
 */
@Component
public class ExpirationCommandesJob {

    private static final Logger log = LoggerFactory.getLogger(ExpirationCommandesJob.class);

    /**
     * Délai de paiement d'une commande (RM-21), le seul que le client lit : l'échéance, la
     * retenue des créneaux, le récapitulatif et la page de retour le reprennent. Constante
     * unique du projet : la rendre paramétrable (paramètre d'atelier) est une évolution prévue.
     */
    public static final Duration DELAI_PAIEMENT = Duration.ofMinutes(30);

    /**
     * Attente la plus longue d'une commande, comptée depuis sa conclusion : 30 minutes
     * d'échéance, plus 60 minutes de vie chez Mollie d'une tentative Bancontact créée juste
     * avant l'échéance (« Handling payment status », lue le 6 décembre 2026, le moyen le plus
     * lent de {@code MollieGateway.MOYENS_PROPOSES}), plus 5 minutes pour une notification en
     * retard. Au-delà, la commande est annulée même sans statut définitif.
     */
    public static final Duration LIMITE_HAUTE = DELAI_PAIEMENT.plus(Duration.ofMinutes(60)).plus(Duration.ofMinutes(5));

    private static final Set<StatutPaiement> OUVERTS =
            EnumSet.of(StatutPaiement.INITIE, StatutPaiement.EN_COURS);

    private final CommandeRepository commandes;
    private final PaiementRepository paiements;
    private final PrestatairePaiement prestataire;
    private final PaiementService paiementService;
    private final RetenueCreneauService retenues;
    private final TransactionOperations transaction;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    public ExpirationCommandesJob(CommandeRepository commandes,
                                  PaiementRepository paiements,
                                  PrestatairePaiement prestataire,
                                  PaiementService paiementService,
                                  RetenueCreneauService retenues,
                                  TransactionOperations transaction,
                                  ApplicationEventPublisher evenements,
                                  Clock horloge) {
        this.commandes = commandes;
        this.paiements = paiements;
        this.prestataire = prestataire;
        this.paiementService = paiementService;
        this.retenues = retenues;
        this.transaction = transaction;
        this.evenements = evenements;
        this.horloge = horloge;
    }

    /** Les tentatives ouvertes d'une commande, telles que la base les connaît avant la lecture. */
    private record Attente(Instant conclue, List<String> tentatives) {
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void annulerLesCommandesExpirees() {
        // Filet fondé sur l'état : une retenue dont la commande n'attend plus son paiement
        // aurait dû prendre fin avec elle. Un échec entre le paiement et le rendez-vous la
        // laisserait occuper le créneau sans fin, la retenue n'ayant pas de minuterie.
        int laissees = retenues.libererCellesDesCommandesTerminees();
        if (laissees > 0) {
            log.warn("{} retenue(s) de créneau libérée(s) : leur commande n'attendait plus son paiement.", laissees);
        }
        Instant limite = horloge.instant().minus(DELAI_PAIEMENT);
        List<Long> candidates = transaction.execute(statut -> commandes
                .parStatutAnterieuresA(StatutCommande.EN_ATTENTE_PAIEMENT, limite).stream()
                .map(Commande::getId)
                .toList());
        for (Long id : candidates) {
            try {
                traiter(id);
            } catch (PrestataireIndisponibleException panne) {
                if (auDelaDeLaLimite(id)) {
                    transaction.executeWithoutResult(statut -> annuler(id, true));
                    continue;
                }
                // Ni annulation ni attente décidée sur une lecture manquée : annuler
                // sans savoir est ce que ce job ne fait plus.
                log.warn("Commande {} : prestataire de paiement injoignable, échéance RM-21 "
                        + "revue au passage suivant ({}).", id, panne.getMessage());
            }
        }
    }

    private void traiter(Long commandeId) {
        Attente attente = transaction.execute(statut -> commandes
                .findById(commandeId)
                .filter(commande -> commande.getStatut() == StatutCommande.EN_ATTENTE_PAIEMENT)
                .map(commande -> new Attente(commande.getDateCommande(),
                        paiements.findByCommandeAndStatutIn(commande, OUVERTS).stream()
                                .map(Paiement::getReferenceMollie)
                                .filter(ExpirationCommandesJob::aQuitteLeSite)
                                .toList()))
                .orElse(null));
        if (attente == null) {
            return;
        }

        boolean enAttente = false;
        for (String tentative : attente.tentatives()) {
            EtatPaiement etat = prestataire.lireEtat(tentative);
            if (etat.statut() == StatutPaiement.INITIE && etat.annulable()) {
                // Fermée chez le prestataire avant la commande : plus aucun règlement
                // ne peut arriver sur cette page de paiement.
                etat = prestataire.annuler(tentative);
            }
            paiementService.constater(tentative, etat);
            if (etat.statut() == StatutPaiement.REUSSI) {
                // La commande vient de passer PAYEE, ou l'était déjà.
                return;
            }
            if (etat.statut() == StatutPaiement.INITIE || etat.statut() == StatutPaiement.EN_COURS) {
                enAttente = true;
            }
        }
        boolean limiteAtteinte = enAttente && horloge.instant().isAfter(attente.conclue().plus(LIMITE_HAUTE));
        if (!enAttente || limiteAtteinte) {
            transaction.executeWithoutResult(statut -> annuler(commandeId, limiteAtteinte));
        }
    }

    /** La commande attend-elle depuis plus longtemps que la limite haute ? */
    private boolean auDelaDeLaLimite(Long commandeId) {
        return Boolean.TRUE.equals(transaction.execute(statut -> commandes.findById(commandeId)
                .filter(commande -> commande.getStatut() == StatutCommande.EN_ATTENTE_PAIEMENT)
                .map(commande -> horloge.instant().isAfter(commande.getDateCommande().plus(LIMITE_HAUTE)))
                .orElse(false)));
    }

    /** Une tentative sans référence du prestataire n'a jamais quitté le site. */
    private static boolean aQuitteLeSite(String reference) {
        return reference != null && !reference.isBlank();
    }

    /**
     * Annule la commande sous verrou, si elle attend toujours et qu'aucune tentative
     * partie chez le prestataire n'est restée ouverte : une tentative née entre la
     * lecture et le verrou n'a pas été lue, elle le sera au passage suivant. À la limite
     * haute, l'annulation passe outre : les tentatives parties chez le prestataire restent
     * ouvertes de notre côté, pour qu'un règlement tardif soit encore reconnu (V64).
     */
    private void annuler(Long commandeId, boolean limiteAtteinte) {
        Commande commande = commandes.verrouillerParId(commandeId).orElse(null);
        if (commande == null || commande.getStatut() != StatutCommande.EN_ATTENTE_PAIEMENT) {
            // Payée (ou disparue) entre la lecture et le verrou : le webhook a gagné.
            return;
        }
        List<Paiement> restantes = paiements.findByCommandeAndStatutIn(commande, OUVERTS);
        if (!limiteAtteinte && restantes.stream().anyMatch(paiement -> aQuitteLeSite(paiement.getReferenceMollie()))) {
            return;
        }
        Instant maintenant = horloge.instant();
        for (Paiement paiement : restantes) {
            if (!aQuitteLeSite(paiement.getReferenceMollie())) {
                paiement.expirer(maintenant);
                paiements.saveAndFlush(paiement);
            }
        }
        commande.annuler(MotifAnnulationCommande.TIMEOUT_PAIEMENT, maintenant);
        commandes.saveAndFlush(commande);
        retenues.libererALAnnulation(commande.getId(), MotifLiberation.EXPIREE);
        evenements.publishEvent(new CommandeExpireeEvent(commande.getReference()));
        if (limiteAtteinte) {
            log.warn("Commande {} annulée à la limite haute de {} minutes (RM-21) : un paiement y était "
                            + "encore sans statut définitif. Un règlement qui arriverait ensuite est à "
                            + "rembourser depuis le back-office.",
                    commande.getNumero(), LIMITE_HAUTE.toMinutes());
        } else {
            log.info("Commande {} annulée : non payée à l'échéance de {} minutes (RM-21).",
                    commande.getNumero(), DELAI_PAIEMENT.toMinutes());
        }
    }
}
