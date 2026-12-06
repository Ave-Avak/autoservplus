package be.autoservplus.vente.service;

import be.autoservplus.vente.domain.Commande;
import be.autoservplus.vente.domain.Paiement;
import be.autoservplus.vente.domain.StatutCommande;
import be.autoservplus.vente.domain.StatutPaiement;
import be.autoservplus.vente.repository.CommandeRepository;
import be.autoservplus.vente.repository.PaiementRepository;
import be.autoservplus.vente.repository.PanierRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Une seule commande attend son paiement par client. Avant qu'une nouvelle soit conclue, ce
 * composant relit chez le prestataire les tentatives de la précédente, hors de toute
 * transaction comme {@code ExpirationCommandesJob} : une lecture réseau ne tient pas un verrou
 * de la base.
 *
 * <p>Payée entre-temps, la précédente ne gêne plus. Paiement encore ouvert : la nouvelle est
 * refusée, un paiement commencé n'est jamais coupé. Prestataire injoignable : refusée aussi,
 * l'état du paiement étant inconnu. Sinon la précédente, sans paiement ouvert, sera annulée
 * dans la transaction qui crée la nouvelle ({@code CommandeService.passerCommande}), ses
 * créneaux libérés.</p>
 *
 * <p>Pourquoi une seule : le client qui croyait sa première commande perdue pouvait payer deux
 * fois la même prestation, et celui qui rechoisissait son propre créneau le trouvait retenu par
 * une commande qu'il avait abandonnée.</p>
 */
@Component
public class UneCommandeEnAttente {

    private static final Set<StatutPaiement> OUVERTS = EnumSet.of(StatutPaiement.INITIE, StatutPaiement.EN_COURS);

    private final PanierRepository paniers;
    private final CommandeRepository commandes;
    private final PaiementRepository paiements;
    private final PrestatairePaiement prestataire;
    private final PaiementService paiementService;
    private final TransactionOperations transaction;

    public UneCommandeEnAttente(PanierRepository paniers, CommandeRepository commandes, PaiementRepository paiements,
                                PrestatairePaiement prestataire, PaiementService paiementService,
                                TransactionOperations transaction) {
        this.paniers = paniers;
        this.commandes = commandes;
        this.paiements = paiements;
        this.prestataire = prestataire;
        this.paiementService = paiementService;
        this.transaction = transaction;
    }

    /** La commande qui attend son paiement, et ses tentatives parties chez le prestataire. */
    private record EnAttente(String numero, UUID reference, List<String> tentatives) {
    }

    /**
     * Vérifie, avant une nouvelle commande du client, que la précédente peut être annulée.
     *
     * @return numéro de la commande qui sera annulée par la nouvelle, vide s'il n'y en a pas
     * @throws CommandeEnAttenteException paiement ouvert, ou prestataire injoignable
     */
    public Optional<String> verifierAvantUneNouvelle(String email) {
        // Panier vide : second envoi d'un double clic, que le contrôleur mène au paiement de la
        // commande que le premier envoi vient de créer. Rien à vérifier.
        boolean panierVide = Boolean.TRUE.equals(transaction.execute(statut -> paniers.findByMembreEmail(email)
                .map(panier -> panier.estVide()).orElse(true)));
        if (panierVide) {
            return Optional.empty();
        }
        Optional<EnAttente> enAttente = transaction.execute(statut -> commandes.historiqueDuMembre(email).stream()
                .filter(c -> c.getStatut() == StatutCommande.EN_ATTENTE_PAIEMENT)
                .findFirst()
                .map(c -> new EnAttente(c.getNumero(), c.getReference(), tentativesParties(c))));
        if (enAttente == null || enAttente.isEmpty()) {
            return Optional.empty();
        }
        EnAttente commande = enAttente.get();
        for (String tentative : commande.tentatives()) {
            EtatPaiement etat;
            try {
                etat = prestataire.lireEtat(tentative);
            } catch (PrestataireIndisponibleException panne) {
                throw new CommandeEnAttenteException(commande.numero(), commande.reference(), true);
            }
            paiementService.constater(tentative, etat);
            if (etat.statut() == StatutPaiement.REUSSI) {
                // Payée à l'instant : elle n'attend plus, la nouvelle commande est libre.
                return Optional.empty();
            }
            if (etat.statut() == StatutPaiement.INITIE || etat.statut() == StatutPaiement.EN_COURS) {
                throw new CommandeEnAttenteException(commande.numero(), commande.reference(), false);
            }
        }
        return Optional.of(commande.numero());
    }

    private List<String> tentativesParties(Commande commande) {
        return paiements.findByCommandeAndStatutIn(commande, OUVERTS).stream()
                .map(Paiement::getReferenceMollie)
                .filter(reference -> reference != null && !reference.isBlank())
                .toList();
    }
}
