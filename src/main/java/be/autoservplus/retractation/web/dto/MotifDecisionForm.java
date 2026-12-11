package be.autoservplus.retractation.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Motif saisi par l'administrateur pour refuser une rétractation (F30).
 *
 * <p>Jumeau de {@code MotifForm} du module réservation, mais distinct de lui :
 * celui-la porte des messages français en dur, alors que tout cet écran passe par
 * l'i18n. Le réutiliser aurait fait apparaître deux phrases francaises dans un
 * formulaire néerlandais. C'est la seule raison de la duplication, et elle
 * disparaîtra quand les écrans plus anciens seront migrés.</p>
 *
 * <p>Le motif est <b>obligatoire</b> ici, à l'inverse de celui du membre : c'est le
 * professionnel qui doit se justifier quand il oppose une exception au droit de
 * rétractation, pas le consommateur quand il l'exerce. L'entité le refuse aussi,
 * le formulaire ne fait que rendre le message lisible avant d'y arriver.</p>
 */
public class MotifDecisionForm {

    @NotBlank(message = "{admin.retractations.validation.motif}")
    @Size(max = 1000, message = "{admin.retractations.validation.motif}")
    private String motif;

    public String getMotif() { return motif; }
    public void setMotif(String motif) { this.motif = motif; }
}
