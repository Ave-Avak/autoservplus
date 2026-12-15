package be.autoservplus.vente.web.dto;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Choix du rendez-vous d'une commande payée. Les prestations n'y figurent pas : ce sont
 * celles de la commande qui restent à planifier, relues côté serveur.
 */
public class RendezVousCommandeForm {

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate date;
    private UUID vehicule;
    /** Instant ISO du créneau choisi dans la liste. */
    private String debut;
    private String commentaire;

    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public UUID getVehicule() { return vehicule; }
    public void setVehicule(UUID vehicule) { this.vehicule = vehicule; }
    public String getDebut() { return debut; }
    public void setDebut(String debut) { this.debut = debut; }
    public String getCommentaire() { return commentaire; }
    public void setCommentaire(String commentaire) { this.commentaire = commentaire; }
}
