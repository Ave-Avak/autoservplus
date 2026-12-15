package be.autoservplus.reservation.web;

import be.autoservplus.reservation.web.dto.JoursReservablesVue;
import be.autoservplus.vente.service.RendezVousCommandeService;
import be.autoservplus.catalogue.domain.ChoixPiecesRefuseException;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.TransitionRefusee;
import be.autoservplus.reservation.domain.StatutRdv;
import be.autoservplus.reservation.service.AdresseRequisePourReserverException;
import be.autoservplus.reservation.service.AucunePrestationChoisieException;
import be.autoservplus.reservation.service.CreneauIndisponibleException;
import be.autoservplus.reservation.service.ExportAgendaService;
import be.autoservplus.reservation.service.LimiteDemandesEnAttenteException;
import be.autoservplus.reservation.service.PrestationIndisponibleException;
import be.autoservplus.reservation.service.RdvService;
import be.autoservplus.reservation.service.VehiculeService;
import be.autoservplus.reservation.service.dto.FichierAgenda;
import be.autoservplus.reservation.web.dto.ModificationRdvForm;
import be.autoservplus.reservation.web.dto.PrestationsChoisiesVue;
import be.autoservplus.reservation.web.dto.RdvForm;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Prise et suivi des rendez-vous par le membre (F16, F17).
 *
 * <p>Le formulaire est une page unique : véhicule, prestations, date, puis les heures
 * disponibles sont rechargees par HTMX à chaque changement de date ou de prestation.
 * L'identité du membre vient du contexte de sécurité.</p>
 */
@Controller
@RequestMapping("/mes-rendez-vous")
public class RdvController {

    private final RdvService rdvs;
    private final VehiculeService vehicules;
    private final ExportAgendaService agendas;
    private final MessageSource messages;
    private final RendezVousCommandeService commandesAPlanifier;

    public RdvController(RdvService rdvs, VehiculeService vehicules, ExportAgendaService agendas,
                         MessageSource messages, RendezVousCommandeService commandesAPlanifier) {
        this.commandesAPlanifier = commandesAPlanifier;
        this.rdvs = rdvs;
        this.vehicules = vehicules;
        this.agendas = agendas;
        this.messages = messages;
    }

    @GetMapping
    public String lister(@AuthenticationPrincipal UserDetails membre, Model modele) {
        var rendezVous = rdvs.rendezVousDuMembre(membre.getUsername());
        modele.addAttribute("aVenir", rendezVous.aVenir());
        modele.addAttribute("passes", rendezVous.passes());
        modele.addAttribute("aPlanifier", commandesAPlanifier.commandesAPlanifier(membre.getUsername()));
        return "reservation/rdv-liste";
    }

    /**
     * Réservation refusée faute d'adresse, gardée dans la session du membre le temps de son
     * détour par le profil : à son retour, la prestation, le véhicule et le créneau qu'il
     * avait choisis sont encore là.
     */
    private static final String RESERVATION_EN_ATTENTE = "reservationEnAttente";

    @GetMapping("/nouveau")
    public String afficherFormulaire(@AuthenticationPrincipal UserDetails membre,
                                     @RequestParam(required = false) UUID vehicule,
                                     @RequestParam(required = false) String prestation,
                                     @RequestParam(required = false)
                                     @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate jour,
                                     @RequestParam(required = false)
                                     @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime heure,
                                     HttpSession session,
                                     Model modele) {
        // Une adresse explicite (véhicule, prestation ou créneau choisis ailleurs) l'emporte
        // sur ce qui attendait : le membre a commencé autre chose.
        if (vehicule == null && prestation == null && jour == null
                && session.getAttribute(RESERVATION_EN_ATTENTE) instanceof RdvForm enAttente) {
            session.removeAttribute(RESERVATION_EN_ATTENTE);
            return retourFormulaire(membre, enAttente, modele);
        }
        RdvForm formulaire = new RdvForm();
        formulaire.setVehicule(vehicule);
        rdvs.prestationPreselectionnee(prestation)
                .ifPresent(reference -> formulaire.setPrestations(new ArrayList<>(List.of(reference))));
        formulaire.setDate(rdvs.premierJourReservable());
        // Heure choisie à l'accueil : cochée seulement, le membre la confirme en envoyant le
        // formulaire. Un jour qui n'est plus réservable est remplacé par le premier qui
        // l'est, et l'heure n'y correspond alors à aucune case.
        if (jour != null) {
            formulaire.setDate(jour);
            if (heure != null) {
                formulaire.setDebut(rdvs.valeurDuCreneau(jour, heure));
            }
        }
        return retourFormulaire(membre, formulaire, modele);
    }

