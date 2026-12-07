package be.autoservplus.vente.web;

import java.util.Map;
import java.util.LinkedHashMap;
import java.time.LocalDate;
import be.autoservplus.reservation.web.dto.JoursReservablesVue;
import be.autoservplus.vente.service.PrixModifieException;
import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.service.VersionsDocumentsService;
import be.autoservplus.vente.domain.SituationPaiement;
import be.autoservplus.vente.service.AdresseIncompleteException;
import be.autoservplus.vente.service.CgvNonAccepteesException;
import be.autoservplus.vente.service.CommandeEnAttenteException;
import be.autoservplus.vente.service.CommandeService;
import be.autoservplus.vente.service.UneCommandeEnAttente;
import be.autoservplus.vente.service.FenetreExecution;
import be.autoservplus.vente.service.DepartPaiement;
import be.autoservplus.vente.service.CreneauChoisiRefuseException;
import be.autoservplus.vente.service.RendezVousCommandeService;
import be.autoservplus.vente.service.PaiementImpossibleException;
import be.autoservplus.vente.service.PaiementService;
import be.autoservplus.vente.service.PanierService;
import be.autoservplus.vente.service.PanierVideException;
import be.autoservplus.vente.service.PieceInactiveException;
import be.autoservplus.vente.service.PrestataireIndisponibleException;
import be.autoservplus.vente.service.PrestataireRefusException;
import be.autoservplus.vente.service.StockInsuffisantException;
import be.autoservplus.vente.service.VehiculeAChoisirException;
import be.autoservplus.vente.service.AucunCreneauDansLaFenetreException;
import be.autoservplus.vente.web.dto.ConfirmationCommandeVue;
import be.autoservplus.vente.web.dto.PanierVue;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Récapitulatif et validation de commande (F14, sans paiement), sous /commande.
 *
 * <p>Le POST porte l'acceptation des CGV (revalidée côté serveur, l'attribut
 * {@code required} de la case n'est qu'un confort) et capture l'adresse IP de la
 * requête pour la preuve contractuelle : l'IP ne transite ni par l'URL ni par les
 * journaux, elle part au service et ne vit qu'en colonne de preuve. Le bouton de
 * validation porte la mention « Commande avec obligation de paiement »
 * (art. VI.45 CDE, clé i18n {@code commande.bouton}).</p>
 *
 * <p>Refus métier : le récapitulatif est réaffiché avec le message sous la zone
 * concernée (CGV ou lignes). Succès : PRG vers la page de confirmation, adressée
 * par la référence publique de la commande. {@code RessourceIntrouvableException}
 * n'est pas catchée, commande d'autrui ou inconnue : 404.</p>
 */
@Controller
@RequestMapping("/commande")
public class CommandeController {

    private static final Logger JOURNAL = LoggerFactory.getLogger(CommandeController.class);

    private final CommandeService service;
    private final PanierService paniers;
    private final PaiementService paiements;
    private final MessageSource messages;
    private final VersionsDocumentsService versionsDocuments;
    private final FenetreExecution fenetres;
    private final FuseauGarage fuseau;
    private final RendezVousCommandeService rendezVous;
    private final UneCommandeEnAttente commandeEnAttente;

    private static final DateTimeFormatter HEURE = DateTimeFormatter.ofPattern("HH:mm");

    /**
     * Numéro de la commande annulée par la nouvelle, gardé en session le temps du détour par le
     * prestataire : un message flash posé avant la redirection vers sa page ne survit pas au
     * retour, il vise l'adresse du prestataire. Le retour du paiement le dit au client.
     */
    static final String COMMANDE_REMPLACEE = "commandeRemplacee";

