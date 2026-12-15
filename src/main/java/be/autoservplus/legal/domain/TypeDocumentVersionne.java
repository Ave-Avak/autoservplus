package be.autoservplus.legal.domain;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Documents dont le texte engageant est versionné et archivé (F24).
 *
 * <p>L'énumération ne reprend pas {@code TypeDocumentConsentement} : celui-ci liste
 * les <i>objets consentis</i>, celle-ci les <i>documents</i> dont on gèle le texte.
 * Les deux ne coïncident pas : {@code COOKIES_ANALYTIQUE} et {@code COOKIES_MARKETING}
 * sont deux consentements distincts recueillis sur un seul et même document, et
 * {@code POLITIQUE_CONFIDENTIALITE} comme {@code NEWSLETTER} figurent au CHECK de
 * {@code consentement} sans qu'aucune ligne ne soit jamais écrite pour eux. Versionner
 * un document qu'on ne fait accepter par personne créerait une version qu'aucune preuve
 * ne résout, et laisserait croire l'inverse.</p>
 *
 * <h2>Pourquoi les clés sont énumérées et non dérivées d'un préfixe</h2>
 *
 * <p>Ce qui engage le client, ce sont les clauses : pas le libellé d'un bouton ni un
 * {@code aria-label}. Dériver le texte de la famille entière {@code cookies.*} ferait
 * qu'un simple changement de « Tout accepter » en « Accepter tout » publierait une
 * nouvelle version et redemanderait leur consentement à tous les membres : une redemande
 * sans cause, c'est-à-dire du bruit qui finit par être clique sans être lu.</p>
 *
 * <p>Le risque inverse (une clause ajoutee au gabarit sans être inscrite ici, donc
 * jamais gelée) est repris par un test qui confronte cette liste à la famille de clés
 * complete et <b>casse la build</b> sur toute clé non classee. Même raisonnement que
 * {@code fn_tables_traces_audit()} en V28 : la liste est explicite parce qu'elle doit
 * s'enoncer, et un test la garde de la péremption.</p>
 */
public enum TypeDocumentVersionne {

    /** Conditions générales de vente, acceptées à la conversion du panier (F14). */
    CGV("cgv", "legal.cgv.", List.of(
            "legal.cgv.titre",
            "legal.cgv.intro",
            "legal.cgv.art1.titre", "legal.cgv.art1.corps",
            "legal.cgv.art2.titre", "legal.cgv.art2.corps",
            "legal.cgv.art3.titre", "legal.cgv.art3.corps",
            "legal.cgv.art4.titre", "legal.cgv.art4.corps",
            "legal.cgv.art5.titre", "legal.cgv.art5.corps", "legal.cgv.art5.remboursement",
            "legal.cgv.art6.titre", "legal.cgv.art6.corps", "legal.cgv.art6.completer",
            "legal.cgv.art6.annulation-garage", "legal.cgv.art6.absence",
            "legal.cgv.art6.confirmation",
            // Article 7 de CGV-2026-04 : les informations standardisées de l'annexe 1 du
            // livre VI CDE, complétées aux endroits que l'annexe laisse à l'entreprise.
            "legal.cgv.art7.titre", "legal.cgv.art7.entree", "legal.cgv.art7.droit",
            "legal.cgv.art7.delai", "legal.cgv.art7.notification", "legal.cgv.art7.en-ligne",
            "legal.cgv.art7.respect", "legal.cgv.art7.effets.titre", "legal.cgv.art7.effets",
            "legal.cgv.art7.suite", "legal.cgv.art7.pieces.titre", "legal.cgv.art7.pieces.differer",
            "legal.cgv.art7.pieces.renvoi", "legal.cgv.art7.pieces.frais",
            "legal.cgv.art7.pieces.responsabilite", "legal.cgv.art7.prestation.titre",
            "legal.cgv.art7.prestation.montant",
            "legal.cgv.art8.titre", "legal.cgv.art8.corps",
            "legal.cgv.art9.titre", "legal.cgv.art9.corps",
            "legal.cgv.art10.titre", "legal.cgv.art10.completer", "legal.cgv.art10.pieces-apportees",
            "legal.cgv.art11.titre", "legal.cgv.art11.completer",
            "legal.cgv.art12.titre", "legal.cgv.art12.corps",
            "legal.cgv.art13.titre", "legal.cgv.art13.completer")),

    /**
     * Politique cookies présentée au bandeau et à l'écran de gestion (F25). Un seul
     * document, deux finalités consenties séparément : les preuves
     * {@code COOKIES_ANALYTIQUE} et {@code COOKIES_MARKETING} portent toutes deux sa
     * version.
     */
    COOKIES("cookies", "cookies.", List.of(
            "cookies.bandeau.titre", "cookies.bandeau.texte",
            "cookies.necessaires.nom", "cookies.necessaires.obligatoire",
            "cookies.necessaires.finalite", "cookies.necessaires.duree",
            "cookies.analytique.nom", "cookies.analytique.activer",
            "cookies.analytique.finalite", "cookies.analytique.duree",
            "cookies.marketing.nom", "cookies.marketing.activer",
            "cookies.marketing.finalite", "cookies.marketing.duree",
            "cookies.note.aucun-traceur", "cookies.note.duree-memorisation",
            "cookies.page.introduction")),

    /**
     * Renonciation au droit de rétractation pour un service pleinement executé
     * (F12, art. VI.53 CDE). Le texte engage à lui seul la perte d'un droit : c'est
     * celui des trois pour lequel l'écart entre « accepte » et « a lu quoi » coute le
     * plus cher.
     */
    RENONCIATION_RETRACTATION("renonciation", "commande.vi53.", List.of(
            "commande.vi53.libelle",
            "commande.vi53.explication"));

    /**
     * Lignes du texte des CGV qui précèdent l'identité du garage : titre, introduction,
     * titre et corps de l'article 1, qui désigne le garage « identifié ci-dessous ». Même
     * ordre dans toutes les versions publiées (V33, V35, V43, V53), d'où une seule valeur
     * pour la page d'archive et pour le PDF joint à la confirmation de commande.
     */
    public static final int LIGNES_AVANT_IDENTITE_CGV = 4;

    private final String slug;
    private final String famille;
    private final List<String> cles;

    TypeDocumentVersionne(String slug, String famille, List<String> cles) {
        this.slug = slug;
        this.famille = famille;
        this.cles = cles;
    }

    /**
     * Segment d'URL du document à la consultation d'archive. Distinct du nom de
     * l'énumération : une adresse publique et durable (elle figurera dans des preuves
     * citées pendant des années) ne doit pas suivre les renommages du code.
     */
    public String slug() {
        return slug;
    }

    /** Clé du libellé traduit du document. */
    public String cleLibelle() {
        return "legal.document." + slug;
    }

    public static Optional<TypeDocumentVersionne> parSlug(String slug) {
        if (slug == null) {
            return Optional.empty();
        }
        String recherche = slug.toLowerCase(Locale.ROOT);
        for (TypeDocumentVersionne type : values()) {
            if (type.slug.equals(recherche)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }

    /** Préfixe des clés de messages surveillées par la garde d'exhaustivité. */
    public String famille() {
        return famille;
    }

    /**
     * Clés de messages composant le texte engageant, <b>dans l'ordre de lecture</b>.
     * L'ordre fait partie du gele : deux textes aux mêmes clauses presentées dans un
     * ordre différent ne sont pas le même document.
     */
    public List<String> cles() {
        return cles;
    }
}
