package be.autoservplus.rgpd.service;

import be.autoservplus.common.exception.RegleMetierException;

/**
 * La seconde confirmation de la suppression de compte n'a pas été saisie (F23).
 *
 * <p>Le mot de passe prouve l'identité. Il ne prouve pas l'intention. Une session
 * ouverte sur un poste laissé sans surveillance suffit à un clic, et la suppression
 * est irréversible : les documents comptables sont conservés mais le compte ne
 * revient pas. Recopier un mot exact demande un geste délibéré que ni un clic
 * accidentel ni un formulaire pré-rempli ne produisent.</p>
 *
 * <p>Pas de code RM : la garde vient de la fonctionnalité F23, pas d'une règle
 * numérotée du CdC, même raisonnement que {@link ReauthentificationEchoueeException}.</p>
 */
public class ConfirmationSuppressionInvalideException extends RegleMetierException {

    public ConfirmationSuppressionInvalideException() {
        super("Confirmation absente ou incorrecte : aucun compte n a ete supprime.");
    }
}
