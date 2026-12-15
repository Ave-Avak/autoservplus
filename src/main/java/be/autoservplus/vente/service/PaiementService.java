package be.autoservplus.vente.service;

import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.ModeRemboursement;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.SituationPaiement;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Paiement d'une commande (seconde moitié de F14) : initiation auprès du
 * prestataire, traitement des notifications entrantes, décrément du stock au
 * paiement confirmé, expiration RM-21 (portée par le job dédié).
 *
 * <p><b>Sécurité du webhook (stratégie §11)</b> : le payload entrant n'est
 * JAMAIS cru. L'identifiant reçu sert uniquement à retrouver le paiement. Le
 * statut authentique est RELU auprès du prestataire via la passerelle. Un
 * attaquant qui connaît l'URL du webhook ne peut donc pas forger un « payé ».</p>
 *
 * <p><b>Idempotence par l'état</b> : un webhook rejoué retombe sur une commande
 * déjà PAYEE et un paiement déjà REUSSI, aucun double décrément, aucun double
 * événement, aucune double écriture. Les courses (webhook contre job
 * d'expiration, webhooks concurrents) sont sérialisées par le verrou pessimiste
 * sur la commande, puis tranchées par les gardes d'entité : une PAYEE ne
 * redevient pas ANNULEE, une ANNULEE ne devient pas PAYEE.</p>
 *
 * <p>Pas de {@code @PreAuthorize} de classe : {@link #traiterNotification} est
 * appelée par le prestataire, sans session. Seule l'initiation, geste du
 * membre, exige l'authentification.</p>
 */
@Service
@Transactional(readOnly = true)
public class PaiementService {

    private static final Logger log = LoggerFactory.getLogger(PaiementService.class);

    /** Tentatives que le prestataire peut encore faire aboutir. */
    private static final Set<StatutPaiement> OUVERTS =
            EnumSet.of(StatutPaiement.INITIE, StatutPaiement.EN_COURS);

    /** Index de V51 : au plus une tentative ouverte par commande. */
    static final String INDEX_TENTATIVE_OUVERTE = "uq_paiement_tentative_ouverte";

    private final PaiementRepository paiements;
    private final CommandeRepository commandes;
    private final PieceRepository pieces;
    private final PrestatairePaiement prestataire;
    private final ApplicationEventPublisher evenements;
    private final TransactionOperations transaction;
    private final AuditorAware<String> auditeur;
    private final Clock horloge;
    private final String urlPublique;

    public PaiementService(PaiementRepository paiements,
                           CommandeRepository commandes,
                           PieceRepository pieces,
                           PrestatairePaiement prestataire,
                           ApplicationEventPublisher evenements,
                           TransactionOperations transaction,
                           AuditorAware<String> auditeur,
                           Clock horloge,
                           @Value("${autoservplus.url-publique}") String urlPublique) {
        this.paiements = paiements;
        this.commandes = commandes;
        this.pieces = pieces;
        this.prestataire = prestataire;
        this.evenements = evenements;
        this.transaction = transaction;
        this.auditeur = auditeur;
        this.horloge = horloge;
        // Barre finale retirée une fois pour toutes : la concaténation qui suit
        // produirait sinon un double séparateur, et une URL de retour invalide ne se
        // découvrirait que chez le prestataire.
        this.urlPublique = urlPublique.endsWith("/")
                ? urlPublique.substring(0, urlPublique.length() - 1)
                : urlPublique;
    }

    // --- initiation -------------------------------------------------------------------

    /**
     * Envoie le membre vers une page de paiement de sa commande, en reprenant la
     * tentative ouverte plutôt qu'en créant une seconde (F14).
     *
     * <p>Chaque tentative créée est un paiement chez le prestataire. Entre un paiement
     * effectif et sa notification, la commande attend toujours, le bouton « payer »
     * reste affiché, et une seconde tentative encaisserait deux fois. Les tentatives
     * encore ouvertes en base sont donc relues chez le prestataire d'abord, et l'état
     * relu s'applique par le même chemin que la notification :</p>
     * <ul>
     *   <li>encaissée : la commande passe PAYEE, facture comprise, et rien n'est créé.</li>
     *   <li>en cours de traitement, sans page de paiement : refus, le membre attend
     *       la notification.</li>
     *   <li>ouverte : le membre retrouve la page de cette tentative, celle que rend la
     *       relecture ou, à défaut, celle gardée à la création.</li>
     *   <li>ouverte sans aucune page où retourner : refus, avec l'heure à laquelle le
     *       prestataire la fermera.</li>
     *   <li>échouée, annulée ou expirée : une nouvelle tentative est créée.</li>
     * </ul>
     *
     * <p>La page gardée à la création n'est pas un confort. Le paiement est créé avec deux
     * moyens, et le prestataire ne clôt pas un tel paiement quand un essai y échoue : il
     * le garde ouvert jusqu'à son expiration et ramène le client au choix du moyen, mais
     * sa relecture ne rend plus l'adresse de la page. Sans l'adresse de la création, le
     * membre qui avait quitté cette page ne pouvait ni y revenir, ni ouvrir une seconde
     * tentative : il restait sans moyen de payer pendant que l'échéance RM-21 courait.
     * Annuler la tentative pour en créer une autre n'est pas possible, le prestataire ne
     * la dit pas annulable.</p>
     *
     * <p>Chaque issue sans page de paiement laisse une ligne au journal, avec ce que la
     * relecture a rendu : sans elle, un membre bloqué ne laissait aucune trace.</p>
     *
     * <p>Trois transactions, et non une. La relecture se fait hors transaction,
     * pour ne pas tenir une connexion à la base pendant l'aller-retour, ce que la
     * notification fait encore (dette V2, voir {@link EtatPaiement}). La dernière
     * transaction verrouille la commande, comme le webhook et le job RM-21, puis
     * revérifie l'absence de tentative ouverte avant d'en créer une : deux gestes
     * simultanés du membre n'en ouvrent qu'une. La création chez le prestataire reste
     * dans cette transaction, comme avant ce changement.</p>
     *
     * <p>{@code SUPPORTS} plutôt que la lecture seule de la classe : appelée par le
     * contrôleur, la méthode ne tourne dans aucune transaction et chaque bloc ouvre la
     * sienne. Une transaction appelante, celle d'un test par exemple, est rejointe et
     * non suspendue, sans quoi les données qu'elle n'a pas validées seraient
     * invisibles.</p>
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    @PreAuthorize("isAuthenticated()")
    public DepartPaiement initierPaiement(UUID referenceCommande, String email) {
        List<TentativeOuverte> ouvertes = transaction.execute(statut -> {
            Commande commande = commandeDuMembre(referenceCommande, email);
            exigerAttenteDePaiement(commande);
            return paiements.findByCommandeAndStatutIn(commande, OUVERTS).stream()
                    .sorted(Comparator.comparing(Paiement::getDateInitiation)
                            .thenComparing(Paiement::getId).reversed())
                    .filter(paiement -> paiement.getReferenceMollie() != null
                            && !paiement.getReferenceMollie().isBlank())
                    .map(paiement -> new TentativeOuverte(
                            paiement.getReferenceMollie(), paiement.getUrlPaiement()))
                    .toList();
        });

        boolean enCours = false;
        boolean ouverteSansPage = false;
        boolean expirationInconnue = false;
        Instant ouverteJusquA = null;
        String page = null;
        List<String> relues = new ArrayList<>();
        for (TentativeOuverte tentative : ouvertes) {
            EtatPaiement etat = prestataire.lireEtat(tentative.reference());
            transaction.execute(statut -> appliquer(paiementPrestataire(tentative.reference()), etat, List.of()));
            relues.add(decrire(tentative, etat));
            switch (etat.statut()) {
                case EN_COURS -> enCours = true;
                case INITIE -> {
                    // La page rendue à l'instant d'abord. Le prestataire n'en rend plus
                    // après un essai manqué : celle de la création ramène alors le membre
                    // au choix du moyen, sur le même paiement.
                    String reprise = etat.urlPaiement() != null ? etat.urlPaiement() : tentative.pageGardee();
                    if (reprise != null) {
                        page = page == null ? reprise : page;
                    } else {
                        // Ni reprise ni seconde tentative : rien ne dit qu'elle ne va pas
                        // aboutir, et deux paiements ouverts pourraient encaisser deux fois.
                        ouverteSansPage = true;
                        if (etat.expireLe() == null) {
                            expirationInconnue = true;
                        } else if (ouverteJusquA == null || etat.expireLe().isAfter(ouverteJusquA)) {
                            ouverteJusquA = etat.expireLe();
                        }
                    }
                }
                case REUSSI, ECHOUE, EXPIRE, REMBOURSE, REMBOURSEMENT_ECHOUE -> {
                    // Close : la dernière transaction constate la commande payée, ou
                    // crée une nouvelle tentative.
                }
            }
        }

        Relecture relecture = new Relecture(enCours, page, ouverteSansPage,
                expirationInconnue ? null : ouverteJusquA, List.copyOf(relues));
        try {
            return decider(referenceCommande, email, relecture);
        } catch (DataIntegrityViolationException violation) {
            if (!violeLaTentativeOuverteUnique(violation)) {
                throw violation;
            }
            // Filet de l'index uq_paiement_tentative_ouverte : une tentative a été
            // insérée sans passer par le verrou de la commande. Le paiement créé chez le
            // prestataire reste ouvert sans que personne y soit envoyé, et expire seul.
            log.warn("Tentative de paiement refusée par l'index pour la commande {} : une "
                    + "autre tentative est ouverte.", referenceCommande);
            return DepartPaiement.sans(DepartPaiement.Issue.TENTATIVE_CONCURRENTE);
        }
    }

    /** Une tentative ouverte, telle que la base la connaît avant la relecture. */
    private record TentativeOuverte(String reference, String pageGardee) {
    }

    /**
     * Ce que la relecture des tentatives ouvertes a constaté, pour la décision prise
     * ensuite sous le verrou de la commande.
     *
     * @param page          où reprendre une tentative ouverte, ou {@code null}
     * @param ouverteJusquA expiration de la tentative ouverte sans page, ou {@code null}
     *                      si le prestataire ne la dit pas
     * @param relues        une description par tentative relue, pour le journal
     */
    private record Relecture(boolean enCours, String page, boolean ouverteSansPage,
                             Instant ouverteJusquA, List<String> relues) {
    }

    private DepartPaiement decider(UUID referenceCommande, String email, Relecture relecture) {
        return transaction.execute(statut -> {
            Commande commande = commandes.verrouillerParId(
                            commandeDuMembre(referenceCommande, email).getId())
                    .orElseThrow(() -> new RessourceIntrouvableException(
                            "Commande", referenceCommande));
            if (commande.getStatut() == StatutCommande.PAYEE) {
                return sansRedirection(commande, relecture,
                        DepartPaiement.sans(DepartPaiement.Issue.DEJA_PAYEE));
            }
            exigerAttenteDePaiement(commande);
            if (relecture.enCours()) {
                return sansRedirection(commande, relecture,
                        DepartPaiement.sans(DepartPaiement.Issue.EN_COURS));
            }
            if (relecture.page() != null) {
                return DepartPaiement.vers(relecture.page());
            }
            if (relecture.ouverteSansPage()) {
                Instant jusquA = relecture.ouverteJusquA();
                // Fermée avant l'échéance, le membre pourra relancer un paiement. Fermée
                // après, le job RM-21 annule la commande dès que le prestataire la clôt.
                boolean avantEcheance = jusquA != null && !commande.delaiDePaiementDepasse(
                        jusquA, ExpirationCommandesJob.DELAI_PAIEMENT);
                return sansRedirection(commande, relecture,
                        DepartPaiement.tentativeOuverte(jusquA, avantEcheance));
            }
            if (!paiements.findByCommandeAndStatutIn(commande, OUVERTS).isEmpty()) {
                // Ouverte entre la relecture et le verrou, par un autre geste du membre.
                return sansRedirection(commande, relecture,
                        DepartPaiement.sans(DepartPaiement.Issue.TENTATIVE_CONCURRENTE));
            }
            if (commande.delaiDePaiementDepasse(horloge.instant(),
                    ExpirationCommandesJob.DELAI_PAIEMENT)) {
                // Passé l'échéance RM-21, le job n'attend plus que les tentatives déjà
                // ouvertes. En créer une à chaque échec ferait vivre la commande sans fin.
                return sansRedirection(commande, relecture,
                        DepartPaiement.sans(DepartPaiement.Issue.DELAI_DEPASSE));
            }
            return DepartPaiement.vers(creerTentative(commande));
        });
    }

    /**
     * Trace d'un geste « payer » qui n'a mené à aucune page de paiement. Le numéro de la
     * commande et les références du prestataire, sans montant ni identité : de quoi
     * retrouver le paiement chez lui, rien de plus.
     */
    private DepartPaiement sansRedirection(Commande commande, Relecture relecture, DepartPaiement depart) {
        log.info("Paiement de la commande {} sans redirection : {}. Tentatives relues chez le "
                        + "prestataire : {}.",
                commande.getNumero(), depart.issue(),
                relecture.relues().isEmpty() ? "aucune" : String.join(" | ", relecture.relues()));
        return depart;
    }

    private static String decrire(TentativeOuverte tentative, EtatPaiement etat) {
        return "%s statut %s, page rendue %s, page gardée %s, annulable %s, expiration %s".formatted(
                tentative.reference(), etat.statut(),
                etat.urlPaiement() == null ? "non" : "oui",
                tentative.pageGardee() == null ? "non" : "oui",
                etat.annulable() ? "oui" : "non",
                etat.expireLe() == null ? "inconnue" : etat.expireLe());
    }

    private String creerTentative(Commande commande) {
        Paiement paiement = new Paiement(commande, commande.getMontantTvac(), horloge.instant());
        PaiementCree cree = prestataire.creerPaiement(new DemandePaiement(
                commande.getNumero(), commande.getMontantTvac(),
                paiement.getDevise(), paiement.getCleIdempotence(),
                urlRetour(commande.getReference()), urlNotification()));
        paiement.enregistrerReferencePrestataire(cree.referencePrestataire());
        paiement.garderPageDePaiement(cree.urlRedirection());
        paiements.saveAndFlush(paiement);
        return cree.urlRedirection();
    }

    /** La violation vient-elle de l'index d'unicité de la tentative ouverte (V51) ? */
    static boolean violeLaTentativeOuverteUnique(Throwable erreur) {
        for (Throwable cause = erreur; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException contrainte
                    && INDEX_TENTATIVE_OUVERTE.equalsIgnoreCase(contrainte.getConstraintName())) {
                return true;
            }
        }
        return false;
    }

    private static void exigerAttenteDePaiement(Commande commande) {
        if (commande.getStatut() != StatutCommande.EN_ATTENTE_PAIEMENT) {
            throw new PaiementImpossibleException();
        }
    }

    // --- retour du membre depuis la page du prestataire --------------------------------

    /**
     * Constate l'issue du paiement au retour du membre, et rend la situation du
     * paiement à l'issue de ce constat : payée, en cours de traitement, échouée, ou
     * encore à payer après un abandon.
     *
     * <p><b>Le retour n'est PAS une preuve de paiement</b>, et rien ici ne le traite
     * comme tel. Le prestataire y renvoie le membre quelle que soit l'issue (y compris
     * après un abandon pur et simple) et l'adresse est une URL que
     * n'importe qui peut ouvrir. Ce qui tranche reste ce qui tranchait déjà : le
     * statut RELU chez le prestataire par {@link #traiterNotification}. Le retour ne
     * fait que déclencher cette relecture plus tôt.</p>
     *
     * <p><b>Pourquoi ce déclenchement est nécessaire et non redondant.</b> La
     * notification serveur à serveur n'arrive pas toujours : elle n'est même pas
     * demandée quand le site n'est pas joignable depuis l'extérieur, ce qui est le cas
     * de tout poste de développement. Sans cette réconciliation, la commande resterait
     * EN_ATTENTE_PAIEMENT après un paiement réussi, puis serait annulée par le job
     * RM-21 au bout de trente minutes, soit un encaissement réel sans commande en face.</p>
     *
     * <p><b>Aucun risque de double effet</b> : l'appel emprunte exactement le chemin du
     * webhook, dont l'idempotence vient de l'état sous verrou pessimiste. Webhook et
     * retour peuvent donc arriver dans n'importe quel ordre, ou tous les deux : la
     * facture n'est émise qu'une fois, sur la transition réelle, et la numérotation
     * continue sans trou n'est pas plus exposée qu'avant.</p>
     *
     * <p>Cette absence de double effet porte sur le traitement d'une notification, pas
     * sur l'initiation : relire un paiement ne dit rien des autres tentatives de la
     * commande. C'est {@link #initierPaiement} qui refuse d'en ouvrir une seconde tant
     * qu'une tentative peut encore aboutir.</p>
     */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public SituationPaiement constaterRetour(UUID referenceCommande, String email) {
        // Ni la commande ni le paiement ne sont chargés avant la relecture. Chargés plus tôt,
        // ils resteraient dans la session à l'état d'avant une notification concurrente : le
        // verrou de la relecture ne rafraîchit pas une entité déjà en session, et le retour
        // échouait sur la version du paiement ou aurait confirmé deux fois la commande
        // (recette du 2026-11-30, retour en 500 après un paiement réussi). La requête filtre
        // sur le membre : rien n'est relu pour la commande d'un autre.
        List<String> references = paiements.referencesDesTentatives(referenceCommande, email, PageRequest.of(0, 1));
        String reference = references.isEmpty() ? null : references.get(0);
        // Une tentative sans référence prestataire n'a jamais quitté le site : il n'y a rien
        // à relire chez lui.
        Optional<IssueRelecture> issue = reference == null || reference.isBlank()
                ? Optional.empty()
                : Optional.of(traiterNotification(reference));

        Commande commande = commandeDuMembre(referenceCommande, email);
        issue.ifPresentOrElse(
                relecture -> journaliserRetour(commande, relecture),
                () -> log.info("Retour du membre pour la commande {} : statut relu chez "
                                + "le prestataire = aucun, aucune tentative n a quitte "
                                + "le site.",
                        commande.getNumero()));
        Optional<Paiement> derniere = paiements.findFirstByCommandeOrderByDateInitiationDescIdDesc(commande);
        // Chargées après la relecture, la commande et la tentative portent l'état qu'elle a
        // constaté, ou celui qu'une notification concurrente a validé avant elle.
        return SituationPaiement.de(commande.getStatut(),
                derniere.map(Paiement::getStatut).orElse(null),
                commande.delaiDePaiementDepasse(horloge.instant(),
                        ExpirationCommandesJob.DELAI_PAIEMENT));
    }

    /**
     * Trace du retour du membre, à lire côte à côte avec celle de la notification
     * serveur à serveur écrite par le contrôleur de webhook.
     *
     * <p>Le numéro de commande, et non sa référence technique : c'est lui qui figure
     * sur la facture et dans les autres traces de ce service, donc le seul identifiant
     * par lequel l'exploitant relie une ligne de journal à un dossier. Ni montant, ni
     * adresse, ni identifiant d'accès : une trace d'exploitation n'a pas besoin de
     * porter une donnée personnelle pour être utile.</p>
     */
    private void journaliserRetour(Commande commande, IssueRelecture issue) {
        log.info("Retour du membre pour la commande {} : statut relu chez le prestataire "
                        + "= {}, {}.",
                commande.getNumero(), issue.statutRelu(), issue.effet().libelle());
    }

    // --- notification entrante (webhook) ----------------------------------------------

    /**
     * Traite une notification du prestataire. Rejouable sans double effet : voir
     * le Javadoc de classe pour la sécurité (statut relu, jamais le payload) et
     * l'idempotence par l'état.
     *
     * @return ce que la relecture a constaté et ce qu'elle a changé, pour que chacun
     *         des deux déclencheurs (retour du membre, notification serveur à serveur)
     *         rédige SA ligne de journal. Rendre l'information plutôt que de l'écrire
     *         ici est ce qui permet de distinguer les deux chemins, que
     *         {@code docs/deploiement.md} demande de voir arriver tour à tour. Une
     *         ligne écrite au fond de cette méthode serait identique dans les deux cas.
     */
    @Transactional
    public IssueRelecture traiterNotification(String referencePrestataire) {
        // Une référence inconnue s'arrête avant tout appel au prestataire : elle arrive par
        // une requête anonyme.
        if (!paiements.existsByReferenceMollie(referencePrestataire)) {
            throw new RessourceIntrouvableException("Paiement", referencePrestataire);
        }
        // Stratégie sécurité §11 : seul l'état relu chez le prestataire fait foi. Il est relu
        // avant le verrou, qui ne retient pas la ligne pendant un aller-retour réseau. Un
        // état relu plus tôt qu'une notification concurrente ne défait rien : appliquer ne
        // fait avancer le paiement que vers un état qu'il n'a pas encore.
        EtatPaiement etat = prestataire.lireEtat(referencePrestataire);
        // Mollie notifie aussi par cette adresse un remboursement qui passe processing,
        // refunded ou failed, avec l'identifiant du paiement (docs.mollie.com/référence/webhooks).
        // Le statut du paiement reste « paid » : seule la liste de ses remboursements dit ce qui
        // a changé. Relue avant le verrou, comme l'état, et seulement si un remboursement est
        // passé par le prestataire.
        List<EtatRemboursement> remboursements = paiements.aUnRemboursementChezLePrestataire(referencePrestataire)
                ? prestataire.lireRemboursements(referencePrestataire)
                : List.of();
        return appliquer(paiementPrestataire(referencePrestataire), etat, remboursements);
    }

    /**
     * Applique un état que l'appelant vient de lire chez le prestataire, par le chemin
     * de la notification. Le job RM-21 lit hors transaction, pour ne pas tenir une
     * connexion pendant l'aller-retour, puis rend ici ce qu'il a lu.
     */
    @Transactional
    public IssueRelecture constater(String referencePrestataire, EtatPaiement etat) {
        return appliquer(paiementPrestataire(referencePrestataire), etat, List.of());
    }

    private Paiement paiementPrestataire(String referencePrestataire) {
        return paiements.verrouillerParReferenceMollie(referencePrestataire)
                .orElseThrow(() -> new RessourceIntrouvableException(
                        "Paiement", referencePrestataire));
    }

    /**
     * Applique un état relu chez le prestataire, dans la transaction de l'appelant :
     * celle de la notification, ou celle qu'ouvre la reprise d'une tentative après une
     * relecture faite hors transaction.
     */
    private IssueRelecture appliquer(Paiement paiement, EtatPaiement etat,
                                     List<EtatRemboursement> remboursements) {
        String referencePrestataire = paiement.getReferenceMollie();
        // Le moyen arrive dans la même réponse que le statut, et se pose dès qu'il est
        // connu, y compris sur un paiement qui n'a pas encore abouti. L'entité refuse
        // de le réécrire, donc un rejeu ne peut pas l'altérer.
        paiement.enregistrerMethode(etat.methode());
        StatutPaiement statutAuthentique = etat.statut();
        if (paiement.getStatut() == StatutPaiement.REMBOURSE
                || paiement.getStatut() == StatutPaiement.REMBOURSEMENT_ECHOUE) {
            // Un paiement remboursé reste « paid » chez Mollie : le confirmer de nouveau
            // tenterait REMBOURSE vers REUSSI, que l'entité refuse, et la notification d'un
            // remboursement échouerait sans fin. Seul le remboursement peut avoir changé.
            return new IssueRelecture(statutAuthentique, suivreLeRemboursement(paiement, remboursements));
        }
        IssueRelecture.Effet effet = switch (statutAuthentique) {
            case REUSSI -> confirmer(paiement);
            case ECHOUE, EXPIRE -> clore(paiement, statutAuthentique);
            case EN_COURS -> {
                if (paiement.getStatut() == StatutPaiement.INITIE) {
                    paiement.mettreEnCours();
                    paiements.saveAndFlush(paiement);
                    yield IssueRelecture.Effet.EN_ATTENTE;
                }
                yield IssueRelecture.Effet.DEJA_TRAITE;
            }
            case INITIE -> IssueRelecture.Effet.EN_ATTENTE; // rien de neuf à constater
            case REMBOURSE, REMBOURSEMENT_ECHOUE -> {
                // Aucune projection d'un statut de paiement Mollie ne les rend : un
                // remboursement se lit dans la liste des remboursements, plus haut.
                log.warn("Statut {} recu pour le paiement {} : ignore.", statutAuthentique,
                        referencePrestataire);
                yield IssueRelecture.Effet.DEJA_TRAITE;
            }
        };
        return new IssueRelecture(statutAuthentique, effet);
    }

    /**
     * Paiement confirmé par le prestataire. Le verrou pessimiste sur la commande
     * sérialise ce traitement avec le job d'expiration et les webhooks rejoués.
     * L'état relu sous verrou décide ensuite, une fois pour toutes.
     */
    private IssueRelecture.Effet confirmer(Paiement paiement) {
        Commande commande = commandes.verrouillerParId(paiement.getCommande().getId())
                .orElseThrow(() -> new RessourceIntrouvableException(
                        "Commande", paiement.getCommande().getId()));

        if (commande.getStatut() == StatutCommande.PAYEE) {
            // Webhook rejoué : tout est déjà fait. On aligne au besoin le paiement
            // sur la réalité, et rien d'autre : ni stock, ni événement.
            confirmerLePaiementSeul(paiement);
            return IssueRelecture.Effet.DEJA_TRAITE;
        }
        if (commande.getStatut() == StatutCommande.ANNULEE) {
            return encaisserApresAnnulation(paiement, commande);
        }

        paiement.confirmer(horloge.instant());
        commande.confirmerPaiement(horloge.instant());
        decrementerStock(commande);
        paiements.saveAndFlush(paiement);
        commandes.saveAndFlush(commande);
        // Publié UNE fois, sur la transition réelle uniquement : point d'accroche de
        // la facture (RM-22, bloc suivant) et du courriel de confirmation.
        evenements.publishEvent(new CommandePayeeEvent(commande.getReference()));
        return IssueRelecture.Effet.FACTURE_EMISE;
    }

    /**
     * L'encaissement est réel mais la commande est annulée, et ne ressuscite pas : le
     * stock et les prix ont pu changer depuis. Le paiement est enregistré comme reçu
     * après annulation, le garage et le membre sont prévenus une fois, et un
     * administrateur le rembourse depuis le back-office. Le job RM-21 lit le statut
     * chez le prestataire avant d'annuler : ce cas reste celui d'une course entre sa
     * lecture et la notification, ou d'une tentative close avant ce changement.
     */
    private IssueRelecture.Effet encaisserApresAnnulation(Paiement paiement, Commande commande) {
        if (paiement.getStatut() == StatutPaiement.REUSSI
                || paiement.getStatut() == StatutPaiement.REMBOURSE) {
            // Notification rejouée : déjà enregistré, déjà signalé.
            return IssueRelecture.Effet.DEJA_TRAITE;
        }
        paiement.constaterEncaissementApresAnnulation(horloge.instant());
        paiements.saveAndFlush(paiement);
        log.warn("Paiement {} encaissé sur la commande {} déjà annulée : à rembourser "
                        + "depuis le back-office.",
                paiement.getReference(), commande.getNumero());
        evenements.publishEvent(new PaiementApresAnnulationEvent(
                paiement.getReference(), commande.getReference()));
        return IssueRelecture.Effet.ENCAISSE_APRES_ANNULATION;
    }

    /**
     * Remboursement relu à la notification du paiement. S'il n'aboutira pas (failed, ou canceled
     * depuis le tableau de bord du prestataire), l'argent est revenu au garage : le paiement passe
     * REMBOURSEMENT_ECHOUE, une fois, et le garage peut le rembourser par virement. La note de
     * crédit déjà émise ne change pas.
     */
    private IssueRelecture.Effet suivreLeRemboursement(Paiement paiement,
                                                      List<EtatRemboursement> remboursements) {
        if (paiement.getStatut() != StatutPaiement.REMBOURSE
                || paiement.getModeRemboursement() != ModeRemboursement.PRESTATAIRE) {
            return IssueRelecture.Effet.DEJA_TRAITE;
        }
        boolean nAboutiraPas = remboursements.stream()
                .filter(remboursement -> remboursement.referencePrestataire()
                        .equals(paiement.getReferenceRemboursement()))
                .anyMatch(remboursement -> remboursement.statut().nAboutiraPas());
        if (!nAboutiraPas) {
            return IssueRelecture.Effet.DEJA_TRAITE;
        }
        paiement.constaterEchecDuRemboursement(horloge.instant());
        paiements.saveAndFlush(paiement);
        log.warn("Remboursement {} du paiement {} (commande {}) non abouti chez le prestataire : "
                        + "a rembourser par virement.", paiement.getReferenceRemboursement(),
                paiement.getReference(), paiement.getCommande().getNumero());
        evenements.publishEvent(new RemboursementNonAboutiEvent(paiement.getReference()));
        return IssueRelecture.Effet.REMBOURSEMENT_NON_ABOUTI;
    }

    private void confirmerLePaiementSeul(Paiement paiement) {
        if (paiement.getStatut() != StatutPaiement.REUSSI) {
            paiement.confirmer(horloge.instant());
            paiements.saveAndFlush(paiement);
        }
    }

    /** Échec ou expiration : terminal pour CE paiement, la commande attend toujours. */
    private IssueRelecture.Effet clore(Paiement paiement, StatutPaiement cible) {
        if (paiement.estTermine()) {
            return IssueRelecture.Effet.DEJA_TRAITE; // rejouée : déjà constaté
        }
        if (cible == StatutPaiement.ECHOUE) {
            paiement.echouer(horloge.instant());
        } else {
            paiement.expirer(horloge.instant());
        }
        paiements.saveAndFlush(paiement);
        return IssueRelecture.Effet.TENTATIVE_CLOSE;
    }

    /**
     * Règle (a) du décrément : au paiement confirmé, chaque pièce est décomptée par
     * identifiant croissant, pour que deux paiements prennent leurs verrous dans le même
     * ordre. Si le stock est devenu insuffisant (un autre membre a payé la même pièce
     * entre-temps, rien n'était réservé) la commande reste PAYEE (on n'annule pas un
     * encaissement), le stock plancher à 0, le drapeau {@code rupture_a_honorer} lève
     * l'alerte et la trace ci-dessous dit QUOI honorer. Le garage gère hors ligne.
     *
     * <p>Le décompte passe par {@link PieceRepository#retirerAuPlus}, comme à la clôture
     * d'une intervention, et non par un verrou JPQL sur la pièce : {@code lignesDe} l'a
     * déjà chargée, et le verrou rendait l'instance gérée sans relire son stock. Deux
     * paiements simultanés de la même pièce perdaient un décompte
     * ({@code StockPaiementsConcurrenceIT}, rouge avant ce correctif).</p>
     */
    private void decrementerStock(Commande commande) {
        Map<Long, Integer> demandes = new TreeMap<>();
        Map<Long, String> libelles = new HashMap<>();
        for (LignePanier ligne : commandes.lignesDe(commande)) {
            // Ceinture et bretelles. lignesDe ne rend déjà QUE les lignes de pièce, car
            // son JOIN FETCH est une jointure interne. Ce garde n'est pas
            // atteint aujourd'hui. Il protège d'un élargissement futur de la requête,
            // qui ferait sinon lever une NPE sur getPiece() au moment du paiement.
            if (ligne.estService()) {
                continue;
            }
            demandes.merge(ligne.getPiece().getId(), (int) ligne.getQuantite(), Integer::sum);
            libelles.putIfAbsent(ligne.getPiece().getId(), ligne.getLibelleFige());
        }
        String auteur = auditeur.getCurrentAuditor().orElse(null);
        List<String> ruptures = new ArrayList<>();
        demandes.forEach((pieceId, demande) -> {
            int disponible = pieces.retirerAuPlus(pieceId, demande, auteur);
            if (disponible < demande) {
                commande.signalerRupture();
                ruptures.add("%s (demande %d, en stock %d)"
                        .formatted(libelles.get(pieceId), demande, disponible));
            }
        });
        if (!ruptures.isEmpty()) {
            log.warn("Rupture a honorer sur la commande {} : {}",
                    commande.getNumero(), String.join(" ; ", ruptures));
        }
    }

    // --- adresses absolues remises au prestataire --------------------------------------

    /**
     * Où le prestataire renvoie le membre une fois la page de paiement quittée.
     *
     * <p>Absolue et dérivée de {@code autoservplus.url-publique}, non de la requête
     * en cours : le prestataire renvoie un navigateur vers le site tel qu'il est
     * joignable depuis l'extérieur, ce que l'URL vue par le serveur derrière un
     * reverse proxy ne dit pas.</p>
     */
    private String urlRetour(UUID referenceCommande) {
        return urlPublique + "/commande/" + referenceCommande + "/retour";
    }

    /** Où le prestataire notifie le serveur, sans navigateur ni session. */
    private String urlNotification() {
        return urlPublique + "/webhooks/paiement";
    }

    // --- helpers ----------------------------------------------------------------------

    private Commande commandeDuMembre(UUID reference, String email) {
        Commande commande = commandes.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", reference));
        if (!commande.getMembre().getEmail().equals(email)) {
            throw new RessourceIntrouvableException("Commande", reference);
        }
        return commande;
    }
}
