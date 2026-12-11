package be.autoservplus.identite.web.dto;

import be.autoservplus.identite.domain.EvenementSecuriteCompte;
import be.autoservplus.identite.domain.TypeEvenementSecurite;
import be.autoservplus.identite.domain.Utilisateur;

import java.time.Instant;

/**
 * Une ligne du journal de sécurité d'un compte. Même règle que
 * {@link EvenementStatutVue} pour l'auteur : son nom, jamais son adresse. Trois cas à
 * l'écran : le titulaire ({@code parTitulaire}), le système ({@code auteur} nul), ou un
 * autre compte nomme.
 */
public record EvenementSecuriteVue(Instant horodatage, TypeEvenementSecurite type,
                                   boolean parTitulaire, String auteur) {

    public static EvenementSecuriteVue de(EvenementSecuriteCompte evenement) {
        Utilisateur auteur = evenement.getAuteur();
        boolean parTitulaire = auteur != null
                && auteur.getId().equals(evenement.getUtilisateur().getId());
        return new EvenementSecuriteVue(
                evenement.getHorodatage(),
                evenement.getType(),
                parTitulaire,
                auteur == null || parTitulaire ? null : auteur.nomComplet());
    }
}
