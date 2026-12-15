package be.autoservplus.vente.web;

import be.autoservplus.support.SocleIntegration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Les envois du remboursement par virement (V1003), réservés au garage. Le balayage des routes
 * (NavigationEcransIT) ne classe que les GET : la page du virement d'une rétractation y figure,
 * les trois envois se vérifient ici, refusés au membre, renvoyés à la connexion pour l'anonyme.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Remboursement par virement : envois réservés au garage (intégration)")
class AccesDuVirementIT extends SocleIntegration {

    private static final String REF = UUID.randomUUID().toString();

    @Autowired private MockMvc mvc;

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/admin/commandes/%s/annuler/virement", "/admin/retractations/%s/virement",
            "/admin/paiements-a-rembourser/%s/virement"})
    @DisplayName("le membre est refusé, l'anonyme renvoyé à la connexion")
    void reserveAuGarage(String route) throws Exception {
        String adresse = route.formatted(REF);
        mvc.perform(post(adresse).with(user("membre.virement@exemple.be").roles("MEMBRE")).with(csrf())
                        .param("date", "2026-12-08").param("reference", "VIR-1").param("accord", "true")
                        .param("dateAccord", "2026-12-08"))
                .andExpect(status().isForbidden());
        mvc.perform(post(adresse).with(csrf())
                        .param("date", "2026-12-08").param("reference", "VIR-1").param("accord", "true")
                        .param("dateAccord", "2026-12-08"))
                .andExpect(redirectedUrlPattern("**/connexion"));
    }
}
