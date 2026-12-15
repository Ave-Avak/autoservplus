package be.autoservplus.api.securite;

import be.autoservplus.api.domain.PorteeClefApi;
import be.autoservplus.common.debit.PlafondDepasseException;
import be.autoservplus.common.debit.PlafondsRequetes;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Filtre de clé de l'API : en-tête Authorization seul, refus, quota, journaux")
class FiltreClefApiTest {

    private static final String CLEF = "asp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8S9t0U1v";
    private static final ClefReconnue RECONNUE = new ClefReconnue(UUID.randomUUID(), CLEF.substring(0, 12),
            Set.of(PorteeClefApi.ECRITURE), 60);

    private ReconnaissanceClefsApi clefs;
    private QuotaClefsApi quota;
    private PlafondsRequetes plafonds;
    private FiltreClefApi filtre;
    private ListAppender<ILoggingEvent> journal;
    private Logger racine;

    private final AtomicBoolean suite = new AtomicBoolean();
    private final AtomicReference<Authentication> identiteVue = new AtomicReference<>();
    private final FilterChain chaine = (requete, reponse) -> {
        suite.set(true);
        identiteVue.set(SecurityContextHolder.getContext().getAuthentication());
    };

    @BeforeEach
    void preparer() {
        clefs = mock(ReconnaissanceClefsApi.class);
        quota = mock(QuotaClefsApi.class);
        plafonds = mock(PlafondsRequetes.class);
        when(clefs.reconnaitre(CLEF)).thenReturn(Optional.of(RECONNUE));
        filtre = new FiltreClefApi(clefs, quota, plafonds);

        // Tout ce que le projet journalise, au niveau le plus bavard.
        racine = (Logger) LoggerFactory.getLogger("be.autoservplus");
        racine.setLevel(Level.TRACE);
        journal = new ListAppender<>();
        journal.start();
        racine.addAppender(journal);
    }