    public CommandeController(CommandeService service, PanierService paniers,
                              PaiementService paiements, MessageSource messages,
                              VersionsDocumentsService versionsDocuments,
                              FenetreExecution fenetres, FuseauGarage fuseau,
                              RendezVousCommandeService rendezVous, UneCommandeEnAttente commandeEnAttente) {
        this.rendezVous = rendezVous;
        this.commandeEnAttente = commandeEnAttente;
        this.fenetres = fenetres;
        this.fuseau = fuseau;
        this.service = service;
        this.versionsDocuments = versionsDocuments;
        this.paniers = paniers;
        this.paiements = paiements;
        this.messages = messages;
    }

    @GetMapping
    public String recapitulatif(@AuthenticationPrincipal UserDetails membre,
                                Model modele,
                                RedirectAttributes redirection) {
        // Avant la lecture du panier : il s'affiche au prix du catalogue d'aujourd'hui, et le
        // récapitulatif dit chaque prix qui a changé depuis l'ajout.
        modele.addAttribute("prixRevus", service.reprendreLesPrixDuPanier(membre.getUsername()));
        PanierVue panier = paniers.panierDuMembre(membre.getUsername());
        if (panier.estVide()) {
            redirection.addFlashAttribute("erreur", msg("commande.erreur.panier-vide"));
            return "redirect:/panier";
        }
        modele.addAttribute("titre", msg("commande.recap.titre"));
        modele.addAttribute("panier", panier);
        modele.addAttribute("adresseIncomplete", !service.adresseComplete(membre.getUsername()));
        ajouterVersionCgv(modele);
        ajouterFenetre(membre, modele, panier);
        ajouterRendezVous(membre, modele);
        return "vente/recapitulatif";
    }

    /**
     * Véhicules à rendez-vous et leurs jours réservables (K14), dans la fenêtre sans la case
     * VI.53, qui s'affiche décochée : la cocher recharge les jours de chaque véhicule.
     */
    private void ajouterRendezVous(UserDetails membre, Model modele) {
        var vehicules = service.vehiculesARendezVous(membre.getUsername());
        Map<UUID, JoursReservablesVue> jours = new LinkedHashMap<>();
        vehicules.forEach(v -> jours.put(v.reference(), JoursReservablesVue.de(
                service.joursAuRecapitulatif(membre.getUsername(), v.reference(), false), null,
                LocaleContextHolder.getLocale())));
        modele.addAttribute("vehiculesARendezVous", vehicules);
        modele.addAttribute("joursParVehicule", jours);
    }

    /** Fragment HTMX : les jours réservables d'un véhicule, selon la case VI.53. */
    @GetMapping("/jours")
    public String joursAuRecapitulatif(@AuthenticationPrincipal UserDetails membre,
                                       @RequestParam UUID vehicule,
                                       @RequestParam(defaultValue = "false") boolean renonciationVi53,
                                       Model modele) {
        modele.addAttribute("nom", "jour-" + vehicule);
        modele.addAttribute("legende", msg("commande.rendez-vous.date"));
        modele.addAttribute("jours", JoursReservablesVue.de(
                service.joursAuRecapitulatif(membre.getUsername(), vehicule, renonciationVi53), null,
                LocaleContextHolder.getLocale()));
        // La phrase « à partir du » suit la case comme la liste, par le même calcul (K32).
        modele.addAttribute("premierJour", service.premierJourAuRecapitulatif(membre.getUsername(), renonciationVi53)
                .orElse(fenetres.siConclueAujourdhui(renonciationVi53).aPartirDu()));
        return "vente/fragments/jours-recapitulatif :: seul";
    }

