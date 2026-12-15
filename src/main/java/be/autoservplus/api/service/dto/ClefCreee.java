package be.autoservplus.api.service.dto;

/**
 * Résultat de la création : la seule fois où la clé existe en clair. Le contrôleur la rend
 * dans la réponse et ne la garde nulle part, ni en session ni en attribut de redirection.
 */
public record ClefCreee(ClefApiVue clef, String clefEnClair) {

    @Override
    public String toString() {
        // Un journal ou une trace de pile qui imprimerait l'objet ne doit pas imprimer la clé.
        return "ClefCreee[" + clef.prefixe() + "...]";
    }
}
