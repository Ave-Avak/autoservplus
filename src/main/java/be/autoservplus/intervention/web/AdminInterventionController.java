package be.autoservplus.intervention.web;

import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.catalogue.domain.ChoixPiecesRefuseException;
import be.autoservplus.common.exception.ConflitConcurrenceException;
import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.common.exception.TransitionRefusee;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.common.web.PagesBackOffice;
import be.autoservplus.common.web.PaginationVue;
import be.autoservplus.facturation.domain.MoyenEncaissement;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.domain.MoyenDeReponse;
import be.autoservplus.intervention.domain.PieceIncluseRefuseeException;
import be.autoservplus.intervention.domain.QuantiteLigneRefuseeException;
import be.autoservplus.intervention.domain.StatutIntervention;
import be.autoservplus.intervention.service.ClotureRefuseeException;
import be.autoservplus.intervention.service.InterventionService;
import be.autoservplus.intervention.service.ReleveDeCloture;
import be.autoservplus.intervention.service.dto.ClotureIntervention;
import be.autoservplus.intervention.web.dto.InterventionVueAdmin;
import be.autoservplus.messagerie.service.AdminMessagerieService;
import be.autoservplus.messagerie.web.dto.FormulaireFil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Écrans d'administration des interventions sous /admin/interventions.
 *
 * <p>La protection d'URL {@code /admin/**} filtre le rôle ADMINISTRATEUR.
 * {@link InterventionService} redoublé par {@code @PreAuthorize} en défense
 * en profondeur. Pattern PRG + flash, catch des exceptions du service, comme
 * {@code AdminRdvController}.</p>
 */
@Controller
@RequestMapping("/admin/interventions")
public class AdminInterventionController {

    private final InterventionService service;
    private final MessageSource messages;
    private final PagesBackOffice pages;
    private final AdminMessagerieService echanges;

    public AdminInterventionController(InterventionService service, MessageSource messages,
                                       PagesBackOffice pages,
                                       AdminMessagerieService echanges) {
        this.echanges = echanges;
        this.service = service;
        this.messages = messages;
        this.pages = pages;
    }

    @GetMapping
    public String liste(@RequestParam(required = false) StatutIntervention statut,
                        @RequestParam(defaultValue = "1") int page,
                        HttpServletRequest requete, Model modele) {
        Page<InterventionVueAdmin> resultats = service.interventions(statut, pages.demande(page));
        modele.addAttribute("interventions", resultats.getContent());
        modele.addAttribute("pagination", PaginationVue.de(resultats, requete));
        modele.addAttribute("statut", statut);
        modele.addAttribute("statuts", StatutIntervention.values());
        return "admin/interventions";
    }

    /** Une intervention inconnue répond 404 par la page d'erreur commune, et non par un renvoi à la liste. */
    @GetMapping("/{reference}")
    public String detail(@PathVariable UUID reference, Model modele) {
        InterventionVueAdmin vue = service.vueAdmin(reference);
        modele.addAttribute("intervention", vue);
        modele.addAttribute("prestations", service.prestationsActives());
        modele.addAttribute("pieces", service.piecesAjoutables());
        modele.addAttribute("facture", service.factureAtelier(reference).orElse(null));
        // Avertissement à la réception, avant que la clôture ne refuse (Q-H-42).
        modele.addAttribute("compteSansAdresse", service.compteSansAdresse(reference).orElse(null));
        if (vue.peutTerminer()) {
            modele.addAttribute("cloture", service.preparationDeCloture(reference));
        }
        modele.addAttribute("releve", service.releveDuDossier(reference).orElse(null));
        modele.addAttribute("partPayeeEnLigne", service.partPayeeEnLigne(reference).orElse(null));
        modele.addAttribute("documentDeCloture", service.documentDeClotureDisponible(reference));
        modele.addAttribute("delaiExecution", service.delaiExecution(reference).orElse(null));
        modele.addAttribute("confirmationDemarrage", service.confirmationDemarrageRequise(reference));
        modele.addAttribute("filDuDossier", echanges.filDuDossier(reference).orElse(null));
        modele.addAttribute("sujetDuFil", message("admin.intervention.echange.sujet", vue.numero(), vue.vehicule()));
        return "admin/intervention-detail";
    }

