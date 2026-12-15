package be.autoservplus.rgpd.service;

import be.autoservplus.config.HebergeurPlateforme;
import be.autoservplus.rgpd.service.dto.ExportDonnees;
import be.autoservplus.rgpd.service.dto.InformationsTraitement;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Catalogue du rappel légal joint à l'export (article 15, paragraphe 1) et des
 * notes d'exclusion.
 *
 * <p>Le contenu est <b>structurel dans le code, textuel dans l'i18n</b> : les
 * listes ci-dessous fixent quels traitements, destinataires, durées et droits sont
 * déclarés (c'est une décision de conformité, elle doit se relire d'un coup d'œil
 * et se défendre à l'oral) tandis que chaque libellé vit dans
 * {@code i18n/messages*.properties} sous le préfixe {@code rgpd.export.*}. Aucune
 * chaîne destinée à la personne n'est écrite en dur ici.
 *
 * <p>La résolution se fait dans la <b>langue du membre</b> et non dans celle de la
 * requête : l'article 12 exige une information intelligible pour la personne
 * concernée, et un fichier téléchargé se relit longtemps après la session qui l'a
 * produit.
 *
 * <p>Les clés sont résolues sans message par défaut : une clé absente lève
 * {@link org.springframework.context.NoSuchMessageException} plutôt que de laisser
 * partir un export amputé d'une mention obligatoire.
 */
@Component
public class CatalogueTraitements {

    /**
     * Finalités declarées. Chaque code porte deux clés : le libellé et la base
     * légale de l'article 6 qui l'autorise.
     *
     * <p>La rétractation et l'annulation par le garage vivent dans la même table
     * ({@code demande_annulation}, origine MEMBRE ou GARAGE) mais n'ont pas la même base :
     * la première est imposée par le Code de droit économique (livre VI), la seconde exécute
     * le contrat (CGV, articles 5 et 6). Une seule ligne aurait déclaré une base fausse pour
     * l'une des deux.</p>
     */
    private static final List<String> FINALITES = List.of(
            "compte", "reservation", "agenda", "intervention", "vente", "retractation",
            "annulation-garage", "devis", "messagerie", "comptabilite", "communication", "marketing",
            "securite", "statut-compte");

    /** Catégories de données traitées, alignées sur les sections de l'export. */
    private static final List<String> CATEGORIES = List.of(
            "identification", "coordonnees", "vehicule", "atelier",
            "commande", "retractation", "connexion", "statut-compte", "consentement");

    /**
     * Sous-traitants et destinataires effectivement mobilisés : Mollie pour le
     * paiement, Brevo pour le courriel, l'hébergeur pour l'application et la base,
     * Cloudflare pour la protection des formulaires publics, Have I Been Pwned pour
     * le contrôle des mots de passe compromis. Aucun autre n'est déclaré : la liste
     * doit rester le miroir de la réalité technique, pas une liste de précaution.
     *
     * <p><b>Have I Been Pwned n'est pas un sous-traitant</b> au sens de l'article 28 :
     * il ne traite aucune donnée pour notre compte. Ce qui lui parvient est un
     * <b>préfixe de cinq caractères d'empreinte</b>, sans adresse ni identifiant, et
     * il ne peut pas savoir quel mot de passe a été vérifié. Il figure ici parce qu'un
     * flux sortant se déclare, même minime.</p>
     */
    private static final List<String> DESTINATAIRES =
            List.of("mollie", "brevo", "hebergeur", "cloudflare", "hibp");

    private static final List<String> CONSERVATIONS = List.of(
            "compte", "comptable", "retractation", "atelier", "devis", "messagerie", "agenda", "consentement",
            "connexion", "statut-compte");

    /**
     * Droits rappeles. Au-delà des cinq droits materiels, le retrait du
     * consentement (article 7.3) et la réclamation auprès de l'autorité de contrôle
     * (article 77) sont exigés par l'article 15.1.e-f.
     */
    private static final List<String> DROITS = List.of(
            "acces", "rectification", "effacement", "limitation",
            "portabilite", "opposition", "retrait", "reclamation");

    /**
     * Droits dont la ligne de l'export parle du fichier que la personne tient en main
     * (« le présent fichier en est l'exercice »). La politique publique les dit autrement,
     * sous {@code legal.confidentialite.droit.*} : elle parle de l'export à télécharger.
     */
    private static final Set<String> DROITS_DITS_AUTREMENT_SUR_LA_PAGE = Set.of("acces", "portabilite");

    private final MessageSource messages;
    private final HebergeurPlateforme hebergeur;

    public CatalogueTraitements(MessageSource messages, HebergeurPlateforme hebergeur) {
        this.messages = messages;
        this.hebergeur = hebergeur;
    }

    /** Rappel légal complet, résolu dans la langue demandée, tel qu'il est joint à l'export. */
    public InformationsTraitement informationsTraitement(Locale langue) {
        return informations(langue, false);
    }

    /**
     * Le même rappel pour la politique de confidentialité publique. Tout est commun à
     * l'export, sauf les lignes de l'accès et de la portabilité, écrites pour un lecteur
     * qui n'a pas encore téléchargé ses données.
     */
    public InformationsTraitement informationsPubliees(Locale langue) {
        return informations(langue, true);
    }

    private InformationsTraitement informations(Locale langue, boolean pourLaPage) {
        return new InformationsTraitement(
                msg("rgpd.export.responsable", langue),
                FINALITES.stream()
                        .map(code -> new InformationsTraitement.Finalite(
                                code,
                                msg("rgpd.export.finalite." + code, langue),
                                msg("rgpd.export.finalite." + code + ".base", langue)))
                        .toList(),
                CATEGORIES.stream()
                        .map(code -> msg("rgpd.export.categorie." + code, langue))
                        .toList(),
                DESTINATAIRES.stream()
                        .map(code -> destinataire(code, langue))
                        .toList(),
                CONSERVATIONS.stream()
                        .map(code -> new InformationsTraitement.DureeConservation(
                                msg("rgpd.export.duree." + code + ".donnees", langue),
                                msg("rgpd.export.duree." + code + ".duree", langue)))
                        .toList(),
                DROITS.stream()
                        .map(code -> new InformationsTraitement.Droit(
                                msg(pourLaPage && DROITS_DITS_AUTREMENT_SUR_LA_PAGE.contains(code)
                                        ? "legal.confidentialite.droit." + code
                                        : "rgpd.export.droit." + code, langue),
                                msg("rgpd.export.droit." + code + ".article", langue)))
                        .toList(),
                msg("rgpd.export.exercice", langue),
                msg("rgpd.export.note", langue));
    }

    /**
     * L'hébergeur est nommé par la configuration du déploiement, comme aux mentions légales,
     * et son pays suit son établissement. Sans hébergeur configuré ({@code dev}), le libellé
     * générique le désigne.
     */
    private InformationsTraitement.Destinataire destinataire(String code, Locale langue) {
        String cle = "rgpd.export.destinataire." + code;
        if (!"hebergeur".equals(code)) {
            return new InformationsTraitement.Destinataire(
                    msg(cle + ".nom", langue), msg(cle + ".role", langue), msg(cle + ".pays", langue));
        }
        return new InformationsTraitement.Destinataire(
                hebergeur.nomme() ? hebergeur.nom() : msg(cle + ".nom", langue),
                msg(cle + ".role", langue),
                msg(cle + (hebergeur.horsUnion() ? ".pays.hors-union" : ".pays"), langue));
    }

    /**
     * Notes d'exclusion. Elles sont affirmatives, pas défensives : la note sur la
     * carte bancaire énonce une <b>absence de collecte</b> que le membre ne peut
     * pas déduire d'une section vide.
     */
    public ExportDonnees.Exclusions exclusions(Locale langue) {
        return new ExportDonnees.Exclusions(
                msg("rgpd.export.exclusion.mot-de-passe", langue),
                msg("rgpd.export.exclusion.carte", langue),
                msg("rgpd.export.exclusion.secrets", langue));
    }

    /**
     * Auteur d'une action restituée par l'export : le membre lui-même, ou le garage, qui parle
     * d'une seule voix. L'administrateur n'est jamais nommé : son identité n'est pas une donnée
     * du membre.
     */
    public String auteur(boolean parLeMembre, Locale langue) {
        return msg(parLeMembre ? "rgpd.export.auteur.vous" : "rgpd.export.auteur.garage", langue);
    }

    private String msg(String cle, Locale langue) {
        return messages.getMessage(cle, null, langue);
    }
}
