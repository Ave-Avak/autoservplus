package be.autoservplus.intervention.domain;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Cycle de vie d'une intervention en atelier, aligné sur le CdC
 * (dictionnaire de données, table 3.8).
 *
 * <p>PLANIFIEE : créée au marquage HONORE du RDV, en attente de démarrage.
 * EN_COURS : le mécanicien travaille, {@code debutReel} enregistré.
 * SUSPENDUE : suspension temporaire (attente de pièce, autre urgence) sans
 * cloture. ATTENTE_VALIDATION_MEMBRE : dépassement de devis &gt; 10 % (RM-15),
 * la poursuite exige l'accord exprès du membre. TERMINEE : travaux achevés,
 * {@code finReelle} figée. C'est au passage vers cet état que le module
 * facturation (post-V1) declenchera la génération de la facture (RM-17).
 * ANNULEE : arrêt définitif de l'intervention sans passage a TERMINEE.</p>
 *
 * <p>La facturation n'est PAS un statut du CdC : elle est modélisée comme une
 * action déroulée au passage à TERMINEE. Aucun statut FACTUREE ici.</p>
 */
public enum StatutIntervention {
    PLANIFIEE,
    EN_COURS,
    SUSPENDUE,
    ATTENTE_VALIDATION_MEMBRE,
    TERMINEE,
    ANNULEE;

    /**
     * Transitions autorisées par le CdC. Toute autre est refusée par le domaine.
     *
     * <p>PLANIFIEE peut démarrer ou être annulée (avant tout travail).
     * EN_COURS peut se suspendre, passer en attente de validation membre,
     * se terminer, ou être annulée. SUSPENDUE reprend en EN_COURS ou bascule en
     * ANNULEE. ATTENTE_VALIDATION_MEMBRE reprend en EN_COURS ou bascule en
     * ANNULEE. TERMINEE et ANNULEE sont terminaux : aucune sortie, même pour
     * correction (une correction post-facturation passera par un avoir).</p>
     *
     * <p>Aucun écart avec le CdC (table 3.8). ATTENTE_VALIDATION_MEMBRE n'a
     * qu'une seule entrée, depuis EN_COURS, parce que c'est le seul état ou
     * {@link #accepteAjoutDeLigne()} laisse chiffrer une ligne : la seule cause
     * d'un dépassement est un ajout, donc la seule origine possible de la bascule
     * est l'état ou l'ajout est permis.</p>
     *
     * <p>Self-loops toujours refusés : aucune branche ne retourne
     * {@code cible == this}.</p>
     */
    public boolean peutPasserA(StatutIntervention cible) {
        return switch (this) {
            case PLANIFIEE                 -> cible == EN_COURS || cible == ANNULEE;
            case EN_COURS                  -> cible == SUSPENDUE
                                              || cible == ATTENTE_VALIDATION_MEMBRE
                                              || cible == TERMINEE
                                              || cible == ANNULEE;
            case SUSPENDUE                 -> cible == EN_COURS || cible == ANNULEE;
            case ATTENTE_VALIDATION_MEMBRE -> cible == EN_COURS || cible == ANNULEE;
            case TERMINEE, ANNULEE         -> false;
        };
    }

    /**
     * L'intervention est modifiable (commentaire admin, retrait de ligne) tant
     * qu'elle n'est pas terminale. Une fois TERMINEE (facturation branchée) ou
     * ANNULEE, plus aucune écriture n'est autorisée.
     *
     * <p>Ne couvre <b>pas</b> l'ajout de ligne, plus restrictif : voir
     * {@link #accepteAjoutDeLigne()}.</p>
     */
    public boolean estEditable() {
        return this != TERMINEE && this != ANNULEE;
    }

    /**
     * Le dossier accepte-t-il une nouvelle ligne ? <b>RM-14</b> : uniquement
     * pendant la réalisation. Le CdC ouvre l'ajout « en cours d'intervention »
     * et nulle part ailleurs : ni avant le démarrage, ni à l'arrêt, ni pendant
     * qu'une question est posée au membre.
     *
     * <p>Source de vérité unique de la règle : l'entité la fait respecter, le DTO
     * admin s'en sert pour n'afficher le formulaire d'ajout que là où il aboutira.
     * Retirer une ligne ou commenter reste régi par {@link #estEditable()} : ces
     * deux actions ne peuvent pas gonfler le devis, elles n'ont pas à être gardées
     * aussi etroitement.</p>
     */
    public boolean accepteAjoutDeLigne() {
        return this == EN_COURS;
    }

    /**
     * Projection RM-16 : le membre ne voit pas la mécanique interne du garage.
     * Les trois statuts nominaux (En attente, En cours, Terminée) resument le
     * cycle perçu par le client. ANNULEE s'ajoute comme cas terminal explicite
     * pour ne pas laisser un membre devant une intervention qui « disparaît ».
     *
     * <p>SUSPENDUE et ATTENTE_VALIDATION_MEMBRE relevent de la mécanique
     * interne du garage : le membre les voit toutes deux comme « En cours »
     * (le travail continue de son côté, même s'il est momentanément suspendu
     * côté atelier). L'accord/refus sur un dépassement de devis (RM-15)
     * lui sera demandé via un canal dédié, pas via la lecture du statut.</p>
     *
     * <p>Le mapping est porté par un {@link EnumMap} immuable unique
     * (une seule source de vérité pour le lien statut technique -&gt; perçu),
     * vérifié exhaustif au chargement de la classe : ajouter un statut sans
     * l'inclure ici fait échouer l'initialisation.</p>
     */
    public String percuLabel() {
        return PERCUS.get(this).label;
    }

    /**
     * Clé i18n du statut perçu (RM-16), pour les templates qui passent par le
     * {@code MessageSource} ({@code #{...}}) plutôt que par le libellé français
     * pre-formate de {@link #percuLabel()}. Même projection, même source de
     * vérité : les deux lectures sortent du même {@link Percu}.
     */
    public String clePercue() {
        return PERCUS.get(this).clef;
    }

    /**
     * Les quatre états percus du CdC. Chaque valeur porte les deux représentations
     * d'un même perçu (le libellé français historique et la clé i18n) pour que la
     * projection statut technique -&gt; perçu reste définie à un seul endroit,
     * {@link #PERCUS}, quel que soit le canal d'affichage.
     */
    private enum Percu {
        EN_ATTENTE("En attente", "statut.percu.attente"),
        EN_COURS("En cours", "statut.percu.en_cours"),
        TERMINEE("Terminée", "statut.percu.terminee"),
        ANNULEE("Annulée", "statut.percu.annulee");

        private final String label;
        private final String clef;

        Percu(String label, String clef) {
            this.label = label;
            this.clef = clef;
        }
    }

    private static final Map<StatutIntervention, Percu> PERCUS;
    static {
        EnumMap<StatutIntervention, Percu> m = new EnumMap<>(StatutIntervention.class);
        m.put(PLANIFIEE,                 Percu.EN_ATTENTE);
        m.put(EN_COURS,                  Percu.EN_COURS);
        m.put(SUSPENDUE,                 Percu.EN_COURS);
        m.put(ATTENTE_VALIDATION_MEMBRE, Percu.EN_COURS);
        m.put(TERMINEE,                  Percu.TERMINEE);
        m.put(ANNULEE,                   Percu.ANNULEE);
        for (StatutIntervention s : values()) {
            if (!m.containsKey(s)) {
                throw new IllegalStateException(
                        "StatutIntervention." + s + " n a pas de statut percu : completer PERCUS.");
            }
        }
        PERCUS = Collections.unmodifiableMap(m);
    }
}
