package be.autoservplus.retractation.service;

import be.autoservplus.intervention.service.InterventionService;
import be.autoservplus.retractation.domain.StatutDemandeAnnulation;
import java.util.Optional;
import java.util.function.Function;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.MotifAnnulationCommande;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.ConflitConcurrenceException;
import be.autoservplus.common.exception.RegleMetierException;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.facturation.domain.Avoir;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.repository.FactureRepository;
import be.autoservplus.facturation.service.AvoirService;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.retractation.domain.DemandeAnnulation;
import be.autoservplus.retractation.repository.DemandeAnnulationRepository;
import be.autoservplus.retractation.web.dto.DemandeAnnulationVueAdmin;
import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.domain.VirementClient;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import be.autoservplus.vente.service.ControleVirement;
import be.autoservplus.vente.service.DemandeRemboursement;
import be.autoservplus.vente.service.PrestatairePaiement;
import be.autoservplus.vente.service.RemboursementCree;
import be.autoservplus.vente.service.RendezVousCommandeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Décision du garage sur une demande de rétractation (F30, RM-23) : validation
 * (remboursement, note de crédit, changements d'état) ou refus motive.
 *
 * <p><b>Pourquoi ce service vit dans {@code retractation} et non dans {@code vente}
 * ou {@code facturation}.</b> Valider une rétractation touche les deux : il faut
 * rembourser un paiement (vente) et contre-passer une facture (facturation). Le
 * projet a déjà tranche que la vente ignore la facturation : c'est la facture qui
 * naît de la commande, jamais l'inverse. Loger l'orchestration dans l'un des deux
 * modules créerait donc la dépendance que ce choix évitait. Un module dédié, qui
 * dépend des deux sans qu'aucun ne depende de lui, laisse la fleche dans le bon
 * sens.</p>
 *
 * <p><b>Tout dans une transaction, l'appel externe en dernier.</b> Avoir émis,
 * commande basculee, demande tranchée, puis seulement l'appel au prestataire, puis
 * l'écriture de la référence de remboursement. Si le prestataire refuse, tout est
 * annule : aucun avoir, aucun numéro consomme dans la suite légale, aucune commande
 * remboursée sans argent rendu. Reste la fenêtre inverse, le prestataire accepte
 * mais le commit échoue : le remboursement a eu lieu, la base n'en sait rien. C'est
 * la que sert la clé d'idempotence <b>dérivée du paiement</b> : rejouer la validation
 * envoie la même clé, le prestataire reconnaît le mouvement et ne rend pas l'argent
 * deux fois. Une clé tirée au hasard aurait double le remboursement.</p>
 *
 * <p><b>Idempotence à trois étages</b> contre le double-clic et les deux
 * administrateurs simultanés : {@code @Version} sur la demande fait perdre le
 * second, l'index unique {@code uq_avoir_facture} refuse un second avoir si le
 * verrou est passé, et la clé d'idempotence protège le prestataire si tout le reste
 * a échoué. Chaque étage rattrape ce que le précédent ne peut pas voir.</p>
 *
 * <p>{@code @PreAuthorize} de classe en défense en profondeur : la protection d'URL
 * {@code /admin/**} filtre déjà le rôle, mais elle ne protege que les appels qui
 * passent par une URL. Même patron que {@code AdminRdvService} et
 * {@code AdminCatalogueService}.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMINISTRATEUR')")
public class AdminRetractationService {

    private static final Logger log = LoggerFactory.getLogger(AdminRetractationService.class);

    private final DemandeAnnulationRepository demandes;
    private final CommandeRepository commandes;
    private final PaiementRepository paiements;
    private final FactureRepository factures;
    private final AvoirService avoirs;
    private final PrestatairePaiement prestataire;
    private final UtilisateurRepository utilisateurs;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;
    private final FuseauGarage fuseau;
    private final RendezVousCommandeService rendezVous;
    private final InterventionService dossiers;

    public AdminRetractationService(DemandeAnnulationRepository demandes,
                                    CommandeRepository commandes,
                                    PaiementRepository paiements,
                                    FactureRepository factures,
                                    AvoirService avoirs,
                                    PrestatairePaiement prestataire,
                                    UtilisateurRepository utilisateurs,
                                    ApplicationEventPublisher evenements,
                                    Clock horloge,
                                    FuseauGarage fuseau,
                                    RendezVousCommandeService rendezVous,
                                    InterventionService dossiers) {
        this.dossiers = dossiers;
        this.rendezVous = rendezVous;
        this.fuseau = fuseau;
        this.demandes = demandes;
        this.commandes = commandes;
        this.paiements = paiements;
        this.factures = factures;
        this.avoirs = avoirs;
        this.prestataire = prestataire;
        this.utilisateurs = utilisateurs;
        this.evenements = evenements;
        this.horloge = horloge;
    }

    // --- file de traitement ------------------------------------------------------------

    /** Demandes en attente de décision, de la plus ancienne à la plus récente. */
    public List<DemandeAnnulationVueAdmin> demandesEnAttente() {
        ZoneId zone = fuseau.zone();
        Instant maintenant = horloge.instant();
        return demandes.enAttente().stream()
                .map(demande -> DemandeAnnulationVueAdmin.de(demande, zone, maintenant,
                        virementPossible(demande.getCommande().getReference()),
                        // lignesDe ne rend que les lignes de pièce.
                        !commandes.lignesDe(demande.getCommande()).isEmpty()))
                .toList();
    }

    /**
     * Historique complet des demandes d'une commande, de la plus récente à la plus
     * ancienne, pour son détail au back-office. Le membre ne voit que la dernière.
     */
    public List<DemandeAnnulationVueAdmin> historiqueDeLaCommande(UUID referenceCommande) {
        ZoneId zone = fuseau.zone();
        Instant maintenant = horloge.instant();
        return demandes.historiqueDeLaCommande(referenceCommande).stream()
                .map(demande -> DemandeAnnulationVueAdmin.de(demande, zone, maintenant))
                .toList();
    }

    /** Une demande precise, pour l'écran de refus motive et celui du virement. */
    public DemandeAnnulationVueAdmin vue(UUID reference) {
        DemandeAnnulation demande = charger(reference);
        return DemandeAnnulationVueAdmin.de(demande, fuseau.zone(), horloge.instant(),
                virementPossible(demande.getCommande().getReference()));
    }

    // --- décisions ---------------------------------------------------------------------

    /**
     * Accepte la rétractation : la facture est contre-passée par une note de crédit,
     * le paiement est remboursé chez le prestataire, la commande passe REMBOURSEE.
     *
     * @throws RessourceIntrouvableException référence de demande inconnue
     * @throws RegleMetierException          la commande n'a pas de facture ou pas de
     *                                       paiement encaisse à rembourser
     * @throws ConflitConcurrenceException   un autre traitement a tranché cette demande
     * @throws IllegalStateException         la demande n'est plus en attente
     */
    @Transactional
    public DemandeAnnulation valider(UUID reference, String emailAdministrateur) {
        DemandeAnnulation demande = charger(reference);
        // Fail-fast avant tout effet de bord : sans lui, un second clic irait
        // jusqu'au remboursement pour échouer sur « aucun paiement encaisse ».
        demande.exigerEnAttente();
        Utilisateur administrateur = administrateur(emailAdministrateur);
        Instant maintenant = horloge.instant();

        // Verrou pessimiste sur la commande, relue sous ce verrou (CommandeVerrou) : il
        // sérialise cette validation avec un éventuel webhook ou job d'expiration qui
        // viserait la même ligne. Le second lecteur voit alors l'état déjà change et la
        // garde de l'entité tranche, au lieu d'ecraser l'autre.
        Commande commande = commandes.verrouillerParId(demande.getCommande().getId())
                .orElseThrow(() -> new RessourceIntrouvableException(
                        "Commande", demande.getCommande().getReference()));

        return contrePasserEtRembourser(commande, Avoir.MOTIF_RETRACTATION, null, emailAdministrateur, avoir -> {
            commande.rembourser(maintenant);
            demande.valider(avoir, administrateur, maintenant);
            // Une prestation rétractée ne s'exécute plus : ses rendez-vous à venir tombent avec
            // la décision, et un refus du prestataire plus bas les rétablit.
            rendezVous.annulerPourRetractation(commande, maintenant);
            // Ses dossiers seulement planifiés tombent avec elle : aucun travail n'y a commencé.
            dossiers.annulerLesDossiersPlanifiesDeLaCommande(commande.getId());
            return demande;
        });
    }

    /**
     * Ce que l'écran d'annulation par le garage montre avant de confirmer.
     *
     * @param montantTvac montant à rembourser, écrit comme sur les autres écrans (« 59,29 € »)
     */
    public record AnnulationProposee(UUID reference, String numero, String montantTvac) {
    }

    /**
     * La commande que le garage s'apprête à annuler, si elle peut l'être.
     *
     * @throws RefusTraduit commande non payée, entamée, ou demande de rétractation en attente
     */
    /**
     * Pourquoi la commande ne peut pas être annulée par le garage, ou vide si elle le peut.
     * Le détail de la commande ne montre le lien d'annulation que s'il aboutirait, et dit
     * sinon pourquoi.
     *
     * @return clé du message de refus
     */
    @Transactional(readOnly = true)
    public Optional<String> raisonDeNePasAnnuler(UUID referenceCommande) {
        try {
            annulationProposee(referenceCommande);
            return Optional.empty();
        } catch (RefusTraduit refus) {
            return Optional.of(refus.getCleMessage());
        }
    }

    public AnnulationProposee annulationProposee(UUID referenceCommande) {
        Commande commande = commandeAnnulable(referenceCommande);
        // Sans paiement encaissé il n'y a rien à rembourser : autant le dire avant le formulaire.
        paiementEncaisse(commande);
        return new AnnulationProposee(commande.getReference(), commande.getNumero(),
                FormatageRdv.eurosEcran(commande.getMontantTvac()));
    }

    /**
     * Le garage annule une commande payée et la rembourse en entier : note de crédit,
     * remboursement, rendez-vous à venir annulés, courriel au client avec le motif. Même
     * traitement que la rétractation acceptée, sans demande du membre.
     *
     * <p>Refusée pour une commande entamée (pièce remise, prestation exécutée ou dossier
     * ouvert) : le remboursement serait partiel, et une facture n'a qu'une note de crédit.
     * Le garage fixe alors lui-même le rendez-vous de ce qui reste.</p>
     *
     * @throws RefusTraduit             commande non payée, entamée, ou demande de rétractation
     *                                  en attente
     * @throws IllegalArgumentException motif absent
     */
    @Transactional
    public DemandeAnnulation annulerParLeGarage(UUID referenceCommande, String motif, String emailAdministrateur) {
        Utilisateur administrateur = administrateur(emailAdministrateur);
        Instant maintenant = horloge.instant();
        // Verrou d'abord, contrôle ensuite, sur une commande que cette transaction n'a pas encore
        // lue : de deux envois simultanés, le second attend, lit la commande déjà remboursée et
        // reçoit le refus « non payée » au lieu d'aller jusqu'à la note de crédit.
        Long id = commandes.idParReference(referenceCommande)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", referenceCommande));
        Commande commande = commandes.verrouillerParId(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", referenceCommande));
        exigerAnnulable(commande);
        return contrePasserEtRembourser(commande, Avoir.MOTIF_ANNULATION_GARAGE, null, emailAdministrateur, avoir -> {
            commande.rembourser(maintenant, MotifAnnulationCommande.EXCEPTION_ADMIN);
            DemandeAnnulation annulation =
                    DemandeAnnulation.parLeGarage(commande, motif, avoir, administrateur, maintenant);
            rendezVous.annulerPourAnnulationParLeGarage(commande, maintenant);
            dossiers.annulerLesDossiersPlanifiesDeLaCommande(commande.getId());
            return annulation;
        });
    }

    private Commande commandeAnnulable(UUID referenceCommande) {
        Commande commande = commandes.findByReference(referenceCommande)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", referenceCommande));
        exigerAnnulable(commande);
        return commande;
    }

    private void exigerAnnulable(Commande commande) {
        if (commande.getStatut() != StatutCommande.PAYEE) {
            throw new RefusTraduit("admin.commande.annulation.refus.non-payee",
                    "Seule une commande payée s'annule et se rembourse.");
        }
        if (demandes.existsByCommandeAndStatut(commande, StatutDemandeAnnulation.EN_ATTENTE)) {
            throw new RefusTraduit("admin.commande.annulation.refus.retractation-en-attente",
                    "Une demande de rétractation attend une décision pour cette commande.");
        }
        if (rendezVous.entamee(commande)) {
            // La phrase des prestations restantes ne s'écrit que s'il en reste à planifier.
            throw new RefusTraduit(commandes.lignesAPlanifier(commande.getId()).isEmpty()
                    ? "admin.commande.annulation.refus.entamee" : "admin.commande.annulation.refus.entamee.reste",
                    "Commande en partie exécutée ou remise : elle ne s'annule pas en entier.");
        }
    }

    /**
     * Accepte la rétractation alors que le prestataire a refusé de rembourser : le garage a
     * remboursé le client par virement, avec son accord exprès, et le note (V1003). Même décision
     * que {@link #valider}, sans appel au prestataire. Proposé seulement après ce refus.
     *
     * @throws RefusTraduit aucun refus du prestataire constaté, ou virement daté d'après aujourd'hui
     */
    @Transactional
    public DemandeAnnulation validerParVirement(UUID reference, VirementClient virement, String emailAdministrateur) {
        DemandeAnnulation demande = charger(reference);
        demande.exigerEnAttente();
        Utilisateur administrateur = administrateur(emailAdministrateur);
        Instant maintenant = horloge.instant();
        Commande commande = commandes.verrouillerParId(demande.getCommande().getId())
                .orElseThrow(() -> new RessourceIntrouvableException(
                        "Commande", demande.getCommande().getReference()));
        return contrePasserEtRembourser(commande, Avoir.MOTIF_RETRACTATION, virement, emailAdministrateur, avoir -> {
            commande.rembourser(maintenant);
            demande.valider(avoir, administrateur, maintenant);
            rendezVous.annulerPourRetractation(commande, maintenant);
            dossiers.annulerLesDossiersPlanifiesDeLaCommande(commande.getId());
            return demande;
        });
    }

    /**
     * Annule la commande alors que le prestataire a refusé de la rembourser : le garage l'a
     * remboursée par virement, avec l'accord exprès du client (V1003). Même annulation que
     * {@link #annulerParLeGarage}, sans appel au prestataire. Proposé seulement après ce refus.
     *
     * @throws RefusTraduit commande non annulable, aucun refus constaté, virement daté d'après
     *                      aujourd'hui
     */
    @Transactional
    public DemandeAnnulation annulerParLeGarageParVirement(UUID referenceCommande, String motif,
                                                           VirementClient virement, String emailAdministrateur) {
        Utilisateur administrateur = administrateur(emailAdministrateur);
        Instant maintenant = horloge.instant();
        Long id = commandes.idParReference(referenceCommande)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", referenceCommande));
        Commande commande = commandes.verrouillerParId(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", referenceCommande));
        exigerAnnulable(commande);
        return contrePasserEtRembourser(commande, Avoir.MOTIF_ANNULATION_GARAGE, virement, emailAdministrateur, avoir -> {
            commande.rembourser(maintenant, MotifAnnulationCommande.EXCEPTION_ADMIN);
            DemandeAnnulation annulation =
                    DemandeAnnulation.parLeGarage(commande, motif, avoir, administrateur, maintenant);
            rendezVous.annulerPourAnnulationParLeGarage(commande, maintenant);
            dossiers.annulerLesDossiersPlanifiesDeLaCommande(commande.getId());
            return annulation;
        });
    }

    /**
     * Note le refus du prestataire de rembourser cette commande, dans une transaction à part :
     * celle de la décision est déjà défaite. C'est ce refus qui ouvre le remboursement par
     * virement à l'écran (CDE art. VI.50 : le même moyen de paiement reste la règle).
     */
    @Transactional
    public void noterRefusDuRemboursement(UUID referenceCommande) {
        Commande commande = commandes.findByReference(referenceCommande)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", referenceCommande));
        Paiement paiement = paiementEncaisse(commande);
        paiement.constaterRefusDuRemboursement(horloge.instant());
        paiements.saveAndFlush(paiement);
    }

    /** Même constat, depuis la demande de rétractation dont la validation a été refusée. */
    @Transactional
    public void noterRefusDeLaDemande(UUID referenceDemande) {
        noterRefusDuRemboursement(charger(referenceDemande).getCommande().getReference());
    }

    /** Vrai si le prestataire a refusé de rembourser cette commande encore payée. */
    @Transactional(readOnly = true)
    public boolean virementPossible(UUID referenceCommande) {
        return commandes.findByReference(referenceCommande)
                .flatMap(commande -> paiements.findByCommandeAndStatutIn(commande, List.of(StatutPaiement.REUSSI))
                        .stream().findFirst())
                .map(Paiement::peutEtreRembourseParVirement)
                .orElse(false);
    }

    /**
     * Traitement commun à la rétractation acceptée et à l'annulation par le garage : note de
     * crédit, décision, puis remboursement chez le prestataire en dernier. {@code decision}
     * reçoit la note de crédit, pose les changements d'état et rend la demande à enregistrer.
     * Avec un {@code virement}, rien ne part chez le prestataire : la note de crédit dit le
     * virement, et le paiement le porte.
     */
    private DemandeAnnulation contrePasserEtRembourser(Commande commande, String motifAvoir,
                                                       VirementClient virement, String auteur,
                                                       Function<Avoir, DemandeAnnulation> decision) {
        Facture facture = factures.findByCommande(commande)
                .orElseThrow(() -> new RegleMetierException(
                        "RM-23", ("La commande %s n a pas de facture : rien a contre-passer. "
                                + "L emission a echoue ou n a pas encore eu lieu.")
                                .formatted(commande.getNumero())));
        Paiement paiement = paiementEncaisse(commande);
        if (virement != null) {
            if (!paiement.peutEtreRembourseParVirement()) {
                throw new RefusTraduit("admin.virement.erreur.sans-refus",
                        "Le virement ne se note qu'après un refus de Mollie.");
            }
            ControleVirement.exigerPasse(virement, LocalDate.ofInstant(horloge.instant(), fuseau.zone()));
        }

        // Avoir d'abord : il consomme un numéro de la suite légale, et c'est
        // l'opération la plus susceptible d'échouer sur une garde (idempotence,
        // cohérence des montants). Mieux vaut échouer avant d'avoir rendu l'argent.
        Avoir avoir = virement == null
                ? avoirs.contrePasser(facture, motifAvoir)
                : avoirs.contrePasserParVirement(facture, motifAvoir, virement.le());
        DemandeAnnulation demande = decision.apply(avoir);
        try {
            commandes.saveAndFlush(commande);
            demandes.saveAndFlush(demande);
        } catch (OptimisticLockingFailureException e) {
            throw new ConflitConcurrenceException(
                    "Cette demande vient d etre traitee par un autre administrateur.");
        }

        if (virement != null) {
            paiement.rembourserParVirement(virement, horloge.instant(), auteur);
            paiements.saveAndFlush(paiement);
            log.info("Annulation {} validee : commande {} remboursee par virement ({} EUR), avoir {}.",
                    demande.getReference(), commande.getNumero(), paiement.getMontant(), avoir.getNumero());
            evenements.publishEvent(new DecisionRetractationEvent(demande.getReference()));
            return demande;
        }

        // Appel externe en DERNIER : un refus du prestataire annule tout ce qui
        // précède, y compris le numéro d'avoir, rendu au compteur.
        RemboursementCree remboursement = prestataire.rembourser(new DemandeRemboursement(
                paiement.getReferenceMollie(), paiement.getMontant(), paiement.getDevise(),
                paiement.cleIdempotenceRemboursement()));
        paiement.rembourser(remboursement.referenceRemboursement());
        paiements.saveAndFlush(paiement);

        log.info("Annulation {} validee : commande {} remboursee ({} EUR), avoir {}, refund {}.",
                demande.getReference(), commande.getNumero(), paiement.getMontant(),
                avoir.getNumero(), remboursement.referenceRemboursement());
        evenements.publishEvent(new DecisionRetractationEvent(demande.getReference()));
        return demande;
    }

    /**
     * Oppose une exception au droit de rétractation (pièce montée, déballée, abîmée).
     *
     * <p>Rien n'est remboursé, aucun avoir n'est émis, la facture reste seule au
     * dossier : un refus ne produit aucun mouvement comptable. Le motif est
     * obligatoire, l'entité le refuse s'il est vide : c'est le professionnel qui doit
     * se justifier quand il refuse, pas le consommateur quand il demande.</p>
     */
    @Transactional
    public DemandeAnnulation refuser(UUID reference, String motif, String emailAdministrateur) {
        DemandeAnnulation demande = charger(reference);
        demande.exigerEnAttente();
        demande.refuser(motif, administrateur(emailAdministrateur), horloge.instant());
        try {
            demandes.saveAndFlush(demande);
        } catch (OptimisticLockingFailureException e) {
            throw new ConflitConcurrenceException(
                    "Cette demande vient d etre traitee par un autre administrateur.");
        }
        log.info("Retractation {} refusee sur la commande {}.",
                demande.getReference(), demande.getCommande().getNumero());
        evenements.publishEvent(new DecisionRetractationEvent(demande.getReference()));
        return demande;
    }

    // --- helpers ------------------------------------------------------------------------

    /**
     * Le paiement encaissé de la commande. Une commande peut porter plusieurs
     * paiements (chaque nouvelle tentative en crée un) mais un seul a abouti :
     * c'est celui-la qu'on rembourse. Son absence signale une incohérence (commande
     * PAYEE sans paiement REUSSI) qui doit remonter, pas être contournee.
     */
    private Paiement paiementEncaisse(Commande commande) {
        List<Paiement> encaisses =
                paiements.findByCommandeAndStatutIn(commande, List.of(StatutPaiement.REUSSI));
        if (encaisses.isEmpty()) {
            throw new RegleMetierException("RM-23",
                    "Aucun paiement encaisse sur la commande %s : rien a rembourser."
                            .formatted(commande.getNumero()));
        }
        return encaisses.get(0);
    }

    private DemandeAnnulation charger(UUID reference) {
        return demandes.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Demande d annulation", reference));
    }

    private Utilisateur administrateur(String email) {
        return utilisateurs.findByEmail(email)
                .orElseThrow(() -> new RessourceIntrouvableException("Utilisateur", email));
    }
}
