package be.autoservplus.vente.web.dto;

import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.reservation.service.support.FormatageRdv;
import be.autoservplus.i18n.LanguesSupportees;
import org.springframework.context.i18n.LocaleContextHolder;
import be.autoservplus.vente.domain.LignePanier;
import be.autoservplus.vente.domain.Panier;
import be.autoservplus.reservation.domain.Vehicule;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Vue du panier destinée au membre propriétaire (F13).
 *
 * <p><b>RM-30</b> : les prix sont affichés taxe comprise, ligne par ligne, et les totaux
 * donnent le hors TVA, la TVA par taux et le total taxe comprise. Une ligne n'a ni base ni
 * TVA propres. Les montants sont pré-formatés en euros via {@code FormatageRdv} et viennent
 * des valeurs <b>figées</b> des lignes, jamais du catalogue courant.</p>
 *
 * <p>Contrainte de <b>F13</b> : une pièce devenue inactive après son ajout reste
 * listée. Le drapeau {@code pieceActive} de la ligne et
 * {@code contientPieceInactive} du panier permettent au récapitulatif de la
 * signaler.</p>
 */
public record PanierVue(
        List<LignePanierVue> lignes,
        int nombreArticles,
        String totalHtva,
        String totalTva,
        /** TVA de chaque taux présent au panier, par taux croissant. */
        List<TvaParTauxVue> tvaParTaux,
        String totalTvac,
        boolean estVide,
        boolean contientPieceInactive,
        /** F12 : le panier ne contient que des prestations. Conditionne la case VI.53. */
        boolean contientService,
        /**
         * Au moins une pièce : la notice harmonisée sur la garantie légale (VI.45 § 1er,
         * 12°) ne vise que la vente de biens.
         */
        boolean contientDesPieces,
        /** Une prestation au moins attend son véhicule : la commande ne se conclut pas. */
        boolean prestationSansVehicule) {

    /** Panier lu sans le parc du membre : chaque prestation y paraît sans véhicule. */
    public static PanierVue de(Panier panier) {
        return de(panier, List.of());
    }

    /**
     * @param parc véhicules actifs du membre, seuls à pouvoir être désignés sur une ligne
     */
    public static PanierVue de(Panier panier, List<Vehicule> parc) {
        Map<Long, Vehicule> actifs = parc.stream()
                .collect(Collectors.toMap(Vehicule::getId, Function.identity()));
        return new PanierVue(
                panier.getLignes().stream().map(ligne -> LignePanierVue.de(ligne, actifs)).toList(),
                panier.nombreArticles(),
                FormatageRdv.eurosEcran(panier.totalHtva()),
                FormatageRdv.eurosEcran(panier.totalTva()),
                TvaParTauxVue.de(panier.ventilation()),
                FormatageRdv.eurosEcran(panier.totalTvac()),
                panier.estVide(),
                // Ne porte que sur les pièces : une ligne de service n'a pas de pièce,
                // et l'interroger levait une NPE.
                panier.getLignes().stream()
                        .filter(ligne -> !ligne.estService())
                        .anyMatch(ligne -> !ligne.getPiece().isActif()),
                panier.estPanierDeServices(),
                panier.getLignes().stream().anyMatch(ligne -> !ligne.estService()),
                !panier.prestationsSansVehicule(actifs.keySet()).isEmpty());
    }

    /** Panier jamais créé : la lecture ne provoque aucune écriture, elle rend du vide. */
    public static PanierVue vide() {
        String zero = FormatageRdv.eurosEcran(BigDecimal.ZERO);
        return new PanierVue(List.of(), 0, zero, zero, List.of(), zero, true, false, false, false, false);
    }

    public record LignePanierVue(
            Long id,
            /** Adresse de la fiche de l'article, relative au site. */
            String fiche,
            String libelle,
            short quantite,
            /** Prix unitaire taxe comprise, au prix et au taux figés à l'ajout. */
            String prixUnitaireTvac,
            String totalTvac,
            boolean pieceActive,
            /** Clé de la mention du choix des pièces, nulle sans choix. */
            String mentionPieces,
            /** Ligne d'une prestation : une unité, sans quantité modifiable. */
            boolean prestation,
            /** Véhicule désigné, nul tant qu'aucun véhicule actif du membre ne l'est. */
            UUID vehicule,
            String vehiculeDesignation) {

        public static LignePanierVue de(LignePanier ligne) {
            return de(ligne, Map.of());
        }

        static LignePanierVue de(LignePanier ligne, Map<Long, Vehicule> actifs) {
            Vehicule vehicule = ligne.getVehiculeId() == null ? null : actifs.get(ligne.getVehiculeId());
            return new LignePanierVue(
                    ligne.getId(),
                    fiche(ligne),
                    // Dans la langue de l'écran tant que la commande n'est pas conclue.
                    ligne.libelleAffiche(LanguesSupportees.plusProche(LocaleContextHolder.getLocale())),
                    ligne.getQuantite(),
                    FormatageRdv.eurosEcran(ligne.prixUnitaireTvac()),
                    FormatageRdv.eurosEcran(ligne.totalTvac()),
                    // Un service inactif se signale comme une pièce inactive : même
                    // colonne à l'écran, même sens pour le membre.
                    ligne.estService()
                            ? ligne.getPrestation().isActif()
                            : ligne.getPiece().isActif(),
                    ChoixPieces.cleMentionDe(ligne.getChoixPieces()),
                    ligne.estService(),
                    vehicule == null ? null : vehicule.getReference(),
                    vehicule == null ? null : vehicule.designation());
        }

        /**
         * Fiche sous le préfixe du type de l'article : une prestation sous {@code /services},
         * un produit sous celui du rayon de sa catégorie. Une prestation sous {@code /pieces}
         * menait à une page introuvable. Un produit sans rayon garde {@code /pieces}, que le
         * catalogue redirige vers la bonne adresse.
         */
        private static String fiche(LignePanier ligne) {
            if (ligne.estService()) {
                return "/services/" + ligne.getPrestation().getReference();
            }
            String prefixe = ligne.getPiece().getCategorie().getRayon()
                    .map(Rayon::prefixe)
                    .orElse(Rayon.PIECES_AUTO.prefixe());
            return "/" + prefixe + "/" + ligne.getPiece().getReference();
        }
    }
}
