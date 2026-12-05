package be.autoservplus.reservation.web.dto;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Jours réservables présentés au client, groupés par semaine (K14), pour le même composant
 * aux trois endroits où il choisit une date : réservation ordinaire, récapitulatif de la
 * commande, choix après le paiement.
 *
 * <p>Le premier jour porte la mention « Prochaine disponibilité », comme Doctolib met en
 * avant la première date libre. Le jour coché est celui que le client avait choisi s'il
 * reste réservable, sinon le premier : un jour sorti de la liste ne reste jamais coché.
 * Les {@value #SEMAINES_VISIBLES} premières semaines s'affichent, les suivantes se déplient :
 * l'horizon de réservation en compte une dizaine, qu'une page de téléphone n'a pas à dérouler.</p>
 *
 * @param choisi   jour coché, au format ISO, nul s'il n'y a aucun jour
 * @param semaines semaines qui portent au moins un jour, dans l'ordre
 */
public record JoursReservablesVue(String choisi, List<Semaine> semaines) {

    /** Semaines affichées d'emblée, les suivantes se dépliant. */
    public static final int SEMAINES_VISIBLES = 3;

    /** Une semaine, du lundi, et ses jours réservables. */
    public record Semaine(LocalDate lundi, List<Jour> jours) {
    }

    /** Un jour réservable : sa valeur envoyée, son libellé, et s'il est le premier. */
    public record Jour(String valeur, String libelle, boolean premier) {
    }

    public static JoursReservablesVue de(List<LocalDate> jours, LocalDate souhaite, Locale langue) {
        if (jours.isEmpty()) {
            return new JoursReservablesVue(null, List.of());
        }
        LocalDate coche = souhaite != null && jours.contains(souhaite) ? souhaite : jours.get(0);
        // Libellé court (« mar. 22 déc. ») : trois jours tiennent sur une ligne de téléphone.
        DateTimeFormatter libelle = DateTimeFormatter.ofPattern("EEE d MMM", langue);
        Map<LocalDate, List<Jour>> parSemaine = new LinkedHashMap<>();
        for (LocalDate jour : jours) {
            parSemaine.computeIfAbsent(jour.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
                    lundi -> new ArrayList<>())
                    .add(new Jour(jour.toString(), libelle.format(jour), jour.equals(jours.get(0))));
        }
        List<Semaine> semaines = new ArrayList<>();
        parSemaine.forEach((lundi, liste) -> semaines.add(new Semaine(lundi, List.copyOf(liste))));
        return new JoursReservablesVue(coche.toString(), List.copyOf(semaines));
    }

    public boolean aucun() {
        return semaines.isEmpty();
    }

    public List<Semaine> premieres() {
        return semaines.subList(0, Math.min(SEMAINES_VISIBLES, semaines.size()));
    }

    public List<Semaine> suivantes() {
        return semaines.subList(Math.min(SEMAINES_VISIBLES, semaines.size()), semaines.size());
    }

    /** Le jour coché est dans une semaine repliée : elle s'ouvre, pour qu'il se voie. */
    public boolean choisiDansLesSuivantes() {
        return suivantes().stream().flatMap(s -> s.jours().stream()).anyMatch(j -> j.valeur().equals(choisi));
    }

    /** Le jour coché, à relire par le contrôleur pour charger ses heures. */
    public LocalDate jourChoisi() {
        return choisi == null ? null : LocalDate.parse(choisi);
    }
}
