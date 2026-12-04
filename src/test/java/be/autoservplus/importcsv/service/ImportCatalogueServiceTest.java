package be.autoservplus.importcsv.service;

import be.autoservplus.catalogue.repository.CategorieRepository;
import be.autoservplus.catalogue.repository.PieceRepository;
import be.autoservplus.catalogue.repository.PrestationRepository;
import be.autoservplus.catalogue.service.AdminCatalogueService;
import be.autoservplus.importcsv.service.dto.RapportImport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.MessageSource;
import org.springframework.dao.DataIntegrityViolationException;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Refus de la base pendant un import. La lecture borne les montants, si bien qu'aucun
 * fichier ne le provoque plus par ce chemin : le refus est donc simulé ici, au dépôt.
 */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
@DisplayName("Import du catalogue : refus de la base")
class ImportCatalogueServiceTest {

    private static final String PHRASE = "La base a refusé cette ligne.";

    @Mock private AdminCatalogueService catalogue;
    @Mock private PrestationRepository prestations;
    @Mock private PieceRepository pieces;
    @Mock private CategorieRepository categories;
    @Mock private MessageSource messages;

    @Test
    @DisplayName("la ligne refusée porte une phrase, le journal garde le message SQL, la lecture s'arrête")
    void refusDeLaBase(CapturedOutput journal) {
        when(prestations.findByCode(anyString())).thenThrow(new DataIntegrityViolationException(
                "could not execute statement [ERROR: numeric field overflow] [insert into service]"));
        when(messages.getMessage(eq("admin.import.erreur.refus-de-la-base"), any(), any())).thenReturn(PHRASE);
        ImportCatalogueService imports =
                new ImportCatalogueService(catalogue, prestations, pieces, categories, messages);
        byte[] fichier = ("categorie;code;libelle;description;prix_htva;taux_tva;duree_minutes\r\n"
                + "ENTRETIEN;A-1;Première;Desc;45,00;21,00;30\r\n"
                + "ENTRETIEN;A-2;Seconde;Desc;50,00;21,00;30\r\n").getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> imports.importerPrestations(fichier))
                .isInstanceOf(ImportRefuseException.class)
                .satisfies(e -> {
                    List<RapportImport.LigneEnErreur> erreurs = ((ImportRefuseException) e).rapport().erreurs();
                    // Une seule erreur, sur la ligne refusée : la suivante n'a pas été lue, elle
                    // aurait échoué à sa place sur une session condamnée.
                    assertThat(erreurs).containsExactly(new RapportImport.LigneEnErreur(2, PHRASE));
                });

        verify(prestations, times(1)).findByCode(anyString());
        // Le message SQL sert à celui qui lit le journal, pas au garage.
        assertThat(journal.getOut())
                .contains("ligne 2 refusée par la base", "numeric field overflow");
    }
}
