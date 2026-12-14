package be.autoservplus.avis.service.dto;

import be.autoservplus.avis.domain.Avis;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Un avis tel qu'il s'affiche.
 *
 * <p><b>Seul le prénom de l'auteur est exposé</b>, jamais son nom ni son adresse : un
 * avis public ne doit pas permettre d'identifier le client du garage. Quand le compte
 * a été anonymisé (F23), le prénom devenu jeton est remplacé par un libellé neutre
 * côté gabarit.</p>
 *
 * <p>La date est préformatée, comme {@code CommandeHistoriqueVue} : le gabarit
 * affiche, il ne calcule pas.</p>
 */
public record AvisVue(
        UUID reference,
        String prenomAuteur,
        short note,
        String commentaire,
        LocalDate date,
        boolean publie,
        boolean signale,
        String numeroIntervention,
        /** Dossier noté, pour le lien du numéro au back-office (règle 10 des écrans). */
        UUID referenceIntervention,
        /** Langue du texte, ou {@code null} si elle n'est pas connue (V1008). */
        String langue) {

    /** Le jour du dépôt, à l'heure de l'atelier : le gabarit le formate dans la langue de l'écran. */
    public static AvisVue de(Avis avis, LocalDate date) {
        return new AvisVue(
                avis.getReference(),
                avis.getMembre().getPrenom(),
                avis.getNote(),
                avis.getCommentaire(),
                date,
                avis.isPublie(),
                avis.isSignale(),
                avis.getIntervention().getNumero(),
                avis.getIntervention().getReference(),
                avis.getLangue());
    }

    /**
     * Attribut lang du texte de l'avis sur une page de langue {@code langueDeLaPage}, ou
     * {@code null} quand il serait le même que celui de la page ou que la langue est inconnue
     * (WCAG 3.1.2).
     */
    public String langueSiDifferente(String langueDeLaPage) {
        return langue == null || langue.equals(langueDeLaPage) ? null : langue;
    }

    public boolean aUnCommentaire() {
        return commentaire != null && !commentaire.isBlank();
    }
}
