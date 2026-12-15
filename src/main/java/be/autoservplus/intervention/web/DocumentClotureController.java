package be.autoservplus.intervention.web;

import be.autoservplus.common.debit.Plafonne;
import be.autoservplus.intervention.service.DocumentClotureService;
import be.autoservplus.intervention.service.DocumentClotureService.DocumentRemis;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Téléchargement du document de fin de travaux d'un dossier clos, par son titulaire et
 * par le garage.
 *
 * <p>Les deux routes vivent sous des préfixes déjà gardés : {@code /mes-interventions}
 * demande une connexion aboutie, {@code /admin} le rôle d'administrateur. L'appartenance
 * se vérifie au service, et le dossier d'autrui répond 404 comme une référence inconnue,
 * pour ne pas confirmer qu'il existe.</p>
 */
@Controller
public class DocumentClotureController {

    private final DocumentClotureService documents;

    public DocumentClotureController(DocumentClotureService documents) {
        this.documents = documents;
    }

    @Plafonne("pdf")
    @GetMapping("/mes-interventions/{reference}/document-de-cloture.pdf")
    public ResponseEntity<byte[]> pourLeTitulaire(@AuthenticationPrincipal UserDetails membre,
                                                  @PathVariable UUID reference) {
        return servir(documents.pourLeTitulaire(reference, membre.getUsername()));
    }

    @GetMapping("/admin/interventions/{reference}/document-de-cloture.pdf")
    public ResponseEntity<byte[]> pourLeGarage(@PathVariable UUID reference) {
        return servir(documents.pourLeGarage(reference));
    }

    /** Ouvert dans le navigateur, sous le nom proposé à l'enregistrement. */
    private static ResponseEntity<byte[]> servir(DocumentRemis document) {
        ContentDisposition disposition = ContentDisposition.inline()
                .filename(document.nomFichier(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                // Document nominatif : aucun cache partagé ne doit le conserver.
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(document.pdf());
    }
}
