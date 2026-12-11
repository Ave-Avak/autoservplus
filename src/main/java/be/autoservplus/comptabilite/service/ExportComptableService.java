package be.autoservplus.comptabilite.service;

import be.autoservplus.comptabilite.repository.ExportComptableRepository;
import be.autoservplus.facturation.domain.Avoir;
import be.autoservplus.facturation.domain.Encaissement;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.service.FactureService;
import be.autoservplus.facturation.service.VentilationTva;
import be.autoservplus.facturation.service.VentilationTva.TrancheTva;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import org.springframework.context.MessageSource;
import be.autoservplus.config.IdentiteGarage;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Export comptable au format CSV (BL-3).
 *
 * <p><b>Complète l'export RGPD, ne le remplace pas.</b> Celui de F22 sert un droit de
 * la personne : il est déclenché par le membre, ne contient que ses propres données,
 * et sort en JSON structuré pour la portabilité (art. 20). Celui-ci sert le garage :
 * il est déclenché par l'administrateur, porte toutes les pièces d'une période, et
 * sort en CSV parce que le destinataire est un tableur comptable. Même mot, deux
 * finalités, deux bases légales, d'où deux dispositifs.</p>
 *
 * <p>{@code @PreAuthorize} de classe en défense en profondeur : la protection d'URL
 * {@code /admin/**} filtre déjà le rôle, le service refuse en second. Ces fichiers
 * contiennent le nom et le chiffre d'affaires de tous les clients.</p>
 *
 * <p>Bornes de période converties dans le fuseau de l'atelier, et {@code jusqua} rendu
 * <b>inclusif</b> : un comptable qui demande « du 1er au 31 » attend le 31 compris.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMINISTRATEUR')")
public class ExportComptableService {

    private static final DateTimeFormatter JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final ExportComptableRepository pieces;
    private final ParametreAtelierRepository parametres;
    private final MessageSource messages;
    private final IdentiteGarage identite;
    private final FactureService factures;

    public ExportComptableService(ExportComptableRepository pieces,
                                  ParametreAtelierRepository parametres,
                                  MessageSource messages,
                                  IdentiteGarage identite,
                                  FactureService factures) {
        this.factures = factures;
        this.pieces = pieces;
        this.parametres = parametres;
        this.messages = messages;
        this.identite = identite;
    }

    /**
     * Journal des factures émises sur la période, une ligne par facture et par taux de TVA :
     * la base, la TVA et le total de ce taux. Une facture à 6 et à 21 % occupe deux lignes
     * sous le même numéro, et leur somme est le total du document. Une seule ligne par
     * facture laissait la colonne du taux vide dès que la facture en mêlait deux, et le
     * comptable n'avait aucune base par taux pour sa déclaration.
     *
     * <p>Les deux dernières colonnes donnent le règlement au comptoir d'une facture
     * d'atelier (V75), vides pour une facture non réglée, dont le règlement est annulé, ou
     * payée en ligne : elles servent au rapprochement de la caisse. Elles se répètent sur
     * chaque ligne de la facture, le règlement étant celui du document.</p>
     */
    public String facturesEnCsv(LocalDate depuis, LocalDate jusqua) {
        ZoneId zone = zone();
        RedacteurCsv csv = new RedacteurCsv(
                entete("numero"), entete("date"), entete("client"), entete("commande"),
                entete("intervention"), entete("htva"), entete("tva"), entete("tvac"), entete("taux"),
                entete("reglement"), entete("moyen"));

        Instant debut = borneBasse(depuis, zone);
        Instant fin = borneHaute(jusqua, zone);
        Map<Long, Encaissement> reglements = pieces.reglementsDesFactures(debut, fin).stream()
                .collect(Collectors.toMap(e -> e.getFacture().getId(), e -> e));
        for (Facture f : pieces.facturesEmises(debut, fin)) {
            for (TrancheTva tranche : tranches(f)) {
                csv.ligne(
                        f.getNumero(),
                        jour(f.getDateEmission(), zone),
                        nom(f.getMembre()),
                        f.getCommande() == null ? null : f.getCommande().getNumero(),
                        // Q-H-47 : colonne distincte, une facture d'atelier n'a pas de commande.
                        f.getIntervention() == null ? null : f.getIntervention().getNumero(),
                        tranche.baseHtva(), tranche.montantTva(), tranche.montantTvac(),
                        tranche.taux(),
                        reglements.containsKey(f.getId())
                                ? JOUR.format(reglements.get(f.getId()).getDateEncaissement()) : null,
                        reglements.containsKey(f.getId())
                                ? message("encaissement.moyen." + reglements.get(f.getId()).getMoyen().name()) : null);
            }
        }
        return csv.texte();
    }

    /**
     * Journal des notes de crédit émises sur la période (Q-H-53) : un comptable qui reçoit
     * les factures sans les notes qui les annulent compte un chiffre d'affaires faux. Le
     * motif est traduit comme les en-têtes, la précision d'une annulation d'atelier reste
     * telle que saisie.
     *
     * <p>Une ligne par note et par taux, comme le journal des factures : une note de crédit
     * annule sa facture en entier, donc taux par taux.</p>
     */
    public String avoirsEnCsv(LocalDate depuis, LocalDate jusqua) {
        ZoneId zone = zone();
        RedacteurCsv csv = new RedacteurCsv(
                entete("numero"), entete("date"), entete("client"), entete("facture"), entete("commande"),
                entete("intervention"), entete("htva"), entete("tva"), entete("tvac"), entete("taux"),
                entete("motif"), entete("precision"));

        for (Avoir a : pieces.avoirsEmis(borneBasse(depuis, zone), borneHaute(jusqua, zone))) {
            for (TrancheTva tranche : tranches(a.getFacture())) {
                csv.ligne(
                        a.getNumero(),
                        jour(a.getDateEmission(), zone),
                        nom(a.getFacture().getMembre()),
                        a.getFacture().getNumero(),
                        a.getFacture().getCommande() == null ? null : a.getFacture().getCommande().getNumero(),
                        a.getFacture().getIntervention() == null ? null : a.getFacture().getIntervention().getNumero(),
                        tranche.baseHtva(), tranche.montantTva(), tranche.montantTvac(),
                        tranche.taux(),
                        message("avoir.motif." + a.getMotif()),
                        a.getPrecision());
            }
        }
        return csv.texte();
    }

    /** Journal des commandes conclues sur la période, annulations comprises. */
    public String commandesEnCsv(LocalDate depuis, LocalDate jusqua) {
        ZoneId zone = zone();
        RedacteurCsv csv = new RedacteurCsv(
                entete("numero"), entete("date"), entete("client"), entete("statut"),
                entete("htva"), entete("tva"), entete("tvac"), entete("paiement"));

        pieces.commandesConclues(borneBasse(depuis, zone), borneHaute(jusqua, zone))
                .forEach(c -> csv.ligne(
                        c.getNumero(),
                        jour(c.getDateCommande(), zone),
                        nom(c.getMembre()),
                        message("commande.statut." + c.getStatut().name()),
                        c.getMontantHtva(), c.getMontantTva(), c.getMontantTvac(),
                        c.getDatePaiement() == null ? null : jour(c.getDatePaiement(), zone)));
        return csv.texte();
    }

    /**
     * Les montants d'une facture, taux par taux.
     *
     * <p>À taux unique, ce sont les montants figés de la facture, sans rien relire : c'est
     * le cas de presque toutes, et l'export n'ajoute alors aucune requête. À plusieurs
     * taux, la ventilation est recalculée des lignes figées, comme le fait le PDF.</p>
     *
     * <p>Si cette ventilation ne retrouve pas les totaux de la facture, ce qui ne peut
     * venir que d'une commande conclue sous une autre formule de calcul, la facture sort
     * sur une ligne avec ses montants et sans taux : le journal ne doit jamais donner un
     * autre total que celui du document.</p>
     */
    private List<TrancheTva> tranches(Facture facture) {
        TrancheTva document = new TrancheTva(
                facture.getTauxTvaApplique(), facture.getMontantHtva(), facture.getMontantTva());
        if (facture.getTauxTvaApplique() != null) {
            return List.of(document);
        }
        VentilationTva ventilation = factures.ventilationDe(facture);
        boolean fidele = ventilation.totalHtva().compareTo(facture.getMontantHtva()) == 0
                && ventilation.totalTva().compareTo(facture.getMontantTva()) == 0;
        return fidele ? ventilation.tranches() : List.of(document);
    }

    /**
     * Nom du client tel qu'il figure sur la pièce.
     *
     * <p>Un compte anonymise (F23) porte déjà un prénom et un nom neutralises : la
     * ligne comptable reste, le titulaire n'est plus identifiable. C'est exactement
     * l'effet recherche, et rien n'est à filtrer ici.</p>
     */
    private static String nom(Utilisateur membre) {
        return "%s %s".formatted(membre.getPrenom(), membre.getNom());
    }

    private ZoneId zone() {
        return parametres.courants().zone();
    }

    private static Instant borneBasse(LocalDate depuis, ZoneId zone) {
        return depuis.atStartOfDay(zone).toInstant();
    }

    private static Instant borneHaute(LocalDate jusqua, ZoneId zone) {
        return jusqua.plusDays(1).atStartOfDay(zone).toInstant();
    }

    private static String jour(Instant instant, ZoneId zone) {
        return JOUR.format(instant.atZone(zone).toLocalDate());
    }

    private String entete(String suffixe) {
        return message("admin.export.colonne." + suffixe);
    }

    /**
     * En-têtes et statuts dans la langue par défaut des documents du garage, et non dans
     * celle de l'administrateur qui exporte : deux exports du même garage ont les mêmes
     * en-têtes, quel que soit le poste qui les demande.
     */
    private String message(String cle) {
        return messages.getMessage(cle, null, Locale.forLanguageTag(identite.langueParDefaut().name()));
    }
}
