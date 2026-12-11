package be.autoservplus.messagerie.domain;

/**
 * Côté d'où part un message, aligné sur le CHECK {@code ck_message_role} du socle V7.
 *
 * <p>Deux valeurs et deux seulement : la messagerie relie un membre au <b>garage</b>,
 * pas des membres entre eux. Le rôle n'est pas déduit du type de compte de
 * l'expéditeur mais posé à l'écriture : un administrateur qui serait aussi client
 * écrit tantot pour lui, tantot pour le garage, et c'est le fil qui doit le dire.</p>
 */
public enum RoleExpediteur {

    MEMBRE,
    ADMINISTRATEUR
}