    /**
     * Le garage écrit au client depuis le dossier : le fil du dossier, ou de son rendez-vous,
     * reçoit le message, sinon un fil s'ouvre. Le client est prévenu par une notification qui
     * mène au fil.
     */
    @PostMapping("/{reference}/message")
    public String ecrireAuClient(@AuthenticationPrincipal UserDetails admin,
                                 @PathVariable UUID reference,
                                 @RequestParam(required = false) String sujet,
                                 @RequestParam(required = false) String corps,
                                 RedirectAttributes redirection) {
        if (corps == null || corps.isBlank()
                || corps.length() > FormulaireFil.LONGUEUR_MAXIMALE_CORPS) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.echange.corps"));
            return "redirect:/admin/interventions/" + reference;
        }
        String titre = sujet == null || sujet.isBlank() ? message("admin.intervention.echange.titre") : sujet;
        UUID fil = echanges.ecrireDepuisLeDossier(admin.getUsername(), reference, titre, corps);
        redirection.addFlashAttribute("message", message("admin.intervention.echange.envoye"));
        return "redirect:/admin/messages/" + fil;
    }

    // --- transitions ----------------------------------------------------------------

    @PostMapping("/{reference}/demarrer")
    public String demarrer(@AuthenticationPrincipal UserDetails admin,
                           @PathVariable UUID reference,
                           @RequestParam(defaultValue = "false") boolean confirmeAvantFinDuDelai,
                           RedirectAttributes redirection) {
        return appliquerTransition(reference, redirection,
                () -> service.demarrer(reference, confirmeAvantFinDuDelai), "admin.intervention.message.demarree");
    }

    @PostMapping("/{reference}/suspendre")
    public String suspendre(@AuthenticationPrincipal UserDetails admin,
                            @PathVariable UUID reference,
                            RedirectAttributes redirection) {
        return appliquerTransition(reference, redirection,
                () -> service.suspendre(reference), "admin.intervention.message.suspendue");
    }

    @PostMapping("/{reference}/reprendre")
    public String reprendre(@AuthenticationPrincipal UserDetails admin,
                            @PathVariable UUID reference,
                            RedirectAttributes redirection) {
        return appliquerTransition(reference, redirection,
                () -> service.reprendre(reference), "admin.intervention.message.reprise");
    }

    /**
     * Réponse du client sur des travaux ajoutés, donnée par téléphone ou au comptoir et
     * enregistrée par le garage (RM-15). Les deux champs se vérifient ici : une saisie
     * incomplète revient au dossier avec sa phrase, sans rien changer.
     */
    @PostMapping("/{reference}/reponse-du-client")
    public String enregistrerReponseDuClient(@PathVariable UUID reference,
                                             @RequestParam(required = false) String reponse,
                                             @RequestParam(required = false) String moyen,
                                             RedirectAttributes redirection) {
        MoyenDeReponse moyenLu = Arrays.stream(MoyenDeReponse.values())
                .filter(m -> m.name().equals(moyen)).findFirst().orElse(null);
        if (moyenLu == null || !("ACCORD".equals(reponse) || "REFUS".equals(reponse))) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.reponse.incomplete"));
            return "redirect:/admin/interventions/" + reference;
        }
        boolean accord = "ACCORD".equals(reponse);
        return appliquer(reference, redirection, () -> message(
                accord ? "admin.intervention.message.accord-enregistre" : "admin.intervention.message.refus-enregistre",
                service.enregistrerReponseDuClient(reference, accord, moyenLu).getNumero(),
                message("admin.intervention.reponse.moyen-phrase." + moyenLu.name())));
    }

    /**
     * Clôture, avec le relevé du véhicule. Le kilométrage arrive en texte et non en nombre :
     * une saisie qui n'en est pas un doit revenir au formulaire avec sa phrase, pas finir en
     * erreur de conversion.
     */
    @PostMapping("/{reference}/terminer")
    public String terminer(@AuthenticationPrincipal UserDetails admin,
                           @PathVariable UUID reference,
                           @RequestParam(required = false) String kilometrage,
                           @RequestParam(required = false) String numeroChassis,
                           @RequestParam(defaultValue = "false") boolean confirmeReleveInferieur,
                           @RequestParam(defaultValue = "false") boolean confirmeChassisRemplace,
                           RedirectAttributes redirection) {
        try {
            ReleveDeCloture releve = ReleveDeCloture.saisi(kilometrage, numeroChassis, confirmeReleveInferieur,
                    confirmeChassisRemplace);
            return appliquer(reference, redirection,
                    () -> confirmationDeCloture(service.terminer(reference, releve)));
        } catch (ClotureRefuseeException refus) {
            if (refus.attendUneConfirmation()) {
                // Le relevé précédent et sa date, rédigés pour l'écran : le garage relit le
                // compteur, puis coche la confirmation que le formulaire lui montre alors.
                Locale langue = LocaleContextHolder.getLocale();
                redirection.addFlashAttribute("erreur", message(refus.getCleMessage(),
                        NumberFormat.getIntegerInstance(langue).format(refus.getDernierKilometrage()),
                        refus.getDernierReleveLe().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))));
                redirection.addFlashAttribute("releveAConfirmer", true);
            } else if (refus.chassisAConfirmer()) {
                // Les deux numéros, pour que le garage relise la plaque du constructeur avant de
                // cocher le remplacement que le formulaire lui montre alors.
                redirection.addFlashAttribute("erreur", message(refus.getCleMessage(),
                        refus.getChassisConnu(), refus.getChassisSaisi()));
                redirection.addFlashAttribute("chassisAConfirmer", refus.getChassisConnu());
            } else {
                redirection.addFlashAttribute("erreur", message(refus.getCleMessage()));
            }
            // Le lien mène à la modification du compte, qui revient ici par la référence (Q-H-42).
            redirection.addFlashAttribute("compteACompleter", refus.getCompteACompleter());
            // La saisie revient dans le formulaire : le garage corrige un champ, pas les deux.
            redirection.addFlashAttribute("kilometrageSaisi", kilometrage);
            redirection.addFlashAttribute("chassisSaisi", numeroChassis);
            return "redirect:/admin/interventions/" + reference;
        }
    }

    private String confirmationDeCloture(ClotureIntervention cloture) {
        StringBuilder confirmation = new StringBuilder(message("admin.intervention.message.terminee", cloture.numero()));
        if (cloture.numeroFacture() != null) {
            confirmation.append(' ').append(message("admin.intervention.message.facture-emise", cloture.numeroFacture()));
        } else {
            confirmation.append(' ').append(message(cloture.neeDUneCommande()
                    ? "admin.intervention.message.sans-facture-complementaire"
                    : "admin.intervention.message.sans-facture"));
        }
        if (!cloture.piecesRameneesAZero().isEmpty()) {
            // Le garage ne lit pas le journal : la confirmation dit quel stock vérifier (Q-H-31).
            confirmation.append(' ').append(message("admin.intervention.message.stock-ramene",
                    String.join(", ", cloture.piecesRameneesAZero())));
        }
        return confirmation.toString();
    }

    /**
     * Note de crédit totale de la facture d'atelier (Q-H-14, Q-H-50). La précision saisie
     * revient dans le formulaire quand elle est refusée.
     */
    @PostMapping("/{reference}/facture/annulation")
    public String annulerFacture(@AuthenticationPrincipal UserDetails admin,
                                 @PathVariable UUID reference,
                                 @RequestParam(required = false) String precision,
                                 RedirectAttributes redirection) {
        try {
            String avoir = service.annulerFactureAtelier(reference, precision);
            redirection.addFlashAttribute("message", message("admin.intervention.message.facture-annulee", avoir));
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", message(refus.getCleMessage()));
            redirection.addFlashAttribute("precisionSaisie", precision);
        }
        return "redirect:/admin/interventions/" + reference;
    }

    /** Règlement au comptoir de la facture d'atelier (RM-20 révisée, Q-H-43 à Q-H-45). */
    @PostMapping("/{reference}/facture/encaissement")
    public String encaisserFacture(@AuthenticationPrincipal UserDetails admin,
                                   @PathVariable UUID reference,
                                   @RequestParam(required = false) MoyenEncaissement moyen,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                                   LocalDate date,
                                   RedirectAttributes redirection) {
        if (moyen == null || date == null) {
            redirection.addFlashAttribute("erreur", message("encaissement.erreur.champs"));
            return "redirect:/admin/interventions/" + reference;
        }
        try {
            String facture = service.encaisserFactureAtelier(reference, moyen, date);
            redirection.addFlashAttribute("message", message("admin.intervention.message.encaissement", facture));
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", message(refus.getCleMessage(), refus.getArguments()));
        }
        return "redirect:/admin/interventions/" + reference;
    }

    /** Annulation du règlement, motif obligatoire, rendu au formulaire quand il est refusé. */
    @PostMapping("/{reference}/facture/encaissement/annulation")
    public String annulerEncaissement(@AuthenticationPrincipal UserDetails admin,
                                      @PathVariable UUID reference,
                                      @RequestParam(required = false) String motif,
                                      RedirectAttributes redirection) {
        try {
            String facture = service.annulerEncaissement(reference, motif);
            redirection.addFlashAttribute("message", message("admin.intervention.message.encaissement-annule", facture));
        } catch (RefusTraduit refus) {
            redirection.addFlashAttribute("erreur", message(refus.getCleMessage(), refus.getArguments()));
            redirection.addFlashAttribute("motifSaisi", motif);
        }
        return "redirect:/admin/interventions/" + reference;
    }

    @PostMapping("/{reference}/annuler")
    public String annuler(@AuthenticationPrincipal UserDetails admin,
                          @PathVariable UUID reference,
                          RedirectAttributes redirection) {
        return appliquerTransition(reference, redirection,
                () -> service.annuler(reference), "admin.intervention.message.annulee");
    }

    // --- commentaire et lignes ------------------------------------------------------

    @PostMapping("/{reference}/commentaire")
    public String modifierCommentaire(@AuthenticationPrincipal UserDetails admin,
                                      @PathVariable UUID reference,
                                      @RequestParam(required = false) String commentaire,
                                      RedirectAttributes redirection) {
        try {
            service.modifierCommentaireAdmin(reference, commentaire);
            redirection.addFlashAttribute("message", message("admin.intervention.message.commentaire"));
        } catch (ConflitConcurrenceException e) {
            redirection.addFlashAttribute("erreur", message("erreur.409.message"));
        } catch (IllegalStateException e) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.etat"));
        }
        return "redirect:/admin/interventions/" + reference;
    }

    /** Note interne de l'atelier (A16), modifiable dans tous les statuts. */
    @PostMapping("/{reference}/note-interne")
    public String modifierNoteInterne(@PathVariable UUID reference,
                                      @RequestParam(required = false) String noteInterne,
                                      RedirectAttributes redirection) {
        try {
            service.modifierNoteInterne(reference, noteInterne);
            redirection.addFlashAttribute("message", message("admin.intervention.note.enregistree"));
        } catch (IllegalArgumentException e) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.note.trop-longue",
                    Intervention.LONGUEUR_NOTE_INTERNE));
        } catch (ConflitConcurrenceException e) {
            redirection.addFlashAttribute("erreur", message("erreur.409.message"));
        }
        return "redirect:/admin/interventions/" + reference;
    }

    @PostMapping("/{reference}/lignes")
    public String ajouterLigne(@AuthenticationPrincipal UserDetails admin,
                               @PathVariable UUID reference,
                               @RequestParam UUID prestation,
                               @RequestParam BigDecimal quantite,
                               @RequestParam(required = false) ChoixPieces choix,
                               RedirectAttributes redirection) {
        try {
            service.ajouterLigneMainOeuvre(reference, prestation, quantite, choix);
            redirection.addFlashAttribute("message", message("admin.intervention.message.ligne-ajoutee"));
        } catch (RessourceIntrouvableException e) {
            // La prestation choisie dans la liste a disparu du catalogue entre-temps.
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.prestation"));
        } catch (QuantiteLigneRefuseeException e) {
            // Décimale pour un forfait, nulle, ou trop précise pour des heures (Q-H-37).
            redirection.addFlashAttribute("erreur", message(e.getCleMessage()));
        } catch (ChoixPiecesRefuseException e) {
            // Choix des pièces absent sur un forfait qui propose la pose seule : le formulaire
            // présélectionne les pièces fournies, seul un envoi sans le champ arrive ici.
            redirection.addFlashAttribute("erreur", message(e.getCleMessage(), e.getArguments()));
        } catch (ConflitConcurrenceException e) {
            redirection.addFlashAttribute("erreur", message("erreur.409.message"));
        } catch (IllegalArgumentException e) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.quantite"));
        } catch (IllegalStateException e) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.etat"));
        }
        return "redirect:/admin/interventions/" + reference;
    }

    /** Pièce posée en cours d'intervention (RM-14). Admise sans stock : la ligne dira « à commander ». */
    @PostMapping("/{reference}/lignes/piece")
    public String ajouterPiece(@AuthenticationPrincipal UserDetails admin,
                               @PathVariable UUID reference,
                               @RequestParam UUID piece,
                               @RequestParam int quantite,
                               RedirectAttributes redirection) {
        try {
            service.ajouterLignePiece(reference, piece, quantite);
            redirection.addFlashAttribute("message", message("admin.intervention.message.ligne-ajoutee"));
        } catch (RessourceIntrouvableException e) {
            // La pièce choisie a été retirée de la vente entre l'affichage et l'envoi.
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.piece"));
        } catch (QuantiteLigneRefuseeException e) {
            redirection.addFlashAttribute("erreur", message(e.getCleMessage()));
        } catch (ConflitConcurrenceException e) {
            redirection.addFlashAttribute("erreur", message("erreur.409.message"));
        } catch (IllegalArgumentException e) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.quantite"));
        } catch (IllegalStateException e) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.etat"));
        }
        return "redirect:/admin/interventions/" + reference;
    }

    @PostMapping("/{reference}/lignes/{ligneId}/supprimer")
    public String supprimerLigne(@AuthenticationPrincipal UserDetails admin,
                                 @PathVariable UUID reference,
                                 @PathVariable Long ligneId,
                                 RedirectAttributes redirection) {
        try {
            boolean repris = service.retirerLigne(reference, ligneId);
            redirection.addFlashAttribute("message", message(repris
                    ? "admin.intervention.message.supplement-retire" : "admin.intervention.message.ligne-retiree"));
        } catch (ConflitConcurrenceException e) {
            redirection.addFlashAttribute("erreur", message("erreur.409.message"));
        } catch (TransitionRefusee e) {
            // Ligne payée en ligne : le refus porte sa propre phrase.
            redirection.addFlashAttribute("erreur", message(e.getCleMessage()));
        } catch (IllegalStateException e) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.etat"));
        }
        return "redirect:/admin/interventions/" + reference;
    }

    /** Ajoute une pièce incluse à une ligne de forfait, ou change sa quantité (V77). */
    @PostMapping("/{reference}/lignes/{ligneId}/pieces-incluses")
    public String fixerPieceIncluse(@PathVariable UUID reference,
                                    @PathVariable Long ligneId,
                                    @RequestParam UUID piece,
                                    @RequestParam int quantite,
                                    RedirectAttributes redirection) {
        return modifierPiecesIncluses(reference, ligneId, redirection,
                () -> service.fixerPieceIncluse(reference, ligneId, piece, quantite));
    }

    @PostMapping("/{reference}/lignes/{ligneId}/pieces-incluses/{piece}/retirer")
    public String retirerPieceIncluse(@PathVariable UUID reference,
                                      @PathVariable Long ligneId,
                                      @PathVariable UUID piece,
                                      RedirectAttributes redirection) {
        return modifierPiecesIncluses(reference, ligneId, redirection,
                () -> service.retirerPieceIncluse(reference, ligneId, piece));
    }

    /** Retour sur la ligne modifiée, dont la liste des pièces incluses porte l'ancre. */
    private String modifierPiecesIncluses(UUID reference, Long ligneId, RedirectAttributes redirection,
                                          Runnable action) {
        try {
            action.run();
            redirection.addFlashAttribute("message", message("admin.intervention.incluses.message"));
        } catch (RessourceIntrouvableException e) {
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.piece"));
        } catch (PieceIncluseRefuseeException e) {
            redirection.addFlashAttribute("erreur", message(e.getCleMessage()));
        } catch (ConflitConcurrenceException e) {
            redirection.addFlashAttribute("erreur", message("erreur.409.message"));
        }
        return "redirect:/admin/interventions/" + reference + "#incluses-" + ligneId;
    }

    // --- helpers privées ------------------------------------------------------------

    private String appliquerTransition(UUID reference, RedirectAttributes redirection,
                                       Supplier<Intervention> action, String cleSucces) {
        return appliquer(reference, redirection, () -> message(cleSucces, action.get().getNumero()));
    }

    /** @param action exécute la transition et rend la confirmation à afficher */
    private String appliquer(UUID reference, RedirectAttributes redirection, Supplier<String> action) {
        try {
            redirection.addFlashAttribute("message", action.get());
        } catch (ConflitConcurrenceException e) {
            redirection.addFlashAttribute("erreur", message("erreur.409.message"));
        } catch (TransitionRefusee e) {
            // Refus qui porte sa propre phrase d'écran, comme le démarrage avant la fin du
            // délai de rétractation : plus précis que le message générique de l'état.
            redirection.addFlashAttribute("erreur", message(e.getCleMessage()));
        } catch (IllegalStateException e) {
            // Machine à états du domaine : la phrase française reste aux journaux.
            redirection.addFlashAttribute("erreur", message("admin.intervention.erreur.etat"));
        }
        return "redirect:/admin/interventions/" + reference;
    }

    private String message(String cle, Object... arguments) {
        return messages.getMessage(cle, arguments, LocaleContextHolder.getLocale());
    }
}
