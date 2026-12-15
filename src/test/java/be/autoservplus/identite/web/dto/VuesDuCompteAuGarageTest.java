package be.autoservplus.identite.web.dto;

import be.autoservplus.identite.domain.EvenementSecuriteCompte;
import be.autoservplus.identite.domain.HistoriqueStatutUtilisateur;
import be.autoservplus.identite.domain.ModificationCompte;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Les trois journaux de la fiche d'un compte datent leurs lignes à l'heure du garage.
 * Formatés par la page dans le fuseau du serveur (UTC sous Docker), un événement de
 * 0 h 30 à Bruxelles était daté de la veille, et le journal des statuts s'affichait
 * même en ISO brut.
 */
@DisplayName("Journaux de la fiche d'un compte, à l'heure du garage")
class VuesDuCompteAuGarageTest {

    private static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");
    private static final Instant NUIT = Instant.parse("2026-12-10T23:30:00Z");
    private static final LocalDateTime A_BRUXELLES = LocalDateTime.of(2026, 12, 11, 0, 30);

    @Test
    @DisplayName("le journal des statuts")
    void journalDesStatuts() {
        HistoriqueStatutUtilisateur ligne = mock(HistoriqueStatutUtilisateur.class);
        when(ligne.getHorodatage()).thenReturn(NUIT);

        assertThat(EvenementStatutVue.de(ligne, BRUXELLES).horodatage()).isEqualTo(A_BRUXELLES);
    }

    @Test
    @DisplayName("le journal de sécurité")
    void journalDeSecurite() {
        EvenementSecuriteCompte evenement = mock(EvenementSecuriteCompte.class);
        when(evenement.getHorodatage()).thenReturn(NUIT);

        assertThat(EvenementSecuriteVue.de(evenement, BRUXELLES).horodatage()).isEqualTo(A_BRUXELLES);
    }

    @Test
    @DisplayName("l'historique des modifications")
    void historiqueDesModifications() {
        ModificationCompte modification = mock(ModificationCompte.class);
        when(modification.getHorodatage()).thenReturn(NUIT);

        assertThat(ModificationCompteVue.de(modification, BRUXELLES).horodatage()).isEqualTo(A_BRUXELLES);
    }
}