    /**
     * Fragment HTMX : les jours réservables pour les prestations cochées. Le jour déjà
     * choisi reste coché s'il est encore réservable, sinon le premier l'est.
     */
    @GetMapping("/nouveau/jours")
    public String jours(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                        @RequestParam(required = false) List<UUID> prestations,
                        Model modele) {
        boolean aucune = prestations == null || prestations.isEmpty();
        JoursReservablesVue jours = JoursReservablesVue.de(rdvs.joursReservablesPour(prestations), date,
                LocaleContextHolder.getLocale());
        modele.addAttribute("aucunePrestation", aucune);
        modele.addAttribute("jours", jours);
        // Le résumé du choix et le nombre de cases cochées de chaque section, ce dernier posé
        // hors bande dans le bouton de la section : aucun script de plus que HTMX.
        modele.addAttribute("choisies", PrestationsChoisiesVue.de(rdvs.prestationsProposees(), prestations));
        // Les heures du jour coché partent avec la liste, posées hors bande dans #créneaux.
        modele.addAttribute("creneaux", aucune || jours.jourChoisi() == null ? List.of()
                : rdvs.creneauxPour(jours.jourChoisi(), prestations));
        return "reservation/fragments/jours-et-heures :: reservation";
    }

    /** Fragment HTMX : les heures disponibles pour une date et des prestations. */
    @GetMapping("/nouveau/creneaux")
    public String creneaux(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                           @RequestParam(required = false) List<UUID> prestations,
                           Model modele) {
        try {
            modele.addAttribute("creneaux", rdvs.creneauxPour(date, prestations));
        } catch (RefusTraduit refus) {
            modele.addAttribute("creneaux", List.of());
            modele.addAttribute("erreurCreneaux", traduire(refus, LocaleContextHolder.getLocale()));
        }
        modele.addAttribute("aucunePrestation", prestations == null || prestations.isEmpty());
        return "reservation/fragments/creneaux :: liste";
    }

