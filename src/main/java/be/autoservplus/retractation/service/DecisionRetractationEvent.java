package be.autoservplus.retractation.service;

import java.util.UUID;

/**
 * Événement applicatif publie quand l'administrateur tranche une demande de
 * rétractation (F30), qu'il l'accepte ou qu'il la refuse.
 *
 * <p>Même modèle que {@code CommandePayeeEvent} : la référence seule, jamais
 * l'entité. Le listener post-commit recharge dans sa propre transaction, et lit
 * alors la décision <b>réellement committée</b> plutôt qu'un booléen fige au moment
 * de la publication.</p>
 *
 * <p><b>Un seul événement pour les deux issues</b>, et non un couple
 * validée/refusée : les deux déclenchent le même geste, informer le membre de la
 * décision prise sur son dossier. Le professionnel doit d'ailleurs notifier son
 * refus autant que son accord. Scinder l'événement ferait croire qu'un refus se
 * traité en silence, ce qui n'est pas le cas.</p>
 */
public record DecisionRetractationEvent(UUID referenceDemande) {
}
