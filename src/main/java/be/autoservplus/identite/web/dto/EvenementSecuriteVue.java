package be.autoservplus.identite.web.dto;

import be.autoservplus.identite.domain.EvenementSecuriteCompte;
import be.autoservplus.identite.domain.TypeEvenementSecurite;
import be.autoservplus.identite.domain.Utilisateur;

import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Une ligne du journal de sécurité d'un compte. Même règle que
 * {@link EvenementStatutVue} pour l'auteur : son nom, jamais son adresse. Trois cas à
 * l'écran : le titulaire ({@code parTitulaire}), le système ({@code auteur} nul), ou un
 * autre compte nomme.
 */
public record EvenementSecuriteVue(LocalDateTime horodatage, TypeEvenementSecurite type,
                                   boolean parTitulaire, String auteur) {

    /** {@code zone} : fuseau du garage, celui où l'heure de l'événement se lit. */
    public static EvenementSecuriteVue de(EvenementSecuriteCompte evenement, ZoneId zone) {
        Utilisateur auteur = evenement.getAuteur();
        boolean parTitulaire = auteur != null
                && auteur.getId().equals(evenement.getUtilisateur().getId());
        return new EvenementSecuriteVue(
                LocalDateTime.ofInstant(evenement.getHorodatage(), zone),
                evenement.getType(),
                parTitulaire,
                auteur == null || parTitulaire ? null : auteur.nomComplet());
    }
}
