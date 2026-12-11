package be.autoservplus.identite.web.dto;

import be.autoservplus.identite.service.PolitiqueMotDePasse;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * Applique {@link MotDePasseSolide} en déléguant à {@link PolitiqueMotDePasse}, que les
 * services appellent aussi : une seule règle, deux points d'application.
 *
 * <p><b>Un seul message pour les refus qui renseigneraient un attaquant.</b> Longueur
 * insuffisante, mot de passe fréquent ou apparu dans une fuite : l'utilisateur lit la
 * même phrase. Distinguer les cas apprendrait qu'une chaîne donnée figure dans une fuite
 * connue. Le dépassement de longueur, lui, a son propre message : il n'apprend rien, et
 * « trop court ou compromis » serait incompréhensible pour une phrase trop longue.</p>
 *
 * <p>Le champ vide n'est pas traité ici : {@code @NotBlank} s'en charge, et rendre
 * deux messages pour une seule saisie manquante embrouillerait la page.</p>
 */
public class ValidateurMotDePasseSolide
        implements ConstraintValidator<MotDePasseSolide, String> {

    private final PolitiqueMotDePasse politique;

    public ValidateurMotDePasseSolide(PolitiqueMotDePasse politique) {
        this.politique = politique;
    }

    @Override
    public boolean isValid(String motDePasse, ConstraintValidatorContext contexte) {
        if (motDePasse == null || motDePasse.isBlank()) {
            return true;
        }
        return switch (politique.evaluer(motDePasse)) {
            case CONFORME -> true;
            case REFUSE -> false;
            case TROP_LONG -> {
                contexte.disableDefaultConstraintViolation();
                contexte.buildConstraintViolationWithTemplate("{validation.motDePasse.tropLong}")
                        .addConstraintViolation();
                yield false;
            }
        };
    }
}