    /**
     * Fragment HTMX : heures proposées au récapitulatif pour les prestations d'un véhicule, un
     * jour donné, dans la fenêtre que fixe la case VI.53 telle qu'elle est cochée à cet instant.
     */
    @GetMapping("/creneaux")
    public String creneauxAuRecapitulatif(@AuthenticationPrincipal UserDetails membre,
                                          @RequestParam UUID vehicule,
                                          @RequestParam(defaultValue = "false") boolean renonciationVi53,
                                          @RequestParam Map<String, String> parametres,
                                          Model modele) {
        // Le jour vient du groupe de jours du véhicule, nommé par lui (K14) : deux véhicules ont
        // chacun le leur. L'ancien nom, un champ de date commun, reste lu.
        String valeur = parametres.getOrDefault("jour-" + vehicule, parametres.get("jour"));
        LocalDate jour = valeur == null || valeur.isBlank() ? null : LocalDate.parse(valeur);
        modele.addAttribute("vehicule", vehicule);
        modele.addAttribute("jourChoisi", jour);
        modele.addAttribute("creneaux", jour == null ? java.util.List.of()
                : service.creneauxAuRecapitulatif(membre.getUsername(), vehicule, jour, renonciationVi53));
        return "vente/fragments/creneaux-recapitulatif :: liste";
    }

    @PostMapping
    public String valider(@AuthenticationPrincipal UserDetails membre,
                          @RequestParam(defaultValue = "false") boolean cgv,
                          @RequestParam(defaultValue = "false") boolean renonciationVi53,
                          @RequestParam java.util.Map<String, String> parametres,
                          HttpServletRequest requete,
                          Model modele,
                          RedirectAttributes redirection) {
        try {
            // Une seule commande attend son paiement : la précédente, relue chez le prestataire,
            // sera annulée avec la création de celle-ci, ou la refuse si son paiement est ouvert.
            Optional<String> remplacee = commandeEnAttente.verifierAvantUneNouvelle(membre.getUsername());
            ConfirmationCommandeVue confirmation = service.passerCommande(
                    membre.getUsername(), cgv, renonciationVi53, requete.getRemoteAddr(),
                    creneauxChoisis(parametres));
            remplacee.ifPresent(numero -> requete.getSession().setAttribute(COMMANDE_REMPLACEE, numero));
            // « Commande avec obligation de paiement » annonce le paiement : le membre part
            // chez le prestataire dans la même requête. La page de confirmation reste le
            // repli, avec les messages d'aujourd'hui, quand aucune page de paiement n'est
            // rendue (prestataire en panne, paiement refusé).
            return partirVersLePaiement(confirmation.reference(), membre.getUsername(), redirection);
        } catch (CgvNonAccepteesException e) {
            return recapAvecErreur(membre, modele, "erreurCgv", msg("commande.erreur.cgv"));
        } catch (StockInsuffisantException e) {
            return recapAvecErreur(membre, modele, "erreurLignes",
                    msg("commande.erreur.stock", e.getLibelle(), e.getQuantiteDisponible()));
        } catch (PieceInactiveException e) {
            return recapAvecErreur(membre, modele, "erreurLignes",
                    msg("commande.erreur.piece-inactive", e.getLibelle()));
        } catch (VehiculeAChoisirException e) {
            return recapAvecErreur(membre, modele, "erreurLignes",
                    msg(e.getCleMessage(), e.getArguments()));
        } catch (AucunCreneauDansLaFenetreException e) {
            Locale langue = LocaleContextHolder.getLocale();
            return recapAvecErreur(membre, modele, "erreurCreneau", msg("commande.erreur.aucun-creneau",
                    e.getVehicule(), e.getAuPlusTard().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", langue))));
        } catch (PrixModifieException e) {
            // Le récapitulatif reprend les prix du catalogue et dit lesquels ont changé : le
            // membre valide de nouveau, au prix qu'il voit.
            return "redirect:/commande";
        } catch (CreneauChoisiRefuseException e) {
            String message = e.horsFenetre()
                    ? msg("commande.erreur.creneau-hors-fenetre", e.getVehicule(),
                            e.getAPartirDu().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy",
                                    LocaleContextHolder.getLocale())))
                    : msg("commande.erreur.creneau-pris", e.getVehicule());
            return recapAvecErreur(membre, modele, "erreurCreneau", message);
        } catch (PanierVideException e) {
            // Second envoi d'un double clic : le premier a vidé le panier en créant la
            // commande. Le membre est mené au paiement de cette commande, dont la
            // tentative ouverte est reprise : aucune seconde commande, aucun second paiement.
            var toutJusteConclue = service.commandeToutJusteConclue(membre.getUsername());
            if (toutJusteConclue.isPresent()) {
                return partirVersLePaiement(toutJusteConclue.get(), membre.getUsername(), redirection);
            }
            redirection.addFlashAttribute("erreur", msg("commande.erreur.panier-vide"));
            return "redirect:/panier";
        } catch (AdresseIncompleteException e) {
            modele.addAttribute("adresseIncomplete", true);
            return recapAvecErreur(membre, modele, "erreurAdresse", msg("commande.erreur.adresse"));
        } catch (CommandeEnAttenteException e) {
            // Rien n'est converti : le panier reste tel quel, avec le lien vers la commande qui
            // attend son paiement.
            modele.addAttribute("commandeEnAttente", e.getReference());
            modele.addAttribute("commandeEnAttenteNumero", e.getNumero());
            return recapAvecErreur(membre, modele, "erreurCommandeEnAttente", msg(e.isPrestataireInjoignable()
                    ? "commande.erreur.commande-en-attente.injoignable" : "commande.erreur.commande-en-attente",
                    e.getNumero()));
        }
    }