    @PostMapping("/nouveau")
    public String reserver(@AuthenticationPrincipal UserDetails membre,
                           @Valid @ModelAttribute("formulaire") RdvForm formulaire,
                           BindingResult erreurs,
                           Model modele,
                           HttpSession session,
                           RedirectAttributes redirection) {

        exigerLesChoixDesPieces(formulaire, erreurs);
        if (erreurs.hasErrors()) {
            return retourFormulaire(membre, formulaire, modele);
        }

        Instant debut;
        try {
            debut = Instant.parse(formulaire.getDebut());
        } catch (DateTimeParseException e) {
            erreurs.rejectValue("debut", "rdv.formulaire.heure.liste", "Choisissez une heure dans la liste.");
            return retourFormulaire(membre, formulaire, modele);
        }

        try {
            var rdv = rdvs.reserver(membre.getUsername(), formulaire.getVehicule(),
                    formulaire.getPrestations(), formulaire.getChoixPieces(), debut, formulaire.getCommentaire());
            // Le statut, et non le réglage lu à part : une demande confirmée d'office
            // n'attend plus le garage, une demande en attente l'attend.
            String cle = rdv.getStatut() == StatutRdv.CONFIRME
                    ? "rdv.reservation.confirmee" : "rdv.reservation.en-attente";
            redirection.addFlashAttribute("message", messages.getMessage(cle,
                    new Object[]{rdv.getNumero()}, LocaleContextHolder.getLocale()));
            session.removeAttribute(RESERVATION_EN_ATTENTE);
            return "redirect:/mes-rendez-vous";
        } catch (AdresseRequisePourReserverException e) {
            // Ni erreur de champ ni erreur globale : l'avis d'adresse du haut du formulaire
            // devient le refus, seul message de la page, avec le lien vers le profil. Les
            // choix attendent le retour du membre.
            session.setAttribute(RESERVATION_EN_ATTENTE, formulaire);
            modele.addAttribute("adresseRefusee", true);
            return retourFormulaire(membre, formulaire, modele);
        } catch (LimiteDemandesEnAttenteException e) {
            // Erreur GLOBALE, et non sous « prestations » ou elle était ancree par
            // heritage du refactor réservation. Le plafond porte sur le COMPTE : le
            // membre a trop de demandes en attente, quelles que soient les
            // prestations choisies. L'ancrer sous un champ lui disait de corriger un
            // choix qui n'est pas en cause, et changer ce choix n'aurait rien changé.
            erreurs.reject(e.getCleMessage(), e.getArguments(), e.getMessage());
            return retourFormulaire(membre, formulaire, modele);
        } catch (ChoixPiecesRefuseException e) {
            // La prestation a changé entre l'affichage et l'envoi : l'erreur va sous son groupe.
            erreurs.rejectValue(champChoix(e.getPrestation()), e.getCleMessage(), e.getArguments(), e.getMessage());
            return retourFormulaire(membre, formulaire, modele);
        } catch (PrestationIndisponibleException | AucunePrestationChoisieException e) {
            // Ces deux-là visent bien le choix de prestations : l'erreur s'ancre sous
            // ce champ, où le membre peut agir.
            erreurs.rejectValue("prestations", e.getCleMessage(), e.getArguments(), e.getMessage());
            return retourFormulaire(membre, formulaire, modele);
        } catch (RefusTraduit e) {
            // Créneau indisponible (RM-08) et tout refus futur : sous le champ de l'heure.
            // Le routage se fait par type, et non par le code de règle, qui peut manquer.
            erreurs.rejectValue("debut", e.getCleMessage(), e.getArguments(), e.getMessage());
            return retourFormulaire(membre, formulaire, modele);
        }
    }

    /**
     * Un forfait coché qui propose un prix pose seule attend la réponse du membre : rien n'est
     * présélectionné, pour que le prix retenu soit celui qu'il a choisi. Chaque choix manquant
     * s'ancre sous son groupe de boutons, et le résumé en tête du formulaire les reprend.
     */
    private void exigerLesChoixDesPieces(RdvForm formulaire, BindingResult erreurs) {
        rdvs.prestationsAvecChoixDesPieces(formulaire.getPrestations()).forEach((reference, libelle) -> {
            if (formulaire.getChoixPieces().get(reference) == null) {
                erreurs.rejectValue(champChoix(reference), "choix-pieces.erreur.manquant",
                        new Object[]{libelle}, "Choisissez qui fournit les pièces.");
            }
        });
    }

    private static String champChoix(UUID prestation) {
        return "choixPieces[" + prestation + "]";
    }

    @GetMapping("/{reference}")
    public String detail(@AuthenticationPrincipal UserDetails membre,
                         @PathVariable UUID reference,
                         Model modele) {
        var rdv = rdvs.vueDuMembre(reference, membre.getUsername());
        modele.addAttribute("rdv", rdv);
        return "reservation/rdv-detail";
    }

