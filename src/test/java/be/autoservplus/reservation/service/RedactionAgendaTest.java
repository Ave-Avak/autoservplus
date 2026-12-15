package be.autoservplus.reservation.service;

import be.autoservplus.catalogue.domain.Categorie;
import be.autoservplus.catalogue.domain.Prestation;
import be.autoservplus.catalogue.domain.TypeCategorie;
import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import be.autoservplus.reservation.domain.Motorisation;
import be.autoservplus.reservation.domain.PosteAtelier;
import be.autoservplus.reservation.domain.Rdv;
import be.autoservplus.reservation.domain.StatutRdv;
import be.autoservplus.reservation.domain.Vehicule;
import be.autoservplus.reservation.service.support.EvenementIcal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("RedactionAgenda : lieu et révision du fichier d'agenda")
class RedactionAgendaTest {

    @Test
    @DisplayName("un rendez-vous déplacé garde son UID et monte en révision")
    void revisionApresDeplacement() {
        Instant maintenant = Instant.parse("2026-09-10T08:00:00Z");
        StaticMessageSource messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        RedactionAgenda redaction = new RedactionAgenda(garage("12", "Bruxelles", "Belgique"), messages,
                Clock.fixed(maintenant, ZoneOffset.UTC), "https://exemple.be");

        Utilisateur marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        Vehicule golf = new Vehicule(marie, "1-ABC-123", "VW", "Golf", Motorisation.DIESEL);
        Prestation vidange = new Prestation(new Categorie("ENT", "Entretien", TypeCategorie.SERVICE),
                "VID", "Vidange", new BigDecimal("49.00"), 60);
        PosteAtelier pont = new PosteAtelier("Pont 1");
        Rdv rdv = new Rdv("RDV-2026-0001", marie, golf, pont, Instant.parse("2026-09-15T08:00:00Z"),
                Duration.ofMinutes(30), List.of(vidange), null);

        String avant = redaction.pour(rdv, Locale.FRENCH).contenu();
        rdv.modifierParLeMembre(Instant.parse("2026-09-16T08:00:00Z"), pont, maintenant,
                Duration.ofHours(24), true, null);
        // La version est écrite par JPA au flush. Le test pose ce que le flush poserait.
        ReflectionTestUtils.setField(rdv, "version", 2L);
        String apres = redaction.pour(rdv, Locale.FRENCH).contenu();

        String uid = "UID:" + rdv.getReference() + "@autoservplus";
        assertThat(avant).contains(uid).contains("SEQUENCE:0");
        assertThat(apres).contains(uid).contains("SEQUENCE:2").contains("DTSTART:20260916T080000Z");
    }

    @Test
    @DisplayName("adresse complète sur une ligne, pays compris")
    void adresseComplete() {
        assertThat(RedactionAgenda.lieu(garage("12", "Bruxelles", "Belgique")))
                .isEqualTo("Garage de démonstration, Rue de l'Atelier 12, 1000 Bruxelles, Belgique");
    }

    @Test
    @DisplayName("une partie absente disparaît avec son séparateur")
    void partiesAbsentes() {
        assertThat(RedactionAgenda.lieu(garage("", "Bruxelles", "")))
                .isEqualTo("Garage de démonstration, Rue de l'Atelier, 1000 Bruxelles");
        assertThat(RedactionAgenda.lieu(garage("12", null, " ")))
                .isEqualTo("Garage de démonstration, Rue de l'Atelier 12, 1000");
    }

    @Test
    @DisplayName("abonnement : même UID que le fichier seul, statut selon le rendez-vous")
    void abonnement() {
        Instant maintenant = Instant.parse("2026-09-10T08:00:00Z");
        StaticMessageSource messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        RedactionAgenda redaction = new RedactionAgenda(garage("12", "Bruxelles", "Belgique"), messages,
                Clock.fixed(maintenant, ZoneOffset.UTC), "https://exemple.be");
        Utilisateur marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        Vehicule golf = new Vehicule(marie, "1-ABC-123", "VW", "Golf", Motorisation.DIESEL);
        Prestation vidange = new Prestation(new Categorie("ENT", "Entretien", TypeCategorie.SERVICE),
                "VID", "Vidange", new BigDecimal("49.00"), 60);
        Rdv rdv = new Rdv("RDV-2026-0001", marie, golf, new PosteAtelier("Pont 1"),
                Instant.parse("2026-09-15T08:00:00Z"), Duration.ofMinutes(30), List.of(vidange), null);

        String ics = redaction.pourLAbonnement(List.of(rdv), Locale.FRENCH);

        assertThat(ics).contains("UID:" + rdv.getReference() + "@autoservplus", "STATUS:TENTATIVE",
                "NAME:rdv.abonnement.nom");
    }

    @Test
    @DisplayName("en attente provisoire, confirmé, honoré ou absent confirmé, refusé, annulé ou expiré non publié")
    void statuts() {
        assertThat(RedactionAgenda.statutPublie(StatutRdv.EN_ATTENTE)).contains(EvenementIcal.Statut.TENTATIVE);
        for (StatutRdv statut : List.of(StatutRdv.CONFIRME, StatutRdv.HONORE, StatutRdv.ABSENT)) {
            assertThat(RedactionAgenda.statutPublie(statut)).contains(EvenementIcal.Statut.CONFIRMED);
        }
        for (StatutRdv statut : List.of(StatutRdv.REFUSE, StatutRdv.ANNULE, StatutRdv.EXPIRE)) {
            assertThat(RedactionAgenda.statutPublie(statut)).isEmpty();
        }
    }

