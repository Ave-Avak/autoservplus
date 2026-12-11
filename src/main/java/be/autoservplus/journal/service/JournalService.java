package be.autoservplus.journal.service;

import be.autoservplus.journal.repository.JournalRepository;
import be.autoservplus.journal.service.dto.EntreeJournal;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import be.autoservplus.reservation.service.support.FormatageRdv;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Journal d audit du garage (BL-7), en <b>consultation seule</b>.
 *
 * <p>Rassemble les deux traces historisees du projet : les modifications de catalogue
 * (V25, une ligne par champ reellement change) et les transitions d intervention
 * (V23, append-only, ecrites dans la transaction de chaque transition). Ni l une ni
 * l autre n est modifiable depuis l application, et ce service n expose aucune
 * ecriture. Un journal qu on peut retoucher ne prouve rien.</p>
 *
 * <p>{@code @PreAuthorize} de classe en defense en profondeur : la protection d URL
 * {@code /admin/**} filtre deja le role, le service refuse en second. Le journal
 * nomme des personnes et decrit des decisions internes.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMINISTRATEUR')")
public class JournalService {

    /**
     * Plafond de lignes rendues. Le journal se consulte par filtre, pas par defilement
     * infini : sans borne, la page grossirait avec l historique jusqu a devenir
     * inutilisable, et c est le filtre qui doit repondre a « que s est-il passe ».
     */
    public static final int LIMITE = 200;

    private final JournalRepository journal;
    private final ParametreAtelierRepository parametres;
    private final MessageSource messages;

    public JournalService(JournalRepository journal, ParametreAtelierRepository parametres,
                          MessageSource messages) {
        this.journal = journal;
        this.parametres = parametres;
        this.messages = messages;
    }

    /**
     * Entrees correspondant aux filtres, de la plus recente a la plus ancienne.
     *
     * <p>Les bornes de date sont fournies en jours locaux et converties dans le fuseau
     * de l atelier. {@code jusqua} est rendu <b>inclusif</b> en avancant d un jour, ce
     * que l utilisateur attend d un champ « jusqu au ».</p>
     */
    public List<EntreeJournal> rechercher(String type, String acteur,
                                          LocalDate depuis, LocalDate jusqua) {
        ZoneId zone = parametres.courants().zone();
        Instant borneBasse = depuis == null ? null : depuis.atStartOfDay(zone).toInstant();
        Instant borneHaute = jusqua == null ? null : jusqua.plusDays(1).atStartOfDay(zone).toInstant();

        return journal.rechercher(type, acteur, borneBasse, borneHaute, LIMITE).stream()
                .map(ligne -> versEntree(ligne, zone))
                .toList();
    }

    private EntreeJournal versEntree(Object[] ligne, ZoneId zone) {
        Instant horodatage = horodatageDe(ligne[0]);
        String type = (String) ligne[1];
        String prenom = (String) ligne[2];
        String nom = (String) ligne[3];
        String cible = (String) ligne[4];
        String champ = (String) ligne[5];
        String avant = (String) ligne[6];
        String apres = (String) ligne[7];
        String motif = (String) ligne[8];
        String clef = (String) ligne[9];
        String lien = (String) ligne[10];

        return new EntreeJournal(
                LocalDateTime.ofInstant(horodatage, zone),
                type,
                acteur(prenom, nom, clef),
                cible,
                detail(type, champ, avant, apres, motif),
                lien);
    }

    /** Un compte par son nom, une clé d'API par son début, sinon rien : compte supprimé ou système. */
    private String acteur(String prenom, String nom, String clef) {
        if (prenom != null) {
            return "%s %s".formatted(prenom, nom);
        }
        return clef == null ? null
                : messages.getMessage("admin.journal.acteur-clef", new Object[]{clef}, LocaleContextHolder.getLocale());
    }

    /**
     * Horodatage d une ligne de requete NATIVE, quel que soit le type rendu par le
     * pilote.
     *
     * <p>Le code castait en dur vers {@link Timestamp}. Le pilote PostgreSQL rend en
     * realite un {@link Instant} pour une colonne {@code TIMESTAMPTZ}, de sorte que
     * l ecran tombait en {@code ClassCastException} des qu une SEULE ligne existait.
     * Le defaut est reste invisible parce que les deux tables d historique n avaient
     * jamais ete alimentees hors des tests, et que ceux-ci verifient l execution des
     * quatre variantes de l UNION et le cas « aucune trace » : jamais la conversion
     * d une ligne reelle. Une requete native rend des {@code Object[]} : c est a
     * l appelant de ne rien presumer de leur type.</p>
     */
    private static Instant horodatageDe(Object valeur) {
        return switch (valeur) {
            case Instant instant -> instant;
            case Timestamp timestamp -> timestamp.toInstant();
            case OffsetDateTime decale -> decale.toInstant();
            case null -> throw new IllegalStateException(
                    "Horodatage nul dans le journal : la colonne est NOT NULL des deux cotes de l UNION.");
            default -> throw new IllegalStateException(
                    "Type d horodatage inattendu dans le journal : " + valeur.getClass().getName());
        };
    }

    /**
     * Compose la colonne « ce qui a change ».
     *
     * <p>Une valeur absente est rendue par un libelle traduit et non par une chaine
     * vide : « (vide), puis 45,00 » se lit, « , puis 45,00 » ressemble a un bug
     * d affichage.</p>
     */
    private String detail(String type, String champ, String avant, String apres, String motif) {
        Locale langue = LocaleContextHolder.getLocale();
        String vide = messages.getMessage("admin.journal.valeur-vide", null, langue);
        String transition = messages.getMessage("admin.journal.transition", new Object[]{
                avant == null || avant.isBlank() ? vide : avant,
                apres == null || apres.isBlank() ? vide : apres}, langue);

        if (EntreeJournal.TYPE_REMBOURSEMENT.equals(type)) {
            String montant = FormatageRdv.eurosEcran(new BigDecimal(avant));
            // Sans « champ », le remboursement d'un paiement reçu après annulation par le
            // prestataire. VIREMENT, REFUS et ECHEC viennent de V1003.
            if ("VIREMENT".equals(champ)) {
                String jour = LocalDate.parse(motif).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
                return messages.getMessage("admin.journal.remboursement.virement",
                        new Object[]{montant, apres, jour}, langue);
            }
            if ("REFUS".equals(champ) || "ECHEC".equals(champ)) {
                return messages.getMessage("admin.journal.remboursement." + champ.toLowerCase(Locale.ROOT),
                        new Object[]{montant, apres}, langue);
            }
            return messages.getMessage("admin.journal.remboursement", new Object[]{montant, apres}, langue);
        }
        if (EntreeJournal.TYPE_ENCAISSEMENT.equals(type)) {
            String montant = FormatageRdv.eurosEcran(new BigDecimal(avant));
            String moyen = messages.getMessage("encaissement.moyen." + apres, null, langue);
            return "ANNULE".equals(champ)
                    ? messages.getMessage("admin.journal.encaissement-annule", new Object[]{montant, moyen, motif}, langue)
                    : messages.getMessage("admin.journal.encaissement", new Object[]{montant, moyen}, langue);
        }
        if (EntreeJournal.TYPE_PIECE_INCLUSE.equals(type)) {
            String evenement = messages.getMessage("admin.journal.piece-incluse." + champ, null, langue);
            return messages.getMessage("admin.journal.piece-incluse", new Object[]{evenement, motif, transition}, langue);
        }
        if (EntreeJournal.TYPE_CLEF_API.equals(type)) {
            String portees = Arrays.stream(avant.split(","))
                    .map(portee -> messages.getMessage("admin.cles-api.portee." + portee, null, langue))
                    .collect(Collectors.joining(", "));
            return messages.getMessage("admin.journal.clef-api." + champ, new Object[]{motif, portees}, langue);
        }
        if (EntreeJournal.TYPE_CATALOGUE.equals(type)) {
            return "%s : %s".formatted(champ, transition);
        }
        if (motif == null || motif.isBlank()) {
            return transition;
        }
        // Les motifs d'une transition de dossier sont des codes (réponse du client enregistrée
        // par le garage, travaux ajoutés retirés) : ils se lisent dans la langue de l'écran.
        String motifLu = EntreeJournal.TYPE_INTERVENTION.equals(type)
                ? messages.getMessage("admin.journal.motif-intervention." + motif, null, motif, langue)
                : motif;
        return messages.getMessage("admin.journal.transition-motif", new Object[]{transition, motifLu}, langue);
    }
}