    /**
     * Fichier iCalendar du rendez-vous, pour l'agenda personnel du membre (F38).
     *
     * <p>{@code Content-Disposition: attachment} et non {@code inline} : le fichier
     * n'a aucun sens affiché dans un navigateur, il doit être remis à l'application
     * de calendrier du système. L'appartenance et l'état CONFIRME sont vérifiés par
     * le service, qui répond {@code 404} dans les deux cas : jamais {@code 403},
     * conformément au patron des autres téléchargements du projet.</p>
     */
    @GetMapping(value = "/{reference}/agenda.ics", produces = "text/calendar;charset=UTF-8")
    public ResponseEntity<byte[]> agenda(@AuthenticationPrincipal UserDetails membre,
                                         @PathVariable UUID reference,
                                         Locale langue) {
        FichierAgenda fichier = agendas.pourLeMembre(reference, membre.getUsername(), langue);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fichier.nomFichier()).build().toString())
                .body(fichier.octets());
    }

    @PostMapping("/{reference}/annuler")
    public String annuler(@AuthenticationPrincipal UserDetails membre,
                          @PathVariable UUID reference,
                          RedirectAttributes redirection) {
        try {
            var rdv = rdvs.annuler(reference, membre.getUsername());
            redirection.addFlashAttribute("message", messages.getMessage("rdv.annulation.confirmee",
                    new Object[]{rdv.getNumero()}, LocaleContextHolder.getLocale()));
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", traduire(refus, LocaleContextHolder.getLocale()));
        } catch (TransitionRefusee refus) {
            redirection.addFlashAttribute("erreur",
                    messages.getMessage(refus.getCleMessage(), null, LocaleContextHolder.getLocale()));
        }
        return "redirect:/mes-rendez-vous/" + reference;
    }

    // --- déplacement -----------------------------------------------------------------

    /**
     * Écran de déplacement. Un rendez-vous qui ne se déplace plus en ligne (délai
     * dépassé, rendez-vous terminé) renvoie au détail avec le motif, sans page d'erreur.
     */
    @GetMapping("/{reference}/modifier")
    public String afficherModification(@AuthenticationPrincipal UserDetails membre,
                                       @PathVariable UUID reference,
                                       @ModelAttribute("formulaire") ModificationRdvForm formulaire,
                                       Model modele, Locale langue,
                                       RedirectAttributes redirection) {
        return retourModificationOuDetail(membre, reference, formulaire, modele, langue, redirection);
    }

    /** Fragment HTMX : les heures où déplacer le rendez-vous, un jour donné. */
    @GetMapping("/{reference}/modifier/creneaux")
    public String creneauxModification(@AuthenticationPrincipal UserDetails membre,
                                       @PathVariable UUID reference,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                       Model modele) {
        modele.addAttribute("creneaux", rdvs.creneauxPourModifier(reference, membre.getUsername(), date));
        modele.addAttribute("aucunePrestation", false);
        return "reservation/fragments/creneaux :: liste";
    }

    @PostMapping("/{reference}/modifier")
    public String modifier(@AuthenticationPrincipal UserDetails membre,
                           @PathVariable UUID reference,
                           @ModelAttribute("formulaire") ModificationRdvForm formulaire,
                           Model modele, Locale langue,
                           RedirectAttributes redirection) {
        Instant debut;
        try {
            debut = Instant.parse(formulaire.getDebut() == null ? "" : formulaire.getDebut());
        } catch (DateTimeParseException e) {
            modele.addAttribute("erreurHeure", messages.getMessage("rdv.modification.heure-requise", null, langue));
            return retourModificationOuDetail(membre, reference, formulaire, modele, langue, redirection);
        }
        try {
            long version = formulaire.getVersion() == null ? -1 : formulaire.getVersion();
            var rdv = rdvs.modifier(reference, membre.getUsername(), debut, version);
            String cle = rdv.getStatut() == StatutRdv.CONFIRME
                    ? "rdv.modification.confirmee" : "rdv.modification.en-attente";
            redirection.addFlashAttribute("message", messages.getMessage(cle, new Object[]{rdv.getNumero()}, langue));
            return "redirect:/mes-rendez-vous/" + reference;
        } catch (CreneauIndisponibleException e) {
            // Avant le cas général : un créneau pris se corrige sur le même écran.
            modele.addAttribute("erreurHeure",
                    messages.getMessage("rdv.modification.creneau-indisponible", null, langue));
            return retourModificationOuDetail(membre, reference, formulaire, modele, langue, redirection);
        } catch (RefusTraduit refus) {
            // Page périmée ou délai dépassé : le détail montre l'état réel du rendez-vous.
            redirection.addFlashAttribute("erreur", traduire(refus, langue));
            return "redirect:/mes-rendez-vous/" + reference;
        }
    }

    /**
     * Rend l'écran de déplacement, ou renvoie au détail avec le motif quand le
     * rendez-vous ne se déplace plus en ligne (délai dépassé, rendez-vous terminé).
     */
    private String retourModificationOuDetail(UserDetails membre, UUID reference, ModificationRdvForm formulaire,
                                              Model modele, Locale langue, RedirectAttributes redirection) {
        try {
            var vue = rdvs.vueModification(reference, membre.getUsername());
            if (formulaire.getDate() == null) {
                formulaire.setDate(rdvs.premierJourReservable());
            }
            modele.addAttribute("vue", vue);
            modele.addAttribute("formulaire", formulaire);
            modele.addAttribute("dateMin", rdvs.premierJourReservable());
            modele.addAttribute("dateMax", rdvs.dernierJourReservable());
            modele.addAttribute("creneaux",
                    rdvs.creneauxPourModifier(reference, membre.getUsername(), formulaire.getDate()));
            modele.addAttribute("aucunePrestation", false);
            return "reservation/rdv-modifier";
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", traduire(refus, langue));
            return "redirect:/mes-rendez-vous/" + reference;
        }
    }

    /**
     * Le refus porte sa clé et ses valeurs. Un message sans valeur n'est pas passé par
     * MessageFormat, qui avalerait ses apostrophes simples.
     */
    private String traduire(RefusTraduit refus, Locale langue) {
        return messages.getMessage(refus.getCleMessage(), refus.getArguments(), langue);
    }

    private String retourFormulaire(UserDetails membre, RdvForm formulaire, Model modele) {
        modele.addAttribute("formulaire", formulaire);
        modele.addAttribute("vehicules", vehicules.vuesDuMembre(membre.getUsername()));
        var offre = rdvs.prestationsProposees();
        modele.addAttribute("prestationsParCategorie", offre);
        modele.addAttribute("choisies", PrestationsChoisiesVue.de(offre, formulaire.getPrestations()));
        modele.addAttribute("dateMin", rdvs.premierJourReservable());
        modele.addAttribute("dateMax", rdvs.dernierJourReservable());
        modele.addAttribute("conditions", rdvs.conditions());
        modele.addAttribute("adresseACompleter", rdvs.adresseACompleter(membre.getUsername()));
        boolean aucune = formulaire.getPrestations() == null || formulaire.getPrestations().isEmpty();
        modele.addAttribute("aucunePrestation", aucune);
        // Jours réservables pour ces prestations : le jour du formulaire reste s'il l'est,
        // sinon le premier jour réservable le remplace, et ses heures s'affichent.
        JoursReservablesVue jours = JoursReservablesVue.de(rdvs.joursReservablesPour(formulaire.getPrestations()),
                formulaire.getDate(), LocaleContextHolder.getLocale());
        if (jours.jourChoisi() != null) {
            formulaire.setDate(jours.jourChoisi());
        }
        modele.addAttribute("jours", jours);
        modele.addAttribute("creneaux", aucune ? List.of() : rdvs.creneauxPour(formulaire.getDate(), formulaire.getPrestations()));
        return "reservation/rdv-formulaire";
    }
}