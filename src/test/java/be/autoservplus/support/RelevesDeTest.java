package be.autoservplus.support;

import be.autoservplus.intervention.service.ReleveDeCloture;

/**
 * Relevé de clôture des tests : le kilométrage et le numéro de châssis qu'une facture
 * d'atelier exige (arrêté royal du 30 septembre 2004, art. 1). Les tests qui ne portent
 * pas sur le relevé clôturent avec celui-ci, pour que la clôture ne refuse pas à leur place.
 */
public final class RelevesDeTest {

    public static final int KILOMETRAGE = 123_456;
    public static final String CHASSIS = "WVWZZZ1KZAW000001";

    private RelevesDeTest() {
    }

    public static ReleveDeCloture complet() {
        return new ReleveDeCloture(KILOMETRAGE, CHASSIS);
    }
}
