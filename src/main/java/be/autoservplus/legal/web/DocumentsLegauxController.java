package be.autoservplus.legal.web;

import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.config.HebergeurPlateforme;
import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.service.VersionsDocumentsService;
import be.autoservplus.legal.service.dto.TexteArchiveVue;
import be.autoservplus.rgpd.service.CatalogueTraitements;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.core.env.Environment;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.Locale;

/**
 * Documents légaux publics : conditions générales de vente, mentions légales et
 * politique de confidentialité.
 *
 * <p>Ces trois adresses étaient <b>declarées ouvertes</b> dans la configuration de
 * sécurité et referencées par treize liens de gabarits (dont celui qui accompagne
 * la case d'acceptation obligatoire du récapitulatif de commande) sans qu'aucun
 * contrôleur ne les serve : elles repondaient 404. Faire accepter des conditions
 * générales qu'on ne peut pas lire n'est pas une maladresse d'ergonomie, c'est un
 * défaut de formation du contrat.</p>
 *
 * <p><b>Aucune logique métier ici, et aucun service intermédiaire non plus.</b> Les
 * pages n'assemblent que des données déjà produites ailleurs : l'identité légale
 * vient de la configuration {@code autoservplus.garage.*}, qui alimente aussi
 * l'en-tête des factures, et le registre des traitements vient de
 * {@link CatalogueTraitements}, qui alimente l'export RGPD de l'article 15.
 * Interposer un service ne ferait que recopier ces deux dépendances. Le point qui
 * compte est la <b>source unique</b> : la politique de confidentialité affichee au
 * public et le registre joint à l'export d'un membre ne peuvent pas diverger,
 * puisqu'ils sont résolus par le même composant.</p>
 *
 * <p>Le contenu redactionnel est <b>complet</b> : les onze clauses laissées en blanc
 * à la livraison initiale sont rédigées. La <b>bannière de brouillon</b> reste
 * pourtant en tête de chaque page, et ce n'est pas un oubli : elle n'a jamais
 * annonce qu'il manquait du texte, mais qu'<b>aucun juriste n'a relu celui-ci</b>.
 * Les deux états sont distincts, et le second est le plus dangereux : un document
 * inacheve se voit, un document complet mais non valide se lit comme définitif.
 * La bannière tombera sur validation juridique, pas sur completude redactionnelle.</p>
 *
 * <p>Le principe qui a présidé aux blancs vaut toujours pour ce qui les a remplacés :
 * aucune affirmation n'est inventée. L'identité vient de la configuration, l'hébergeur
 * et les sous-traitants sont nommés parce qu'ils sont des faits de déploiement, et les
 * règles citées renvoient à des textes existants. Sur un document qui engage le garage,
 * une phrase plausible est pire qu'un blanc, parce qu'elle ne se voit pas.</p>
 */
@Controller
public class DocumentsLegauxController {

    private final IdentiteGarage garage;
    private final CatalogueTraitements traitements;
    private final VersionsDocumentsService versionsDocuments;
    private final Environment environnement;
    private final HebergeurPlateforme hebergeur;

    public DocumentsLegauxController(IdentiteGarage garage, CatalogueTraitements traitements,
                                     VersionsDocumentsService versionsDocuments,
                                     Environment environnement, HebergeurPlateforme hebergeur) {
        this.garage = garage;
        this.traitements = traitements;
        this.versionsDocuments = versionsDocuments;
        this.environnement = environnement;
        this.hebergeur = hebergeur;
    }

    @GetMapping("/cgv")
    public String conditionsGenerales(Model modele) {
        modele.addAttribute("garage", garageDansLaLangueDeLaPage());
        // F24 : le lecteur doit pouvoir nommer le texte qu'il lit. Sans cette mention,
        // le numéro de version figé sur sa preuve d'acceptation ne lui apprend rien :
        // il désignerait un document qu'il ne peut pas identifier.
        modele.addAttribute("versionEnVigueur",
                versionsDocuments.versionEnVigueur(TypeDocumentVersionne.CGV).orElse(null));
        modele.addAttribute("typeDocument", TypeDocumentVersionne.CGV.slug());
        return "legal/cgv";
    }

    @GetMapping("/mentions-legales")
    public String mentionsLegales(Model modele) {
        modele.addAttribute("garage", garageDansLaLangueDeLaPage());
        modele.addAttribute("hebergeur", hebergeur);
        // Les photos de la graine ne sont pas la propriété du garage : sous le profil demo,
        // la page dit d'où elles viennent et sous quelle licence (crédits complets dans
        // docs/credits-photos.md). Hors de ce profil, aucune de ces photos n'est servie.
        modele.addAttribute("photosDeDemonstration", environnement.matchesProfiles("demo"));
        return "legal/mentions-legales";
    }

    /**
     * Texte GELE d'une version donnée (F24).
     *
     * <p>C'est le point qui manquait à la preuve de consentement : sans lui,
     * {@code consentement.version_acceptee} porte un numéro que rien ne permet de
     * rapporter à un texte. Publique et non réservée au titulaire : à la différence
     * d'une facture, un document contractuel général n'est le secret de personne, et
     * exiger une connexion pour lire les conditions qu'on a acceptées serait une
     * entrave sans motif.</p>
     *
     * <p>Une version inconnue remonte en 404 par {@code RessourceIntrouvableException},
     * comme partout ailleurs.</p>
     */
    @GetMapping("/documents/{type}/{version}")
    public String texteArchive(@PathVariable String type, @PathVariable String version,
                               Model modele) {
        TypeDocumentVersionne document = TypeDocumentVersionne.parSlug(type)
                .orElseThrow(() -> new RessourceIntrouvableException("Document versionne", type));

        TexteArchiveVue archive = versionsDocuments.archive(document, version, LocaleContextHolder.getLocale())
                .orElseThrow(() -> new RessourceIntrouvableException("Version de " + document.slug(), version));
        modele.addAttribute("archive", archive);
        modele.addAttribute("libelleDocument", document.cleLibelle());
        if (document == TypeDocumentVersionne.CGV) {
            modele.addAttribute("lignesAvantIdentite", TypeDocumentVersionne.LIGNES_AVANT_IDENTITE_CGV);
            // Langue du texte réellement servi, comme le PDF : un texte resté en français
            // garde une identité en français, pour que la page tienne en une langue.
            modele.addAttribute("garage", garage.pour(Locale.of(archive.langue())));
        }
        return "legal/archive";
    }

    @GetMapping("/confidentialite")
    public String politiqueDeConfidentialite(Model modele) {
        modele.addAttribute("garage", garageDansLaLangueDeLaPage());
        modele.addAttribute("registre",
                traitements.informationsTraitement(LocaleContextHolder.getLocale()));
        modele.addAttribute("hebergeur", hebergeur);
        return "legal/confidentialite";
    }

    /**
     * Identité du garage telle qu'elle s'écrit dans la langue de la page : forme juridique,
     * rue, localité, pays et mention du registre en néerlandais sur une page néerlandaise,
     * comme sur les documents. Servie telle quelle, elle restait en français.
     */
    private IdentiteGarage garageDansLaLangueDeLaPage() {
        return garage.pour(LocaleContextHolder.getLocale());
    }
}
