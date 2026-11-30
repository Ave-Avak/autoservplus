package be.autoservplus.catalogue.web.dto;

import be.autoservplus.catalogue.domain.Rayon;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.catalogue.service.dto.CategorieVueAdmin;
import be.autoservplus.catalogue.service.dto.DonneesCategorie;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Formulaire de création et de modification d'une catégorie. Le code et le type ne se
 * saisissent qu'à la création : en modification, ils voyagent en champs cachés pour la
 * validation, et le service les ignore.
 *
 * <p>Le code est limité aux majuscules, chiffres et tirets bas, la forme des codes des
 * graines (« P_FILTRES ») : il paraît dans l'adresse des écrans de la catégorie.</p>
 */
public class CategorieForm {

    @NotBlank(message = "{admin.catalogue.validation.code}")
    @Size(max = 40, message = "{admin.catalogue.validation.code}")
    @Pattern(regexp = "[A-Z0-9_]*", message = "{admin.categories.validation.code-format}")
    private String code;

    @NotNull(message = "{admin.categories.validation.type}")
    private TypeCategorie type;

    private Rayon rayon;

    @NotBlank(message = "{admin.catalogue.validation.libelle}")
    @Size(max = 120, message = "{admin.catalogue.validation.libelle}")
    private String libelle;

    @Size(max = 120, message = "{admin.catalogue.validation.traduction}")
    private String libelleNl;

    @Size(max = 120, message = "{admin.catalogue.validation.traduction}")
    private String libelleEn;

    private String description;

    @NotNull(message = "{admin.categories.validation.ordre}")
    @Min(value = 0, message = "{admin.categories.validation.ordre}")
    @Max(value = 999, message = "{admin.categories.validation.ordre}")
    private Short ordre = 0;

    public static CategorieForm depuis(CategorieVueAdmin vue) {
        CategorieForm formulaire = new CategorieForm();
        formulaire.code = vue.code();
        formulaire.type = vue.type();
        formulaire.rayon = vue.rayon();
        formulaire.libelle = vue.libelle();
        formulaire.libelleNl = vue.libelleNl();
        formulaire.libelleEn = vue.libelleEn();
        formulaire.description = vue.description();
        formulaire.ordre = vue.ordre();
        return formulaire;
    }

    public DonneesCategorie versDonnees() {
        return new DonneesCategorie(code, type, rayon, libelle, libelleNl, libelleEn, description,
                ordre == null ? 0 : ordre);
    }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public TypeCategorie getType() { return type; }
    public void setType(TypeCategorie type) { this.type = type; }
    public Rayon getRayon() { return rayon; }
    public void setRayon(Rayon rayon) { this.rayon = rayon; }
    public String getLibelle() { return libelle; }
    public void setLibelle(String libelle) { this.libelle = libelle; }
    public String getLibelleNl() { return libelleNl; }
    public void setLibelleNl(String libelleNl) { this.libelleNl = libelleNl; }
    public String getLibelleEn() { return libelleEn; }
    public void setLibelleEn(String libelleEn) { this.libelleEn = libelleEn; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Short getOrdre() { return ordre; }
    public void setOrdre(Short ordre) { this.ordre = ordre; }
}
