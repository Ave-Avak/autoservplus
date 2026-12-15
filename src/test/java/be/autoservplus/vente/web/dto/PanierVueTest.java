package be.autoservplus.vente.web.dto;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.vente.domain.Panier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Vue du panier : adresse de la fiche de chaque ligne")
class PanierVueTest {

    private final Panier panier = new Panier(
            new Utilisateur("marie.dupont@demo.test", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE));

    private Piece produit(Categorie categorie, String code) {
        Piece piece = new Piece(categorie, code, "Article " + code, new BigDecimal("10.00"));
        piece.setQuantiteStock(5);
        return piece;
    }

    private String ficheDeLaSeuleLigne() {
        return PanierVue.de(panier).lignes().get(0).fiche();
    }

    @Test
    @DisplayName("une prestation mène à sa fiche sous /services, et non sous /pieces")
    void prestation() {
        Prestation vidange = new Prestation(new Categorie("ENT", "Entretien", TypeCategorie.SERVICE),
                "ENT-001", "Vidange", new BigDecimal("80.00"), 60);
        panier.ajouterService(vidange, 1);

        assertThat(ficheDeLaSeuleLigne()).isEqualTo("/services/" + vidange.getReference());
    }

    @Test
    @DisplayName("une pièce auto mène à sa fiche sous /pieces")
    void pieceAuto() {
        Piece plaquettes = produit(new Categorie("FRE", "Freinage", Rayon.PIECES_AUTO), "FRE-001");
        panier.ajouterPiece(plaquettes, 1);

        assertThat(ficheDeLaSeuleLigne()).isEqualTo("/pieces/" + plaquettes.getReference());
    }

    @Test
    @DisplayName("un accessoire mène à sa fiche sous /accessoires")
    void accessoire() {
        Piece tapis = produit(new Categorie("INT", "Intérieur", Rayon.ACCESSOIRES), "INT-001");
        panier.ajouterPiece(tapis, 1);

        assertThat(ficheDeLaSeuleLigne()).isEqualTo("/accessoires/" + tapis.getReference());
    }

    @Test
    @DisplayName("un produit d'entretien mène à sa fiche sous /entretien")
    void produitDEntretien() {
        Piece lave = produit(new Categorie("NET", "Nettoyage", Rayon.ENTRETIEN), "NET-001");
        panier.ajouterPiece(lave, 1);

        assertThat(ficheDeLaSeuleLigne()).isEqualTo("/entretien/" + lave.getReference());
    }

    @Test
    @DisplayName("un produit d'une catégorie sans rayon garde /pieces, que le catalogue redirige")
    void produitSansRayon() {
        Piece ampoule = produit(new Categorie("ECL", "Éclairage", TypeCategorie.PIECE), "ECL-001");
        panier.ajouterPiece(ampoule, 1);

        assertThat(ficheDeLaSeuleLigne()).isEqualTo("/pieces/" + ampoule.getReference());
    }
}
