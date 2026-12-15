package be.autoservplus.support;

import be.autoservplus.identite.repository.UtilisateurRepository;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.repository.VehiculeRepository;
import be.autoservplus.vente.service.PanierService;

import java.util.Locale;
import java.util.UUID;

/**
 * Véhicule des prestations d'un panier de test (V84). Une commande de prestations ne se
 * conclut qu'avec un véhicule sur chaque ligne. Le choix est fait explicitement : un membre
 * partagé entre classes d'intégration peut avoir plusieurs véhicules selon l'ordre
 * d'exécution, et la désignation d'office ne vaut que pour un seul.
 */
public final class VehiculesDeTest {

    private VehiculesDeTest() {
    }

    /**
     * Désigne le premier véhicule du membre, créé s'il n'en a aucun, sur chaque prestation du
     * panier qui n'en a pas. À appeler sous l'identité du membre ({@code PanierService} est
     * réservé aux utilisateurs authentifiés).
     */
    public static void pourLesPrestationsDuPanier(String email, PanierService paniers,
                                                  VehiculeRepository vehicules,
                                                  UtilisateurRepository utilisateurs) {
        UUID vehicule = vehicules.findByMembre(email).stream().findFirst()
                .map(Vehicule::getReference)
                .orElseGet(() -> vehicules.save(new Vehicule(utilisateurs.findByEmail(email).orElseThrow(),
                        "VT" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT),
                        "Volkswagen", "Golf", Motorisation.DIESEL)).getReference());
        paniers.panierDuMembre(email).lignes().stream()
                .filter(ligne -> ligne.prestation() && ligne.vehicule() == null)
                .forEach(ligne -> paniers.choisirVehicule(email, ligne.id(), vehicule));
    }
}
