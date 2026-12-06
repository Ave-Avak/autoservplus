package be.autoservplus.reservation.service.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Ce qu'un geste du garage qui retire du temps de travail (fermeture, plage réduite ou retirée,
 * poste désactivé) laisse sans place : les rendez-vous en attente ou confirmés, et les commandes
 * en attente de paiement dont un créneau est retenu. Montré avant la validation, pour que le
 * garage confirme en connaissance de cause, puis après, avec les gestes qui règlent chaque cas.
 *
 * @param rendezVous rendez-vous touchés, qui restent tels quels jusqu'à ce que le garage les
 *                   déplace ou les annule
 * @param commandes  commandes en attente de paiement dont le créneau retenu est touché : payées,
 *                   elles suivent le chemin « à planifier »
 */
public record ImpactPlanning(List<ConflitRdv> rendezVous, List<CommandeTouchee> commandes) {

    /** Commande en attente de paiement dont le créneau retenu est touché. */
    public record CommandeTouchee(UUID reference, String numero, String client, LocalDateTime debut,
                                  LocalDateTime fin) {
    }

    public static ImpactPlanning aucun() {
        return new ImpactPlanning(List.of(), List.of());
    }

    public boolean vide() {
        return rendezVous.isEmpty() && commandes.isEmpty();
    }
}
