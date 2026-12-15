package be.autoservplus.vente.domain;

import be.autoservplus.identite.domain.TypeUtilisateur;
import be.autoservplus.identite.domain.Utilisateur;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Machines à états du paiement et de la commande : les gardes vivent dans les
 * entités, en particulier celles qui tranchent la course job d'expiration /
 * webhook tardif, une PAYEE ne redevient pas ANNULEE, une ANNULEE ne devient
 * pas PAYEE, un REUSSI est irréversible.
 */
@DisplayName("Machines a etats paiement et commande")
class PaiementTest {

    private static final Instant MAINTENANT = Instant.parse("2026-09-14T09:00:00Z");

    private Commande commande;
    private Paiement paiement;

    @BeforeEach
    void setUp() {
        Utilisateur marie = new Utilisateur(
                "marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
        commande = new Commande("CMD-2026-0001", marie,
                new BigDecimal("70.01"), new BigDecimal("10.20"), new BigDecimal("80.21"),
                MAINTENANT);
        paiement = new Paiement(commande, commande.getMontantTvac(), MAINTENANT);
    }

    @Nested
    @DisplayName("remboursement par virement, après un refus ou un échec du prestataire (V1003)")
    class RemboursementParVirement {

        private final VirementClient virement = new VirementClient(
                LocalDate.of(2026, 9, 16), "VIR-2026-0042", LocalDate.of(2026, 9, 15));

        @Test
        @DisplayName("sans refus ni échec du prestataire, le virement est refusé : le même moyen reste la règle")
        void virementSansRefus() {
            paiement.confirmer(MAINTENANT);

            assertThat(paiement.peutEtreRembourseParVirement()).isFalse();
            assertThatThrownBy(() -> paiement.rembourserParVirement(virement, MAINTENANT, "admin@garage.be"))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("après un refus : remboursé avec le mode VIREMENT, sans référence chez le prestataire")
        void virementApresRefus() {
            paiement.confirmer(MAINTENANT);
            paiement.constaterRefusDuRemboursement(MAINTENANT.plusSeconds(60));

            paiement.rembourserParVirement(virement, MAINTENANT.plusSeconds(120), "admin@garage.be");

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSE);
            assertThat(paiement.getModeRemboursement()).isEqualTo(ModeRemboursement.VIREMENT);
            assertThat(paiement.getReferenceRemboursement()).isNull();
            assertThat(paiement.getVirementLe()).isEqualTo(LocalDate.of(2026, 9, 16));
            assertThat(paiement.getReferenceVirement()).isEqualTo("VIR-2026-0042");
            assertThat(paiement.getAccordVirementLe()).isEqualTo(LocalDate.of(2026, 9, 15));
            assertThat(paiement.getVirementNotePar()).isEqualTo("admin@garage.be");
            assertThat(paiement.rembourseAuClientLe()).isEqualTo(MAINTENANT.plusSeconds(120));
            assertThat(paiement.peutEtreRembourseParVirement()).isFalse();
        }

        @Test
        @DisplayName("un remboursement accepté puis échoué : REMBOURSEMENT_ECHOUE, puis remboursé par virement")
        void echecPuisVirement() {
            paiement.confirmer(MAINTENANT);
            paiement.rembourser("re_fictif_0001");
            assertThat(paiement.getModeRemboursement()).isEqualTo(ModeRemboursement.PRESTATAIRE);
            assertThat(paiement.aUnRemboursementChezLePrestataire()).isTrue();

            paiement.constaterEchecDuRemboursement(MAINTENANT.plusSeconds(3600));

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSEMENT_ECHOUE);
            assertThat(paiement.getModeRemboursement()).isNull();
            assertThat(paiement.rembourseAuClientLe()).isNull();
            assertThat(paiement.figureAuxPaiementsARembourser()).isTrue();
            assertThat(paiement.peutEtreRembourseParVirement()).isTrue();
            // Un second échec ne se constate pas : la transition n'existe qu'une fois.
            assertThatThrownBy(() -> paiement.constaterEchecDuRemboursement(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);

            paiement.rembourserParVirement(virement, MAINTENANT.plusSeconds(7200), "admin@garage.be");

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSE);
            assertThat(paiement.getModeRemboursement()).isEqualTo(ModeRemboursement.VIREMENT);
            // La référence du remboursement échoué reste : elle se rapproche chez le prestataire.
            assertThat(paiement.getReferenceRemboursement()).isEqualTo("re_fictif_0001");
        }

        @Test
        @DisplayName("un refus ne se constate que sur un paiement encaissé")
        void refusSurPaiementEncaisse() {
            assertThatThrownBy(() -> paiement.constaterRefusDuRemboursement(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("le virement exige une référence et un accord qui le précède")
        void virementValide() {
            assertThatThrownBy(() -> new VirementClient(LocalDate.of(2026, 9, 16), " ", LocalDate.of(2026, 9, 15)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new VirementClient(LocalDate.of(2026, 9, 16), "x".repeat(101), LocalDate.of(2026, 9, 15)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new VirementClient(LocalDate.of(2026, 9, 16), "VIR", LocalDate.of(2026, 9, 17)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(new VirementClient(LocalDate.of(2026, 9, 16), "  VIR  ", LocalDate.of(2026, 9, 16)).reference())
                    .isEqualTo("VIR");
        }
    }

    @Nested
    @DisplayName("paiement")
    class MachinePaiement {

        @Test
        @DisplayName("nait INITIE avec une cle d'idempotence, et peut aboutir directement en REUSSI")
        void naissanceEtRaccourci() {
            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.INITIE);
            assertThat(paiement.getCleIdempotence()).isNotBlank();

            // Un webhook « paid » peut arriver sans que « pending » ait été vu.
            paiement.confirmer(MAINTENANT.plusSeconds(60));

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REUSSI);
            assertThat(paiement.getDateFinalisation()).isEqualTo(MAINTENANT.plusSeconds(60));
        }

        @Test
        @DisplayName("REUSSI est irreversible : ni echec ni expiration ensuite")
        void reussiIrreversible() {
            paiement.confirmer(MAINTENANT);

            assertThatThrownBy(() -> paiement.echouer(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> paiement.expirer(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("ECHOUE est terminal : le re-essai est un NOUVEAU paiement")
        void echoueTerminal() {
            paiement.mettreEnCours();
            paiement.echouer(MAINTENANT);

            assertThatThrownBy(() -> paiement.confirmer(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(paiement.estTermine()).isTrue();
        }

        @Test
        @DisplayName("REUSSI mene au remboursement, qui est a son tour terminal (F30)")
        void remboursement() {
            paiement.confirmer(MAINTENANT);

            paiement.rembourser("re_fictif_0001");

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSE);
            assertThat(paiement.getReferenceRemboursement()).isEqualTo("re_fictif_0001");
            assertThat(paiement.estTermine()).isTrue();
            // La date de finalisation date l'encaissement, pas le remboursement :
            // c'est elle que porte la facture immuable, elle ne se réécrit pas.
            assertThat(paiement.getDateFinalisation()).isEqualTo(MAINTENANT);
            assertThatThrownBy(() -> paiement.rembourser("re_fictif_0002"))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("seul un paiement encaisse se rembourse")
        void remboursementSeulementApresEncaissement() {
            assertThatThrownBy(() -> paiement.rembourser("re_fictif_0001"))
                    .isInstanceOf(IllegalStateException.class);

            paiement.mettreEnCours();
            paiement.echouer(MAINTENANT);
            assertThatThrownBy(() -> paiement.rembourser("re_fictif_0001"))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("la cle d'idempotence du remboursement est stable et distincte de celle du paiement")
        void cleIdempotenceRemboursement() {
            // Stable : un rejeu envoie la même clé, le prestataire ne rembourse
            // qu'une fois. Une clé tirée au hasard donnerait la garantie inverse.
            assertThat(paiement.cleIdempotenceRemboursement())
                    .isEqualTo(paiement.cleIdempotenceRemboursement())
                    .isNotEqualTo(paiement.getCleIdempotence())
                    .contains(paiement.getReference().toString());
        }

        @Test
        @DisplayName("la reference prestataire se pose une seule fois")
        void referencePrestataireUnique() {
            paiement.enregistrerReferencePrestataire("tr_fictif_0001");

            assertThatThrownBy(() -> paiement.enregistrerReferencePrestataire("tr_autre"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(paiement.getReferenceMollie()).isEqualTo("tr_fictif_0001");
        }

        @Test
        @DisplayName("la page de paiement se garde une seule fois")
        void pageDePaiementUnique() {
            paiement.garderPageDePaiement("https://pay.example/select-method/0001");

            assertThatThrownBy(() -> paiement.garderPageDePaiement("https://pay.example/autre"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(paiement.getUrlPaiement()).isEqualTo("https://pay.example/select-method/0001");
        }
    }

    @Nested
    @DisplayName("commande")
    class MachineCommande {

        @Test
        @DisplayName("confirmerPaiement : EN_ATTENTE_PAIEMENT -> PAYEE, date posee")
        void paiementConfirme() {
            commande.confirmerPaiement(MAINTENANT.plusSeconds(120));

            assertThat(commande.getStatut()).isEqualTo(StatutCommande.PAYEE);
            assertThat(commande.getDatePaiement()).isEqualTo(MAINTENANT.plusSeconds(120));
        }

        @Test
        @DisplayName("annuler : motif et date obligatoires, poses ensemble (RM-21)")
        void annulation() {
            commande.annuler(MotifAnnulationCommande.TIMEOUT_PAIEMENT, MAINTENANT.plusSeconds(1800));

            assertThat(commande.getStatut()).isEqualTo(StatutCommande.ANNULEE);
            assertThat(commande.getMotifAnnulation()).isEqualTo(MotifAnnulationCommande.TIMEOUT_PAIEMENT);
            assertThat(commande.getDateAnnulation()).isEqualTo(MAINTENANT.plusSeconds(1800));
        }

        @Test
        @DisplayName("une PAYEE ne redevient pas ANNULEE : le job d'expiration ne peut pas defaire un encaissement")
        void payeeJamaisAnnulee() {
            commande.confirmerPaiement(MAINTENANT);

            assertThatThrownBy(() -> commande.annuler(
                    MotifAnnulationCommande.TIMEOUT_PAIEMENT, MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(commande.getStatut()).isEqualTo(StatutCommande.PAYEE);
        }

        @Test
        @DisplayName("rembourser : PAYEE -> REMBOURSEE, motif RETRACTATION_F30 pose (F30)")
        void remboursementApresRetractation() {
            commande.confirmerPaiement(MAINTENANT);

            commande.rembourser(MAINTENANT.plusSeconds(86_400));

            // REMBOURSEE et non ANNULEE : une commande encaissée puis contre-passée
            // n'est pas une commande jamais payée.
            assertThat(commande.getStatut()).isEqualTo(StatutCommande.REMBOURSEE);
            assertThat(commande.getMotifAnnulation())
                    .isEqualTo(MotifAnnulationCommande.RETRACTATION_F30);
            assertThat(commande.getDateAnnulation()).isEqualTo(MAINTENANT.plusSeconds(86_400));
        }

        @Test
        @DisplayName("une commande non payee ne se rembourse pas, une REMBOURSEE ne se rembourse pas deux fois")
        void remboursementImpossible() {
            assertThatThrownBy(() -> commande.rembourser(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);

            commande.confirmerPaiement(MAINTENANT);
            commande.rembourser(MAINTENANT);
            assertThatThrownBy(() -> commande.rembourser(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("une ANNULEE ne devient pas PAYEE : un webhook tardif ne ressuscite pas la commande")
        void annuleeJamaisPayee() {
            commande.annuler(MotifAnnulationCommande.TIMEOUT_PAIEMENT, MAINTENANT);

            assertThatThrownBy(() -> commande.confirmerPaiement(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(commande.getStatut()).isEqualTo(StatutCommande.ANNULEE);
        }
    }

    @Nested
    @DisplayName("paiement reçu sur une commande annulée (V64)")
    class RecuApresAnnulation {

        private Paiement tentative() {
            Utilisateur marie = new Utilisateur(
                    "marie@exemple.be", "$2a$12$h", "Dupont", "Marie", TypeUtilisateur.MEMBRE);
            Commande annulee = new Commande("CMD-2026-0009", marie, new BigDecimal("70.01"),
                    new BigDecimal("10.20"), new BigDecimal("80.21"), MAINTENANT);
            return new Paiement(annulee, new BigDecimal("80.21"), MAINTENANT);
        }

        @ParameterizedTest(name = "depuis {0}")
        @EnumSource(value = StatutPaiement.class, names = {"INITIE", "EN_COURS", "ECHOUE", "EXPIRE"})
        @DisplayName("l'encaissement se constate depuis toute tentative non aboutie, close comprise")
        void encaissementConstate(StatutPaiement depart) {
            Paiement paiement = tentative();
            switch (depart) {
                case EN_COURS -> paiement.mettreEnCours();
                case ECHOUE -> paiement.echouer(MAINTENANT);
                case EXPIRE -> paiement.expirer(MAINTENANT);
                default -> {
                }
            }
            Instant constat = MAINTENANT.plusSeconds(3600);

            paiement.constaterEncaissementApresAnnulation(constat);

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REUSSI);
            assertThat(paiement.getRecuApresAnnulationLe()).isEqualTo(constat);
            assertThat(paiement.getDateFinalisation()).isEqualTo(constat);
            assertThat(paiement.estARembourser()).isTrue();
        }

        @Test
        @DisplayName("un encaissement déjà constaté ne se constate pas deux fois")
        void pasDeuxFois() {
            Paiement paiement = tentative();
            paiement.constaterEncaissementApresAnnulation(MAINTENANT);

            assertThatThrownBy(() -> paiement.constaterEncaissementApresAnnulation(MAINTENANT))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("le remboursement porte sa référence, sa date et son auteur, une seule fois")
        void remboursementTrace() {
            Paiement paiement = tentative();
            paiement.constaterEncaissementApresAnnulation(MAINTENANT);
            Instant geste = MAINTENANT.plusSeconds(600);

            paiement.rembourserApresAnnulation("re_1", geste, "admin@exemple.be");

            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REMBOURSE);
            assertThat(paiement.getReferenceRemboursement()).isEqualTo("re_1");
            assertThat(paiement.getRembourseLe()).isEqualTo(geste);
            assertThat(paiement.getRemboursePar()).isEqualTo("admin@exemple.be");
            assertThat(paiement.estARembourser()).isFalse();
            assertThat(paiement.estRecuApresAnnulation()).isTrue();
            assertThatThrownBy(() -> paiement.rembourserApresAnnulation("re_2", geste, "admin@exemple.be"))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("un paiement ordinaire ne se rembourse pas par ce chemin")
        void paiementOrdinaire() {
            Paiement paiement = tentative();
            paiement.confirmer(MAINTENANT);

            assertThat(paiement.estARembourser()).isFalse();
            assertThatThrownBy(() -> paiement.rembourserApresAnnulation("re_1", MAINTENANT, "admin@exemple.be"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(paiement.getStatut()).isEqualTo(StatutPaiement.REUSSI);
        }
    }
}