    @AfterEach
    void nettoyer() {
        racine.detachAppender(journal);
        racine.setLevel(null);
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest ecriture() {
        MockHttpServletRequest requete = new MockHttpServletRequest("POST", "/api/v1/articles");
        requete.setRemoteAddr("203.0.113.7");
        return requete;
    }

    private MockHttpServletResponse filtrer(MockHttpServletRequest requete) throws Exception {
        MockHttpServletResponse reponse = new MockHttpServletResponse();
        filtre.doFilter(requete, reponse, chaine);
        return reponse;
    }

    @Test
    @DisplayName("sans en-tête, la requête continue en anonyme et aucune clé n'est cherchée")
    void sansEnTete() throws Exception {
        MockHttpServletResponse reponse = filtrer(ecriture());

        assertThat(suite).isTrue();
        assertThat(identiteVue.get()).isNull();
        assertThat(reponse.getStatus()).isEqualTo(200);
        verifyNoInteractions(clefs, quota, plafonds);
    }

    @Test
    @DisplayName("une clé reconnue authentifie la requête avec ses portées, sans rôle, et consomme son quota")
    void clefReconnue() throws Exception {
        MockHttpServletRequest requete = ecriture();
        requete.addHeader("Authorization", "Bearer " + CLEF);

        filtrer(requete);

        assertThat(suite).isTrue();
        assertThat(identiteVue.get()).isInstanceOf(AuthentificationClefApi.class);
        assertThat(identiteVue.get().getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly("PORTEE_ECRITURE");
        assertThat(identiteVue.get().getName()).isEqualTo("clef-api:" + CLEF.substring(0, 12));
        assertThat(identiteVue.get().getCredentials()).isNull();
        verify(quota).consommer(RECONNUE);
    }

    @Test
    @DisplayName("le schéma Bearer se lit sans la casse")
    void schemaSansCasse() throws Exception {
        MockHttpServletRequest requete = ecriture();
        requete.addHeader("Authorization", "bearer " + CLEF);

        filtrer(requete);

        assertThat(identiteVue.get()).isInstanceOf(AuthentificationClefApi.class);
    }

    @Test
    @DisplayName("une clé inconnue ou révoquée reçoit 401 invalid_token, et le refus est compté par adresse IP")
    void clefRefusee() throws Exception {
        when(clefs.reconnaitre(anyString())).thenReturn(Optional.empty());
        MockHttpServletRequest requete = ecriture();
        requete.addHeader("Authorization", "Bearer " + CLEF);

        MockHttpServletResponse reponse = filtrer(requete);

        assertThat(suite).isFalse();
        assertThat(reponse.getStatus()).isEqualTo(401);
        assertThat(reponse.getHeader("WWW-Authenticate")).isEqualTo("Bearer error=\"invalid_token\"");
        assertThat(reponse.getContentType()).startsWith("application/problem+json");
        assertThat(reponse.getContentAsString()).startsWith(
                "{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,\"detail\":\"");
        verify(plafonds).consommer(FiltreClefApi.SURFACE_REFUS, "ip:203.0.113.7");
        verifyNoInteractions(quota);
    }

    @Test
    @DisplayName("un autre schéma que Bearer, ou un en-tête mal formé, reçoit 401 sans lecture de clé")
    void autreSchema() throws Exception {
        for (String enTete : new String[]{"Basic dXNlcjpwYXNz", "Bearer", "Bearer a b", CLEF}) {
            MockHttpServletRequest requete = ecriture();
            requete.addHeader("Authorization", enTete);

            assertThat(filtrer(requete).getStatus()).as(enTete).isEqualTo(401);
        }
        assertThat(suite).isFalse();
        verify(clefs, never()).reconnaitre(anyString());
    }

    @Test
    @DisplayName("une clé dans l'adresse, dans access_token ou dans un corps de formulaire est refusée en 400, même avec un en-tête valide")
    void clefHorsEnTete() throws Exception {
        MockHttpServletRequest dansLAdresse = ecriture();
        dansLAdresse.setQueryString("cle=" + CLEF);
        dansLAdresse.addHeader("Authorization", "Bearer " + CLEF);

        MockHttpServletRequest parametreNorme = ecriture();
        parametreNorme.setParameter("access_token", "autre-chose");

        MockHttpServletRequest corpsDeFormulaire = ecriture();
        corpsDeFormulaire.setContentType("application/x-www-form-urlencoded");
        corpsDeFormulaire.setParameter("jeton", CLEF);

        for (MockHttpServletRequest requete : new MockHttpServletRequest[]{
                dansLAdresse, parametreNorme, corpsDeFormulaire}) {
            MockHttpServletResponse reponse = filtrer(requete);

            assertThat(reponse.getStatus()).isEqualTo(400);
            assertThat(reponse.getHeader("WWW-Authenticate")).isEqualTo("Bearer error=\"invalid_request\"");
        }
        assertThat(suite).isFalse();
        verifyNoInteractions(clefs, quota);
    }

    @Test
    @DisplayName("quota de la clé épuisé : 429 et Retry-After, la requête ne continue pas")
    void quotaEpuise() throws Exception {
        doThrow(new PlafondDepasseException("clef-api", Duration.ofMillis(16_200))).when(quota).consommer(RECONNUE);
        MockHttpServletRequest requete = ecriture();
        requete.addHeader("Authorization", "Bearer " + CLEF);

        MockHttpServletResponse reponse = filtrer(requete);

        assertThat(suite).isFalse();
        assertThat(reponse.getStatus()).isEqualTo(429);
        assertThat(reponse.getHeader("Retry-After")).isEqualTo("17");
    }

    @Test
    @DisplayName("trop de clés refusées depuis une adresse : 429 au lieu d'une lecture de plus")
    void tropDeRefus() throws Exception {
        when(clefs.reconnaitre(anyString())).thenReturn(Optional.empty());
        doThrow(new PlafondDepasseException(FiltreClefApi.SURFACE_REFUS, Duration.ofSeconds(30)))
                .when(plafonds).consommer(eq(FiltreClefApi.SURFACE_REFUS), any());
        MockHttpServletRequest requete = ecriture();
        requete.addHeader("Authorization", "Bearer " + CLEF);

        MockHttpServletResponse reponse = filtrer(requete);

        assertThat(reponse.getStatus()).isEqualTo(429);
        assertThat(reponse.getHeader("Retry-After")).isEqualTo("30");
    }

    @Test
    @DisplayName("ni la clé ni l'en-tête Authorization n'entrent dans un journal, au niveau TRACE compris")
    void rienDeLaClefAuJournal() throws Exception {
        MockHttpServletRequest acceptee = ecriture();
        acceptee.addHeader("Authorization", "Bearer " + CLEF);
        filtrer(acceptee);

        when(clefs.reconnaitre(anyString())).thenReturn(Optional.empty());
        MockHttpServletRequest refusee = ecriture();
        refusee.addHeader("Authorization", "Bearer " + CLEF);
        filtrer(refusee);

        MockHttpServletRequest dansLAdresse = ecriture();
        dansLAdresse.setQueryString("cle=" + CLEF);
        filtrer(dansLAdresse);

        assertThat(journal.list).isNotEmpty();
        String secret = CLEF.substring(12);
        assertThat(journal.list).allSatisfy(evenement -> assertThat(evenement.getFormattedMessage())
                .doesNotContain(secret).doesNotContainIgnoringCase("bearer"));
    }
}
