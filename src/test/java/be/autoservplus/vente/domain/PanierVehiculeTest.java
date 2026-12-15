package be.autoservplus.vente.domain;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Vehicule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Véhicule d'une prestation au panier (V84) : une prestation vise un véhicule une seule fois,
 * le véhicule appartient au titulaire du panier, et une prestation sans véhicule actif bloque
 * la conclusion.
 */
@DisplayName("Panier : véhicule d'une prestation (V84)")
class PanierVehiculeTest {

    private Utilisateur marie;
    private Panier panier;
    private Prestation vidange;
    private Vehicule golf;
    private Vehicule polo;

    @BeforeEach
    void setUp() {
        marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        panier = new Panier(marie);
        vidange = new Prestation(new Categorie("ENTRETIEN", "Entretien", TypeCategorie.SERVICE), "VID-01",
                "Vidange", new BigDecimal("45.00"), 30);
        golf = vehicule(marie, 1L, "1-ABC-123");
        polo = vehicule(marie, 2L, "1-ABC-124");
    }

    private static Vehicule vehicule(Utilisateur membre, long id, String plaque) {
        Vehicule vehicule = new Vehicule(membre, plaque, "Volkswagen", "Golf", Motorisation.DIESEL);
        ReflectionTestUtils.setField(vehicule, "id", id);
        return vehicule;
    }

    private LignePanier ajouter(Vehicule vehicule, long idLigne) {
        LignePanier ligne = panier.ajouterService(vidange, 1, null, vehicule);
        ReflectionTestUtils.setField(ligne, "id", idLigne);
        return ligne;
    }

    @Test
    @DisplayName("la même prestation pour deux véhicules fait deux lignes")
    void deuxVehiculesDeuxLignes() {
        ajouter(golf, 10L);
        ajouter(polo, 11L);

        assertThat(panier.getLignes()).extracting(LignePanier::getVehiculeId).containsExactly(1L, 2L);
        assertThat(panier.quantitePour(vidange)).isEqualTo(2);
    }

    @Test
    @DisplayName("la même prestation deux fois pour le même véhicule, ou deux fois sans véhicule : refusée")
    void memeVehiculeRefuse() {
        ajouter(golf, 10L);
        assertThatThrownBy(() -> panier.ajouterService(vidange, 1, null, golf))
                .isInstanceOf(PrestationUniqueAuPanierException.class);

        ajouter(null, 11L);
        assertThatThrownBy(() -> panier.ajouterService(vidange, 1, null, null))
                .isInstanceOf(PrestationUniqueAuPanierException.class);
    }

    @Test
    @DisplayName("choisir sur une ligne le véhicule qu'une autre ligne de la même prestation vise déjà : refusé")
    void choixDejaPrisRefuse() {
        ajouter(golf, 10L);
        LignePanier seconde = ajouter(null, 11L);

        assertThatThrownBy(() -> panier.choisirVehicule(11L, golf))
                .isInstanceOf(PrestationUniqueAuPanierException.class);
        assertThat(seconde.getVehiculeId()).isNull();

        assertThat(panier.choisirVehicule(11L, polo)).isTrue();
        assertThat(seconde.getVehiculeId()).isEqualTo(2L);
        // Rechoisir le même véhicule sur sa propre ligne n'est pas un doublon.
        assertThat(panier.choisirVehicule(11L, polo)).isTrue();
    }

    @Test
    @DisplayName("véhicule d'un autre membre : refusé à l'ajout comme au choix")
    void vehiculeDAutrui() {
        Utilisateur jean = new Utilisateur("jean@exemple.be", "$2a$12$h", "Martin", "Jean", TypeUtilisateur.MEMBRE);
        Vehicule clio = vehicule(jean, 3L, "1-ABC-125");
        ajouter(null, 10L);

        assertThatThrownBy(() -> panier.choisirVehicule(10L, clio)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> panier.ajouterService(vidange, 1, null, clio))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("ligne inconnue : rien n'est choisi")
    void ligneInconnue() {
        assertThat(panier.choisirVehicule(99L, golf)).isFalse();
    }

    @Test
    @DisplayName("sans véhicule, ou avec un véhicule retiré du parc : la prestation attend son véhicule")
    void prestationsSansVehicule() {
        ajouter(golf, 10L);
        ajouter(polo, 11L);

        assertThat(panier.prestationsSansVehicule(Set.of(1L, 2L))).isEmpty();
        assertThat(panier.prestationsSansVehicule(Set.of(1L))).extracting(LignePanier::getVehiculeId)
                .containsExactly(2L);
    }

    private Commande commande() {
        return new Commande("CMD-2026-0001", marie, new BigDecimal("90.00"), new BigDecimal("18.90"),
                new BigDecimal("108.90"), Instant.parse("2026-09-14T09:00:00Z"));
    }

    @Test
    @DisplayName("à la conclusion, chaque prestation fige la plaque et le châssis de son véhicule (V89_1)")
    void vehiculeFigeALaConclusion() {
        LignePanier pourLaGolf = ajouter(golf, 10L);
        LignePanier pourLaPolo = ajouter(polo, 11L);
        // Au panier, rien n'est figé : le membre peut encore changer de véhicule.
        assertThat(pourLaGolf.getVehiculeFige()).isEmpty();

        commande().reprendreLignes(panier.getLignes(), Map.of(
                1L, new VehiculeDesigne("1-ABC-123", "WVWZZZ1KZAW000001"),
                2L, new VehiculeDesigne("1-ABC-124", null)));

        assertThat(pourLaGolf.getVehiculeFige()).contains(new VehiculeDesigne("1-ABC-123", "WVWZZZ1KZAW000001"));
        assertThat(pourLaPolo.getVehiculeFige()).contains(new VehiculeDesigne("1-ABC-124", null));
    }

    @Test
    @DisplayName("véhicule désigné inconnu à la conclusion : refusé, la ligne reste au panier")
    void vehiculeInconnuALaConclusion() {
        LignePanier ligne = ajouter(golf, 10L);

        assertThatThrownBy(() -> commande().reprendreLignes(panier.getLignes(), Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Vidange");

        assertThat(ligne.getCommande()).isNull();
        assertThat(ligne.getPanier()).isSameAs(panier);
        assertThat(ligne.getVehiculeFige()).isEmpty();
    }
}