    @Test
    @DisplayName("titre : première prestation, modèle et enseigne, jamais la plaque")
    void titreSimple() {
        Rdv rdv = rdv(prestation("VID", "Vidange"));

        String titre = redactionEnFrancais().titre(rdv, Locale.FRENCH, EvenementIcal.Statut.CONFIRMED);

        assertThat(titre).isEqualTo("Vidange · Golf · Garage Démo").doesNotContain("1-ABC-123");
    }

    @Test
    @DisplayName("titre : nombre des autres prestations, préfixe d'une demande en attente")
    void titreDemandeAPlusieursPrestations() {
        Rdv rdv = rdv(prestation("VID", "Vidange"), prestation("FRE", "Freins"), prestation("PNE", "Pneus"));

        String titre = redactionEnFrancais().titre(rdv, Locale.FRENCH, EvenementIcal.Statut.TENTATIVE);

        assertThat(titre).isEqualTo("Demande en attente · Vidange + 2 · Golf · Garage Démo");
    }

    @Test
    @DisplayName("titre : 80 caractères au plus, seul le libellé de la première prestation raccourci")
    void titreBorne() {
        Rdv rdv = rdv(prestation("LON", "Remplacement complet du kit de distribution avec pompe à eau, "
                + "galets tendeurs et courroie d'accessoires"));

        String titre = redactionEnFrancais().titre(rdv, Locale.FRENCH, EvenementIcal.Statut.TENTATIVE);

        assertThat(titre.codePointCount(0, titre.length())).isEqualTo(RedactionAgenda.TITRE_MAX);
        assertThat(titre).startsWith("Demande en attente · Remplacement complet")
                .endsWith("... · Golf · Garage Démo");
    }

    @Test
    @DisplayName("titre : sans prestation, l'enseigne seule")
    void titreSansPrestation() {
        Rdv rdv = rdv(prestation("VID", "Vidange"));
        // Cas des rendez-vous de la graine de démonstration écrits sans ligne : le
        // constructeur, lui, refuse un rendez-vous sans prestation.
        ReflectionTestUtils.setField(rdv, "lignes", new ArrayList<>());

        assertThat(redactionEnFrancais().titre(rdv, Locale.FRENCH, EvenementIcal.Statut.CONFIRMED))
                .isEqualTo("Rendez-vous · Garage Démo");
    }

    @Test
    @DisplayName("description sans ligne de prestations quand le rendez-vous n'en porte aucune")
    void descriptionSansPrestation() {
        StaticMessageSource messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        RedactionAgenda redaction = new RedactionAgenda(garage("12", "Bruxelles", "Belgique"), messages,
                Clock.fixed(Instant.parse("2026-09-10T08:00:00Z"), ZoneOffset.UTC), "https://exemple.be");
        Rdv avec = rdv(prestation("VID", "Vidange"));
        Rdv sans = rdv(prestation("VID", "Vidange"));
        ReflectionTestUtils.setField(sans, "lignes", new ArrayList<>());

        assertThat(redaction.pourLAbonnement(List.of(avec), Locale.FRENCH)).contains("rdv.agenda.prestations");
        assertThat(redaction.pourLAbonnement(List.of(sans), Locale.FRENCH))
                .doesNotContain("rdv.agenda.prestations").contains("DESCRIPTION:rdv.agenda.vehicule");
    }

    @Test
    @DisplayName("raccourci en caractères, sans couper un caractère hors du plan de base")
    void raccourcirEnCaracteres() {
        String voiture = new String(Character.toChars(0x1F697));
        assertThat(RedactionAgenda.raccourcir("Vidange", 7)).isEqualTo("Vidange");
        assertThat(RedactionAgenda.raccourcir("Vidange moteur", 10)).isEqualTo("Vidange...");
        assertThat(RedactionAgenda.raccourcir(voiture.repeat(5), 4)).isEqualTo(voiture + "...");
        assertThat(RedactionAgenda.raccourcir("Vidange", 2)).isEqualTo("...");
    }

    private static RedactionAgenda redactionEnFrancais() {
        StaticMessageSource messages = new StaticMessageSource();
        messages.addMessage("rdv.agenda.titre", Locale.FRENCH, "{0} · {1} · {2}");
        messages.addMessage("rdv.agenda.titre.plusieurs", Locale.FRENCH, "{0} + {1}");
        messages.addMessage("rdv.agenda.titre.attente", Locale.FRENCH, "Demande en attente · {0}");
        messages.addMessage("rdv.agenda.titre.sans-prestation", Locale.FRENCH, "Rendez-vous · {0}");
        return new RedactionAgenda(garage("12", "Bruxelles", "Belgique"), messages,
                Clock.fixed(Instant.parse("2026-09-10T08:00:00Z"), ZoneOffset.UTC), "https://exemple.be");
    }

    private static Prestation prestation(String code, String libelle) {
        return new Prestation(new Categorie("ENT", "Entretien", TypeCategorie.SERVICE),
                code, libelle, new BigDecimal("49.00"), 60);
    }

    private static Rdv rdv(Prestation... prestations) {
        Utilisateur marie = new Utilisateur("marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        Vehicule golf = new Vehicule(marie, "1-ABC-123", "VW", "Golf", Motorisation.DIESEL);
        return new Rdv("RDV-2026-0001", marie, golf, new PosteAtelier("Pont 1"),
                Instant.parse("2026-09-15T08:00:00Z"), Duration.ofMinutes(30), List.of(prestations), null);
    }

    private static IdentiteGarage garage(String numeroRue, String localite, String pays) {
        return new IdentiteGarage(
                "Garage Démo", "Garage de démonstration", "SRL",
                "Rue de l'Atelier", numeroRue, "1000", localite, pays,
                "0123.456.789", "RPM Bruxelles", "BE0123456789", "BE68 5390 0754 7034",
                "+32 2 000 00 00", "garage@demo.test");
    }
}