    /**
     * Départ vers la page de paiement du prestataire (F14). L'URL de redirection
     * vient de la passerelle : factice hors production, Mollie en production. Sans
     * page de paiement, le membre revient à sa commande avec ce que la relecture de
     * la tentative ouverte a constaté.
     *
     * <p>Un refus s'affiche sans le bouton de paiement. Le message vient de la relecture
     * chez le prestataire, le bouton de l'état local de la commande : affichés ensemble,
     * ils disaient au membre de ne pas payer à côté d'une invitation à payer.</p>
     */
    @PostMapping("/{reference}/payer")
    public String payer(@AuthenticationPrincipal UserDetails membre,
                        @PathVariable UUID reference,
                        RedirectAttributes redirection) {
        return partirVersLePaiement(reference, membre.getUsername(), redirection);
    }

    /**
     * Départ vers la page du prestataire, commun à la commande et à la reprise d'un
     * paiement depuis la page de la commande : mêmes gardes (tentative ouverte reprise,
     * tentative concurrente, délai dépassé), mêmes messages.
     */
    private String partirVersLePaiement(UUID reference, String email, RedirectAttributes redirection) {
        try {
            DepartPaiement depart = paiements.initierPaiement(reference, email);
            switch (depart.issue()) {
                case REDIRECTION -> {
                    return "redirect:" + depart.urlRedirection();
                }
                case DEJA_PAYEE -> redirection.addFlashAttribute("succes", msg("commande.retour.paye"));
                case EN_COURS -> refuser(redirection, msg("commande.paiement.en-cours"));
                case TENTATIVE_OUVERTE -> refuser(redirection, messageTentativeOuverte(depart));
                case TENTATIVE_CONCURRENTE -> refuser(redirection,
                        msg("commande.paiement.tentative-concurrente"));
                case DELAI_DEPASSE -> {
                    // La page de la commande porte déjà le message, à la place du bouton.
                }
            }
            return "redirect:/commande/" + reference + "/confirmation";
        } catch (PaiementImpossibleException e) {
            JOURNAL.info("Paiement de la commande {} sans redirection : elle n'attend plus de "
                    + "paiement.", reference);
            redirection.addFlashAttribute("erreur", msg("commande.erreur.paiement-impossible"));
            return "redirect:/commande/" + reference + "/confirmation";
        } catch (PrestataireIndisponibleException e) {
            // Le pire point de rupture d'un parcours d'achat est une page d'erreur au
            // moment de payer. La commande, elle, reste valide et payable : le membre
            // est ramené sur elle avec un message qui invite à réessayer, et non un 500.
            // Le message de l'exception n'est PAS affiché : il peut porter des détails
            // du prestataire.
            // Il est en revanche JOURNALISE, avec sa cause. Sans cela l'exploitant voit
            // un parcours qui échoue et n'a rien pour dire pourquoi : c'est ce qui s'est
            // produit en répétition avec un jeton mal collé, où seul l'écran parlait.
            // Un refus du prestataire (réponse 4xx) ne se règle pas en réessayant : clé ou
            // profil mal réglé, montant refusé. Le client est invité à écrire au garage, et
            // le journal le dit en erreur, puisque l'exploitant doit agir (AUD-120).
            if (e instanceof PrestataireRefusException) {
                JOURNAL.error("Prestataire de paiement : refus pour la commande {} : {}",
                        reference, e.getMessage(), e);
                redirection.addFlashAttribute("erreur", msg("commande.erreur.prestataire-refus"));
                return "redirect:/commande/" + reference + "/confirmation";
            }
            JOURNAL.warn("Prestataire de paiement indisponible pour la commande {} : {}",
                    reference, e.getMessage(), e);
            redirection.addFlashAttribute("erreur",
                    msg("commande.erreur.prestataire-indisponible"));
            return "redirect:/commande/" + reference + "/confirmation";
        }
    }

