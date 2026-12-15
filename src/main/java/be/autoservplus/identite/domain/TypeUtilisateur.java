package be.autoservplus.identite.domain;

/**
 * Nature du compte, et source unique de l'autorité Spring Security.
 *
 * <p>{@code UtilisateurDetailsService} fait {@code .roles(typeUtilisateur.name())} :
 * chaque valeur produit donc exactement une autorité, {@code ROLE_} suivi du nom.
 * Ce n'est <b>pas</b> un discriminant JPA (l'entité ne déclare ni
 * {@code @Inheritance} ni {@code @DiscriminatorColumn}) de sorte qu'ajouter une
 * valeur n'ajoute aucune classe.</p>
 *
 * <p><b>Le super-administrateur n'hérite pas ici, mais par la hiérarchie.</b> Une
 * énumération Java ne se dérive pas. C'est le bean {@code RoleHierarchy} de
 * {@code SecuriteConfig} qui fait que {@code ROLE_SUPER_ADMINISTRATEUR} implique
 * {@code ROLE_ADMINISTRATEUR}. Les treize services annotés
 * {@code hasRole('ADMINISTRATEUR')} n'ont donc pas à connaître ce rôle.</p>
 */
public enum TypeUtilisateur {

    MEMBRE,

    ADMINISTRATEUR,

    /**
     * Administrateur qui peut en outre créer, suspendre et réactiver des comptes
     * administrateurs (CdC 5.2.3). Ces pouvoirs sont exclusifs : un administrateur
     * ordinaire ne peut agir sur aucun autre compte privilégié, pas même le sien.
     */
    SUPER_ADMINISTRATEUR;

    /**
     * Le compte relève-t-il du back-office ?
     *
     * <p>Vrai pour les deux natures privilégiées. Ce prédicat existe parce que la
     * question « est-ce un administrateur ? » se pose au domaine, ou la hiérarchie
     * Spring Security n'a pas cours : elle ne vaut que pour l'autorisation.</p>
     */
    public boolean estPrivilegie() {
        return this == ADMINISTRATEUR || this == SUPER_ADMINISTRATEUR;
    }
}
