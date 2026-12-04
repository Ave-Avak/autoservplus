package be.autoservplus.vente.domain;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Une ligne du panier reprend le prix et le taux actuels du catalogue (écart à RM-30), dans
 * les deux sens. Une ligne de commande ne change plus : ses prix sont ceux de la facture.
 */
@DisplayName("Prix du catalogue repris au panier")
class PrixDuCatalogueAuPanierTest {

    private Piece plaquettes;
    private Panier panier;
    private Utilisateur marie;

    @BeforeEach
    void setUp() {
        marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        plaquettes = new Piece(new Categorie("FRE", "Freinage", TypeCategorie.PIECE), "FRE-001",
                "Plaquettes avant", new BigDecimal("20.00"));
        plaquettes.setQuantiteStock(10);
        panier = new Panier(marie);
        panier.ajouterPiece(plaquettes, 1);
    }

    @Test
    @DisplayName("prix inchangé : rien à reprendre, rien à dire")
    void prixInchange() {
        assertThat(panier.reprendreLesPrixDuCatalogue()).isEmpty();
    }

    @Test
    @DisplayName("prix en hausse : la ligne reprend le nouveau prix et rend l'ancien et le nouveau TVAC")
    void prixEnHausse() {
        plaquettes.modifierPrix(new BigDecimal("25.00"));

        var revus = panier.reprendreLesPrixDuCatalogue();

        assertThat(revus).singleElement().satisfies(revu -> {
            assertThat(revu.ancienTvac()).isEqualByComparingTo("24.20");
            assertThat(revu.nouveauTvac()).isEqualByComparingTo("30.25");
        });
        assertThat(panier.getLignes().get(0).getPrixUnitaireHtva()).isEqualByComparingTo("25.00");
        assertThat(panier.reprendreLesPrixDuCatalogue()).isEmpty();
    }

    @Test
    @DisplayName("prix en baisse et taux changé : la ligne reprend les deux")
    void prixEnBaisseEtTauxChange() {
        plaquettes.modifierPrix(new BigDecimal("15.00"));
        plaquettes.setTauxTva(new BigDecimal("6.00"));

        assertThat(panier.reprendreLesPrixDuCatalogue()).singleElement()
                .satisfies(revu -> assertThat(revu.nouveauTvac()).isEqualByComparingTo("15.90"));
        assertThat(panier.getLignes().get(0).getTauxTva()).isEqualByComparingTo("6.00");
    }

    @Test
    @DisplayName("ligne de commande : son prix ne se reprend plus, la facture le porte")
    void ligneDeCommandeFigee() {
        LignePanier ligne = panier.getLignes().get(0);
        new Commande("CMD-2026-0001", marie, new BigDecimal("20.00"), new BigDecimal("4.20"),
                new BigDecimal("24.20"), Instant.parse("2026-12-04T09:00:00Z")).reprendreLignes(panier.getLignes());
        plaquettes.modifierPrix(new BigDecimal("25.00"));

        assertThatThrownBy(ligne::reprendreLePrixDuCatalogue).isInstanceOf(IllegalStateException.class);
        assertThat(ligne.getPrixUnitaireHtva()).isEqualByComparingTo("20.00");
    }
}