    /**
     * Retour du membre depuis la page du prestataire.
     *
     * <p><b>Rien n'est conclu de la seule visite de cette adresse.</b> Le prestataire
     * y renvoie le membre quelle que soit l'issue, abandon compris, et l'URL est
     * ouvrable par quiconque la connaît : le service relit le statut chez le
     * prestataire avant de répondre. Le message affiché découle de l'état constaté, pas
     * du fait d'être revenu.</p>
     *
     * <p>La session survit au détour : le prestataire ramène le navigateur par une
     * navigation GET de premier niveau, que le cookie {@code SameSite=Lax} accompagne.
     * Elle ne survivrait pas à un POST de retour : raison de plus pour que la
     * notification serveur à serveur reste le chemin nominal quand elle est
     * possible.</p>
     */
    @GetMapping("/{reference}/retour")
    public String retourDePaiement(@AuthenticationPrincipal UserDetails membre,
                                   @PathVariable UUID reference,
                                   HttpServletRequest requete,
                                   RedirectAttributes redirection) {
        String remplacee = commandeRemplacee(requete);
        SituationPaiement situation;
        try {
            situation = paiements.constaterRetour(reference, membre.getUsername());
        } catch (PrestataireIndisponibleException e) {
            // Le prestataire est injoignable à cet instant : on ne sait pas si le
            // paiement a abouti, et on se garde de trancher. La notification serveur à
            // serveur, ou une prochaine visite, constatera. Affirmer un échec ici
            // pousserait à payer une seconde fois un encaissement peut-être déjà passé.
            // Une trace est d'autant plus utile ici que rien d'autre ne signale ce cas :
            // l'écran reste volontairement muet sur la cause.
            JOURNAL.warn("Prestataire de paiement indisponible pour la commande {} : {}",
                    reference, e.getMessage(), e);
            redirection.addFlashAttribute("erreur", annonce(remplacee, msg("commande.retour.indisponible")));
            return "redirect:/commande/" + reference + "/confirmation";
        }
        // Paiement réussi d'une prestation : le membre est mené au choix de son créneau, la
        // suite logique, au lieu de la page de la commande.
        if (situation == SituationPaiement.PAYEE
                && rendezVous.creneauAChoisir(reference, membre.getUsername())) {
            // Le créneau choisi au récapitulatif n'est plus disponible au paiement reçu : la page
            // le dit, à l'endroit où le membre en choisit un autre, avec les mots de la
            // notification. La rétractation n'est proposée que si rien n'est entamé.
            if (rendezVous.creneauChoisiPerdu(reference, membre.getUsername())) {
                redirection.addFlashAttribute("erreur", annonce(remplacee, rendezVous
                        .retractationPossibleJusquAu(reference, membre.getUsername())
                        .map(dernierJour -> msg("commande.retour.paye.creneau-pris.retractation", dernierJour
                                .format(DateTimeFormatter.ofPattern("d MMMM yyyy", LocaleContextHolder.getLocale()))))
                        .orElseGet(() -> msg("commande.retour.paye.creneau-pris"))));
            } else {
                redirection.addFlashAttribute("succes", annonce(remplacee, msg("commande.retour.paye.creneau")));
            }
            return "redirect:/commandes/" + reference + "/rendez-vous";
        }
        if (situation == SituationPaiement.PAYEE
                && rendezVous.rendezVousReserveAuPaiement(reference, membre.getUsername())) {
            // Créneau choisi au récapitulatif, réservé au paiement : le membre voit son rendez-vous.
            redirection.addFlashAttribute("message", annonce(remplacee, msg("commande.retour.paye.rendez-vous")));
            return "redirect:/mes-rendez-vous";
        }
        switch (situation) {
            case PAYEE -> redirection.addFlashAttribute("succes", annonce(remplacee, msg("commande.retour.paye")));
            // Abandon sur la page du prestataire : la tentative reste ouverte, le membre
            // peut la reprendre.
            case A_PAYER -> redirection.addFlashAttribute("erreur", annonce(remplacee, msg("commande.retour.en-attente")));
            // Paiement en cours de traitement ou échoué : la page de confirmation le dit
            // elle-même. Un message de plus inviterait à reprendre un paiement en cours.
            // Échéance passée : la page porte le message, à la place du bouton.
            case EN_COURS, ECHOUE, DELAI_DEPASSE, CLOSE -> {
                if (remplacee != null) {
                    redirection.addFlashAttribute("succes", msg("commande.remplacee", remplacee));
                }
            }
        }
        return "redirect:/commande/" + reference + "/confirmation";
    }

