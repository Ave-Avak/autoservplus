package be.autoservplus.vente.web;

import be.autoservplus.common.exception.RefusTraduit;
import be.autoservplus.vente.domain.VirementClient;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * Champs du remboursement par virement, communs aux trois écrans qui le proposent. Les dates
 * arrivent au format ISO des champs date, quelle que soit la langue. Tout se vérifie ici, côté
 * serveur : le gabarit ne porte aucun attribut required, et la case de l'accord se lit comme
 * une obligation que rien ne peut contourner.
 */
public class FormulaireVirement {

    private String date;
    private String reference;
    private boolean accord;
    private String dateAccord;

    /**
     * Le virement tel que le garage le note.
     *
     * @throws RefusTraduit champ manquant ou illisible, ou accord du client absent
     */
    public VirementClient lire() {
        LocalDate le = jour(date, "admin.virement.erreur.date");
        String texte = reference == null ? "" : reference.strip();
        if (texte.isEmpty() || texte.length() > VirementClient.REFERENCE_MAX) {
            throw new RefusTraduit("admin.virement.erreur.reference",
                    "Indiquez la référence du virement, de 100 caractères au plus.");
        }
        if (!accord) {
            throw new RefusTraduit("admin.virement.erreur.accord",
                    "Le remboursement par virement demande l'accord exprès du client.");
        }
        LocalDate accordLe = jour(dateAccord, "admin.virement.erreur.date-accord");
        if (accordLe.isAfter(le)) {
            throw new RefusTraduit("admin.virement.erreur.date-accord",
                    "L'accord du client précède le virement.");
        }
        return new VirementClient(le, texte, accordLe);
    }

    private static LocalDate jour(String valeur, String cle) {
        try {
            return LocalDate.parse(valeur == null ? "" : valeur.strip());
        } catch (DateTimeParseException illisible) {
            throw new RefusTraduit(cle, "Date absente ou illisible.");
        }
    }

    public String getDate() { return date; }
    public void setDate(String date) { this.date = date; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public boolean isAccord() { return accord; }
    public void setAccord(boolean accord) { this.accord = accord; }
    public String getDateAccord() { return dateAccord; }
    public void setDateAccord(String dateAccord) { this.dateAccord = dateAccord; }
}
