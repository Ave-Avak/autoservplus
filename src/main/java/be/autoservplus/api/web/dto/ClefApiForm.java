package be.autoservplus.api.web.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class ClefApiForm {

    @NotBlank(message = "{admin.cles-api.validation.libelle}")
    @Size(max = 120, message = "{admin.cles-api.validation.libelle}")
    private String libelle;

    private boolean ecriture;

    private boolean suppression;

    /** Une clé sans portée n'ouvrirait rien : la base la refuserait (V85). */
    @AssertTrue(message = "{admin.cles-api.validation.portee}")
    public boolean isAuMoinsUnePortee() {
        return ecriture || suppression;
    }

    public String getLibelle() { return libelle; }
    public void setLibelle(String libelle) { this.libelle = libelle; }
    public boolean isEcriture() { return ecriture; }
    public void setEcriture(boolean ecriture) { this.ecriture = ecriture; }
    public boolean isSuppression() { return suppression; }
    public void setSuppression(boolean suppression) { this.suppression = suppression; }
}
