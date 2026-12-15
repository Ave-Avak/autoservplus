package be.autoservplus.api.service;

import be.autoservplus.api.domain.IdempotenceApi;
import be.autoservplus.api.repository.IdempotenceApiRepository;
import be.autoservplus.api.service.dto.ArticleEcrit;
import be.autoservplus.api.web.dto.ArticleEcriture;
import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.service.AdminCatalogueService;
import be.autoservplus.catalogue.service.CatalogueService;
import be.autoservplus.catalogue.service.DoublonCatalogueException;
import be.autoservplus.catalogue.service.dto.DonneesPiece;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Écriture des articles par l'API : idempotence et traduction des refus")
class EcritureArticlesServiceTest {

    private static final Instant MAINTENANT = Instant.parse("2026-12-03T09:00:00Z");
    private static final UUID CLEF = UUID.randomUUID();

    private AdminCatalogueService catalogue;
    private CatalogueService lecture;
    private IdempotenceApiRepository idempotences;
    private EcritureArticlesService service;
    private Piece plaquettes;

    @BeforeEach
    void preparer() {
        catalogue = mock(AdminCatalogueService.class);
        lecture = mock(CatalogueService.class);
        idempotences = mock(IdempotenceApiRepository.class);
        service = new EcritureArticlesService(catalogue, lecture, idempotences, new ObjectMapper(),
                Clock.fixed(MAINTENANT, ZoneOffset.UTC), mock(PlatformTransactionManager.class));
        plaquettes = new Piece(new Categorie("FREINS", "Freinage", Rayon.PIECES_AUTO), "BOSCH-1", "Plaquettes",
                new BigDecimal("39.90"));
        when(catalogue.creerPiece(any())).thenReturn(plaquettes);
    }

    private static ArticleEcriture demande(String libelle, BigDecimal tauxTva) {
        return new ArticleEcriture("BOSCH-1", libelle, null, "FREINS", "Bosch", new BigDecimal("39.90"), tauxTva, 4,
                null, new ArticleEcriture.Traduction("Remblokken", null), null);
    }

    @Test
    @DisplayName("sans clé d'idempotence, l'article est créé et rien n'est inscrit")
    void sansCle() {
        ArticleEcrit ecrit = service.creer(demande("Plaquettes", null), null, CLEF, Locale.FRENCH);

        assertThat(ecrit.rejoue()).isFalse();
        ArgumentCaptor<DonneesPiece> donnees = ArgumentCaptor.forClass(DonneesPiece.class);
        verify(catalogue).creerPiece(donnees.capture());
        assertThat(donnees.getValue().tauxTva()).isEqualByComparingTo("21");
        assertThat(donnees.getValue().seuilAlerte()).isZero();
        assertThat(donnees.getValue().actif()).isTrue();
        assertThat(donnees.getValue().traductions().getLibelleNl()).isEqualTo("Remblokken");
        verify(idempotences, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("première requête sous une clé d'idempotence : l'article créé est inscrit avec l'empreinte de la requête")
    void premiereRequete() {
        UUID cle = UUID.randomUUID();
        when(idempotences.findByClefReferenceAndCle(CLEF, cle)).thenReturn(Optional.empty());

        service.creer(demande("Plaquettes", null), cle, CLEF, Locale.FRENCH);

        ArgumentCaptor<IdempotenceApi> inscrite = ArgumentCaptor.forClass(IdempotenceApi.class);
        verify(idempotences).saveAndFlush(inscrite.capture());
        assertThat(inscrite.getValue().getReferenceRessource()).isEqualTo(plaquettes.getReference());
    }

    @Test
    @DisplayName("renvoi de la même requête : l'article déjà créé est rendu, rien n'est créé")
    void renvoi() {
        UUID cle = UUID.randomUUID();
        service.creer(demande("Plaquettes", null), cle, CLEF, Locale.FRENCH);
        ArgumentCaptor<IdempotenceApi> inscrite = ArgumentCaptor.forClass(IdempotenceApi.class);
        verify(idempotences).saveAndFlush(inscrite.capture());
        when(idempotences.findByClefReferenceAndCle(CLEF, cle)).thenReturn(Optional.of(inscrite.getValue()));
        when(lecture.pieceParReference(plaquettes.getReference())).thenReturn(plaquettes);

        ArticleEcrit renvoi = service.creer(demande("Plaquettes", null), cle, CLEF, Locale.FRENCH);

        assertThat(renvoi.rejoue()).isTrue();
        assertThat(renvoi.article().reference()).isEqualTo(plaquettes.getReference());
        verify(catalogue).creerPiece(any());
    }

    @Test
    @DisplayName("même clé d'idempotence, autre contenu : refus, rien n'est créé")
    void cleReutilisee() {
        UUID cle = UUID.randomUUID();
        when(idempotences.findByClefReferenceAndCle(CLEF, cle)).thenReturn(Optional.of(
                new IdempotenceApi(CLEF, cle, "0".repeat(64), UUID.randomUUID(), MAINTENANT)));

        assertThatThrownBy(() -> service.creer(demande("Disques", null), cle, CLEF, Locale.FRENCH))
                .isInstanceOf(RefusEcritureException.class);
        verify(catalogue, never()).creerPiece(any());
    }

    @Test
    @DisplayName("deux envois simultanés : celui qui perd l'insertion rend l'article de l'autre")
    void envoisSimultanes() {
        UUID cle = UUID.randomUUID();
        IdempotenceApi delAutre = new IdempotenceApi(CLEF, cle,
                ClefsApiService.empreinte(ecrire(demande("Plaquettes", null))), plaquettes.getReference(), MAINTENANT);
        when(idempotences.findByClefReferenceAndCle(CLEF, cle))
                .thenReturn(Optional.empty(), Optional.of(delAutre));
        when(idempotences.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("uq_idempotence_api"));
        when(lecture.pieceParReference(plaquettes.getReference())).thenReturn(plaquettes);

        assertThat(service.creer(demande("Plaquettes", null), cle, CLEF, Locale.FRENCH).rejoue()).isTrue();
    }

    @Test
    @DisplayName("création concurrente de la même référence, sans renvoi : doublon et non erreur du serveur")
    void referenceConcurrente() {
        when(catalogue.creerPiece(any())).thenThrow(new DataIntegrityViolationException(
                "duplicate key value violates unique constraint \"uq_piece_fabricant\""));

        assertThatThrownBy(() -> service.creer(demande("Plaquettes", null), null, CLEF, Locale.FRENCH))
                .isInstanceOf(DoublonCatalogueException.class);
    }

    @Test
    @DisplayName("catégorie inconnue ou taux de TVA non belge : refus d'écriture et non ressource introuvable")
    void refusDuCatalogue() {
        when(catalogue.creerPiece(any())).thenThrow(new RessourceIntrouvableException("Categorie", "FREINS"));
        assertThatThrownBy(() -> service.creer(demande("Plaquettes", null), null, CLEF, Locale.FRENCH))
                .isInstanceOf(RefusEcritureException.class);

        assertThatThrownBy(() -> service.creer(demande("Plaquettes", new BigDecimal("20")), null, CLEF, Locale.FRENCH))
                .isInstanceOf(RefusEcritureException.class).hasMessageContaining("TVA");
    }

    private static String ecrire(ArticleEcriture demande) {
        try {
            return new ObjectMapper().writeValueAsString(demande);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
