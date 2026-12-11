package be.autoservplus.avis.service.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Note moyenne et volume d'avis publiés d'une prestation (BL-4).
 *
 * <p>{@code moyenne} est {@code null} quand la prestation n'a reçu aucun avis : c'est
 * la valeur que rend {@code AVG} sur un ensemble vide. Le distinguer de zéro importe :
 * le CHECK {@code ck_avis_note} interdit la note zéro, donc une moyenne nulle ne peut
 * pas signifier « très mauvais », seulement « pas encore note ».</p>
 *
 * @param moyenne moyenne brute, ou {@code null} si aucun avis publié
 * @param nombre  nombre d'avis publiés pris en compte
 */
public record SyntheseAvis(Double moyenne, Long nombre) {

    /**
     * Types enveloppes et non primitifs : l'expression de construction JPQL rend
     * {@code Double} pour AVG et {@code Long} pour COUNT. Un constructeur primitif
     * imposerait une surcharge, et les deux deviendraient ambiguës à l'appel.
     */
    public SyntheseAvis {
        nombre = nombre == null ? 0L : nombre;
    }

    /**
     * Nombre d'avis publiés à partir duquel une note moyenne s'affiche hors de la fiche :
     * « 5 sur 5 » sur un seul avis ne dit rien, et une note parfaite sur peu d'avis inspire
     * moins confiance qu'une note autour de 4,3 sur beaucoup (décision du 2026-11-26).
     */
    public static final long SEUIL_DE_LA_NOTE = 3;

    public boolean aDesAvis() {
        return nombre > 0 && moyenne != null;
    }

    /** Vrai quand la note moyenne peut s'afficher sur l'accueil et les cartes du catalogue. */
    public boolean noteAffichable() {
        return aDesAvis() && nombre >= SEUIL_DE_LA_NOTE;
    }

    /**
     * Moyenne arrondie à une décimale, pour affichage. Rend {@code null} tant qu'aucun
     * avis n'a été déposé, afin que le gabarit affiche « pas encore note » plutôt
     * qu'un « 0,0 » qui se lirait comme un jugement.
     */
    public BigDecimal moyenneAffichee() {
        return aDesAvis()
                ? BigDecimal.valueOf(moyenne).setScale(1, RoundingMode.HALF_UP)
                : null;
    }

    /** Synthèse vide, pour une prestation sans aucun avis. */
    public static SyntheseAvis vide() {
        return new SyntheseAvis(null, 0L);
    }
}