    /** Le numéro de la commande que la nouvelle a annulée, lu une fois puis oublié. */
    private static String commandeRemplacee(HttpServletRequest requete) {
        var session = requete.getSession(false);
        if (session == null) {
            return null;
        }
        Object numero = session.getAttribute(COMMANDE_REMPLACEE);
        session.removeAttribute(COMMANDE_REMPLACEE);
        return numero instanceof String texte ? texte : null;
    }

    /**
     * Le message du retour, précédé de l'annulation de la commande que la nouvelle a remplacée :
     * un seul message, à l'endroit où le client revient.
     */
    private String annonce(String remplacee, String message) {
        return remplacee == null ? message : msg("commande.remplacee", remplacee) + " " + message;
    }

    @GetMapping("/{reference}/confirmation")
    public String confirmation(@AuthenticationPrincipal UserDetails membre,
                               @PathVariable UUID reference,
                               Model modele) {
        ConfirmationCommandeVue vue = service.confirmation(reference, membre.getUsername());
        modele.addAttribute("titre", msg(vue.annulee()
                ? "commande.confirmation.annulee.titre" : "commande.confirmation.titre"));
        modele.addAttribute("commande", vue);
        modele.addAttribute("retenuJusqua", rendezVous.creneauRetenuJusqua(reference, membre.getUsername())
                .map(heure -> heure.format(HEURE)).orElse(null));
        return "vente/commande-confirmee";
    }

    /** Réaffiche le récapitulatif avec le message sous la zone concernée. */
    private String recapAvecErreur(UserDetails membre, Model modele,
                                   String attribut, String message) {
        modele.addAttribute("titre", msg("commande.recap.titre"));
        PanierVue panier = paniers.panierDuMembre(membre.getUsername());
        modele.addAttribute("panier", panier);
        ajouterFenetre(membre, modele, panier);
        ajouterRendezVous(membre, modele);
        modele.addAttribute(attribut, message);
        ajouterVersionCgv(modele);
        return "vente/recapitulatif";
    }

