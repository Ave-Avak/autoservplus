package be.autoservplus.support;

import java.util.Map;

/**
 * Mots de passe des deux comptes de la graine de démonstration (V910 et V901), pour les
 * tests qui s'y connectent ou qui vérifient que le README ne les publie pas.
 *
 * <p>Le README donne les adresses, les accès se communiquent sur demande. Chaque mot de
 * passe n'est écrit qu'ici dans les tests : un changement de la graine se reporte à un seul
 * endroit, et le contrôle du README cherche la valeur que les tests de connexion emploient.</p>
 */
public final class AccesDeDemonstration {

    public static final String ADMINISTRATEUR = "admin@bielle-bleue.test";
    public static final String MOT_DE_PASSE_ADMINISTRATEUR = "bielle-bleue-atelier-2026";

    public static final String MEMBRE = "marie.dupont@demo.test";
    public static final String MOT_DE_PASSE_MEMBRE = "marie-conduit-une-golf-bleue";

    private AccesDeDemonstration() {
    }

    public static Map<String, String> motsDePasseParAdresse() {
        return Map.of(ADMINISTRATEUR, MOT_DE_PASSE_ADMINISTRATEUR, MEMBRE, MOT_DE_PASSE_MEMBRE);
    }
}
