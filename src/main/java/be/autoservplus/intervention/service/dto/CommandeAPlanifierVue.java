package be.autoservplus.intervention.service.dto;

import be.autoservplus.catalogue.service.dto.PrestationRetenueVue;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Une commande de services payée en attente d'ouverture de dossier d'atelier (F12-b).
 *
 * @param vehicules parc du client au moment de l'affichage : le garage doit dire sur
 *                  quel véhicule il travaille, la colonne {@code vehicule_id} de
 *                  l'intervention étant {@code NOT NULL} et une prestation achetée en
 *                  ligne n'étant rattachée à aucun véhicule
 * @param lignes    les mêmes prestations avec la mention du choix des pièces, pour le détail
 */
public record CommandeAPlanifierVue(
        UUID reference,
        String numero,
        LocalDateTime date,
        String client,
        List<String> prestations,
        List<PrestationRetenueVue> lignes,
        List<VehiculeChoisissable> vehicules,
        boolean dejaPlanifiee,
        String numeroIntervention,
        UUID referenceIntervention,
        /** Véhicule désigné par toutes les prestations, nul si une ligne n'en a pas ou s'ils diffèrent. */
        UUID vehiculeDesLignes,
        /** Les prestations portent sur plusieurs véhicules : un rendez-vous par véhicule, pas de dossier unique. */
        boolean plusieursVehicules,
        boolean renonciationVi53,
        LocalDate executionPermiseLe,
        List<ObjetLie> rendezVous,
        List<ObjetLie> dossiers,
        /** Une prestation attend encore son rendez-vous : la liste le dit et mène à la commande. */
        boolean resteAPlanifier,
        /**
         * Le client avait choisi un créneau, qui n'a pas pu devenir son rendez-vous au paiement
         * (V993) : le garage le voit dans la liste, le client par sa notification.
         */
        boolean creneauChoisiPerdu) {

    /** Libellé du véhicule désigné par toutes les prestations, nul sans lui. */
    public String libelleVehiculeDesLignes() {
        return vehicules.stream().filter(v -> v.reference().equals(vehiculeDesLignes))
                .map(VehiculeChoisissable::libelle).findFirst().orElse(null);
    }

    /**
     * Rendez-vous ou dossier qui exécute la commande, cliquable vers sa page (règle des
     * références cliquables).
     *
     * @param statut nom du statut, traduit par l'écran
     */
    public record ObjetLie(UUID reference, String numero, LocalDateTime date, String statut) {
    }

    /** Le client n'a aucun véhicule enregistré : rien à proposer au garage. */
    public boolean sansVehicule() {
        return vehicules.isEmpty();
    }

    public record VehiculeChoisissable(UUID reference, String libelle) {
    }
}