    /**
     * Numéro des CGV en vigueur, affiché à côté de la case. Il est lu à la même source que
     * la version écrite dans la preuve par {@link CommandeService#passerCommande}.
     */
    private void ajouterVersionCgv(Model modele) {
        modele.addAttribute("versionCgv", versionsDocuments.versionCourante(TypeDocumentVersionne.CGV));
    }

    /**
     * Les deux bornes d'exécution d'un panier de prestations (CDE, art. VI.45, § 1er, 7°) :
     * l'une avec la demande d'exécution pendant le délai de rétractation, l'autre sans, la
     * case se cochant sur la même page. Le premier jour annoncé est celui de la liste des
     * jours, un jour qui a encore une heure libre, et la borne de la fenêtre à défaut.
     */
    private void ajouterFenetre(UserDetails membre, Model modele, PanierVue panier) {
        if (panier.contientService()) {
            FenetreExecution.Fenetre sansDemande = fenetres.siConclueAujourdhui(false);
            FenetreExecution.Fenetre avecDemande = fenetres.siConclueAujourdhui(true);
            modele.addAttribute("fenetreSansDemande", sansDemande);
            modele.addAttribute("premierJourSansDemande", service
                    .premierJourAuRecapitulatif(membre.getUsername(), false).orElse(sansDemande.aPartirDu()));
            modele.addAttribute("premierJourAvecDemande", service
                    .premierJourAuRecapitulatif(membre.getUsername(), true).orElse(avecDemande.aPartirDu()));
            modele.addAttribute("minutesDeRetenue", rendezVous.minutesDeRetenue());
        }
    }

    /**
     * Créneaux choisis au récapitulatif, un par véhicule : champs {@code creneau-<véhicule>}
     * dont la valeur est l'instant de début. Une valeur illisible est ignorée, le véhicule
     * prend alors sa date après le paiement : la commande la contrôle de toute façon.
     */
    private static java.util.Map<UUID, java.time.Instant> creneauxChoisis(java.util.Map<String, String> parametres) {
        java.util.Map<UUID, java.time.Instant> creneaux = new java.util.LinkedHashMap<>();
        parametres.forEach((nom, valeur) -> {
            if (nom.startsWith("creneau-") && valeur != null && !valeur.isBlank()) {
                try {
                    creneaux.put(UUID.fromString(nom.substring("creneau-".length())), java.time.Instant.parse(valeur));
                } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
                    // Valeur bricolée : ignorée, voir le Javadoc.
                }
            }
        });
        return creneaux;
    }

    /** Message du refus, et page rendue sans bouton de paiement pour cet affichage. */
    private static void refuser(RedirectAttributes redirection, String message) {
        redirection.addFlashAttribute("erreur", message);
        redirection.addFlashAttribute("paiementRefuse", true);
    }

    /**
     * Trois cas, que le membre ne traite pas de la même façon : il pourra relancer un
     * paiement à une heure dite, ou la commande sera annulée avant, ou le prestataire ne
     * dit pas quand la tentative se ferme. L'heure est celle du garage.
     */
    private String messageTentativeOuverte(DepartPaiement depart) {
        if (depart.ouverteJusquA() == null) {
            return msg("commande.paiement.tentative-ouverte.sans-heure");
        }
        String heure = HEURE.format(fuseau.heureLocale(depart.ouverteJusquA()));
        return msg(depart.fermeeAvantEcheance()
                ? "commande.paiement.tentative-ouverte"
                : "commande.paiement.tentative-ouverte.apres-echeance", heure);
    }

    private String msg(String cle, Object... arguments) {
        return messages.getMessage(cle, arguments, LocaleContextHolder.getLocale());
    }
}
