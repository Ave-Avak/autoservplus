package be.autoservplus.intervention.service;

import be.autoservplus.catalogue.domain.ChoixPieces;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.facturation.domain.Facture;
import be.autoservplus.facturation.service.FactureService;
import be.autoservplus.facturation.service.dto.DocumentFacture;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.intervention.domain.Intervention;
import be.autoservplus.intervention.domain.LigneIntervention;
import be.autoservplus.intervention.repository.InterventionRepository;
import be.autoservplus.intervention.service.dto.DocumentCloture;
import be.autoservplus.reservation.domain.Vehicule;
import org.springframework.context.MessageSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Document de fin de travaux d'un dossier clos : à qui il se délivre, et de quoi il est fait.
 *
 * <p>Le PDF n'est pas archivé, contrairement à celui d'une facture : il se recompose à
 * chaque demande. Ce qui doit rester ce qu'il était à la clôture, la plaque, le numéro de
 * châssis et le kilométrage relevé, est figé sur le dossier. Le reste, le nom et l'adresse
 * du client, se lit du compte : ce document n'est pas une pièce comptable.</p>
 *
 * <p>Il ne se délivre que pour un dossier clos qui porte ses trois mentions. Après
 * l'effacement du compte du titulaire, elles sont vidées avec le véhicule et le document
 * n'existe plus, même pour le garage.</p>
 */
@Service
@Transactional(readOnly = true)
public class DocumentClotureService {

    /** Un document prêt à être servi ou joint. */
    public record DocumentRemis(String nomFichier, byte[] pdf) {
    }

    private final InterventionService dossiers;
    private final InterventionRepository interventions;
    private final FactureService factures;
    private final GenerateurPdfCloture generateur;
    private final MessageSource messages;

    public DocumentClotureService(InterventionService dossiers, InterventionRepository interventions,
                                  FactureService factures, GenerateurPdfCloture generateur,
                                  MessageSource messages) {
        this.dossiers = dossiers;
        this.interventions = interventions;
        this.factures = factures;
        this.generateur = generateur;
        this.messages = messages;
    }

    /**
     * Document du titulaire. Une intervention d'autrui répond comme une référence inconnue,
     * et un dossier sans document aussi : la réponse ne dit pas lequel des deux.
     *
     * @throws RessourceIntrouvableException dossier inconnu, d'autrui, ou sans document
     */
    @PreAuthorize("isAuthenticated()")
    public DocumentRemis pourLeTitulaire(UUID reference, String email) {
        dossiers.exigerTitulaire(reference, email);
        return pour(reference);
    }

    /** Document servi au garage, pour le remettre au comptoir. */
    @PreAuthorize("hasRole('ADMINISTRATEUR')")
    public DocumentRemis pourLeGarage(UUID reference) {
        return pour(reference);
    }

    /** Le dossier a-t-il un document à délivrer ? Sert aux écrans, pour ne montrer le lien que s'il aboutit. */
    public boolean existe(UUID reference) {
        return interventions.findByReference(reference).filter(Intervention::porteSonDocumentDeCloture).isPresent();
    }

    /**
     * Document d'un dossier déjà chargé, pour le courriel de fin de travaux. Vide quand le
     * dossier ne porte pas ses trois mentions.
     */
    public Optional<DocumentRemis> de(Intervention intervention) {
        if (!intervention.porteSonDocumentDeCloture() || intervention.titulaire() == null) {
            return Optional.empty();
        }
        DocumentCloture document = documentDe(intervention);
        return Optional.of(new DocumentRemis(
                messages.getMessage("cloture.fichier", new Object[]{intervention.getNumero()}, document.locale()),
                generateur.engendrer(document)));
    }

    private DocumentRemis pour(UUID reference) {
        return interventions.findByReference(reference)
                .flatMap(this::de)
                .orElseThrow(() -> new RessourceIntrouvableException("Document de fin de travaux", reference));
    }

    private DocumentCloture documentDe(Intervention intervention) {
        Locale langue = Locale.forLanguageTag(intervention.getLangueDocument().name());
        Utilisateur titulaire = intervention.titulaire();
        Vehicule vehicule = intervention.getVehicule();
        return new DocumentCloture(
                intervention.getNumero(),
                intervention.getFinReelle(),
                new DocumentFacture.ClientFacture(titulaire.nomComplet(messages, langue), titulaire.getRue(),
                        titulaire.getNumeroRue(), titulaire.getCodePostal(), titulaire.getLocalite(),
                        titulaire.getPays()),
                vehicule.getMarque() + " " + vehicule.getModele(),
                new DocumentFacture.VehiculeDuDocument(intervention.getPlaqueCloture(),
                        intervention.getChassisCloture(), intervention.getKilometrageReleve()),
                intervention.getLignes().stream()
                        .filter(LigneIntervention::estFacturable)
                        .map(ligne -> new DocumentCloture.Travail(ligne.getLibelleFige(),
                                FormatageQuantite.lisible(ligne.getQuantite(), ligne.getUnite(), langue),
                                ChoixPieces.cleMentionDe(ligne.getChoixPieces())))
                        .toList(),
                intervention.getCommande() == null ? null
                        : factures.factureDe(intervention.getCommande().getReference()).map(this::citer).orElse(null),
                factures.factureDe(intervention).map(this::citer).orElse(null),
                langue);
    }

    private DocumentCloture.FactureCitee citer(Facture facture) {
        return new DocumentCloture.FactureCitee(facture.getNumero(), facture.getDateEmission());
    }
}
