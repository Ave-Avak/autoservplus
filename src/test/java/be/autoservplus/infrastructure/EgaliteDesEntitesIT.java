package be.autoservplus.infrastructure;

import be.autoservplus.support.SocleIntegration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.EntityType;
import org.assertj.core.api.SoftAssertions;
import org.hibernate.proxy.HibernateProxy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Toute entité est égale à son mandataire Hibernate, dans les deux sens, et leurs
 * {@code hashCode} concordent.
 *
 * <p>Une association paresseuse rend un mandataire, sous-classe de l'entité dont les champs
 * restent nuls : son état vit dans l'objet qu'il représente. Un {@code equals} qui lit le
 * champ de l'autre objet au lieu de son accesseur ne reconnaît donc jamais un mandataire.
 * {@code PosteAtelier} l'a fait : un rendez-vous chargé sans son poste ne comptait plus parmi
 * les occupants d'un créneau. Le test parcourt le métamodèle, pour qu'une entité nouvelle ne
 * ramène pas le défaut.</p>
 *
 * <p>Rien n'est lu ni écrit en base. Le mandataire reçoit pour cible une seconde instance qui
 * porte la même clé, ce qui évite d'enregistrer une ligne de chaque table.</p>
 */
@SpringBootTest
@DisplayName("Égalité des entités et de leur mandataire Hibernate (intégration)")
class EgaliteDesEntitesIT extends SocleIntegration {

    /**
     * Entités sans {@code equals}, comparées par instance. La liste est fermée : une entité
     * nouvelle écrit son {@code equals} sur sa clé, ou s'inscrit ici après avoir vérifié
     * qu'elle n'est ni comparée ni rangée dans un ensemble.
     */
    private static final Set<String> COMPAREES_PAR_INSTANCE = Set.of(
            "AbonnementAgenda", "Avis", "ClefApi", "CodeSecours", "Conversation",
            "EvenementSecuriteCompte", "HistoriqueStatutUtilisateur", "IdempotenceApi", "Message",
            "ModificationCommande", "ModificationCompte", "Notification", "ParametreAtelier", "Photo");

    @Autowired private EntityManager entites;

    @Test
    @Transactional
    @DisplayName("chaque entité qui redéfinit equals est égale à son mandataire, avec le même hashCode")
    void entiteEgaleASonMandataire() throws Exception {
        SoftAssertions constats = new SoftAssertions();
        Set<String> sansEquals = new TreeSet<>();
        int controlees = 0;
        for (EntityType<?> type : entites.getMetamodel().getEntities()) {
            Class<?> classe = type.getJavaType();
            if (Modifier.isAbstract(classe.getModifiers())) {
                continue;
            }
            String nom = classe.getSimpleName();
            if (classe.getMethod("equals", Object.class).getDeclaringClass() == Object.class) {
                sansEquals.add(nom);
                continue;
            }
            Object cle = cleDEssai(type.getIdType().getJavaType());
            Object entite = instance(classe, type, cle);
            Object cible = instance(classe, type, cle);
            copier(entite, cible);
            Object mandataire = entites.getReference(classe, cle);
            if (!(mandataire instanceof HibernateProxy proxy)) {
                constats.fail(nom + " : aucun mandataire obtenu, l'égalité n'est pas contrôlée");
                continue;
            }
            proxy.getHibernateLazyInitializer().setImplementation(cible);

            constats.assertThat(entite.equals(mandataire)).as(nom + " égale à son mandataire").isTrue();
            constats.assertThat(mandataire.equals(entite)).as(nom + " : mandataire égal à l'entité").isTrue();
            constats.assertThat(mandataire.equals(mandataire)).as(nom + " : mandataire égal à lui-même").isTrue();
            constats.assertThat(mandataire.hashCode()).as(nom + " : hashCode du mandataire")
                    .isEqualTo(entite.hashCode());
            controlees++;
        }
        constats.assertThat(sansEquals).as("entités sans equals, comparées par instance")
                .containsExactlyInAnyOrderElementsOf(COMPAREES_PAR_INSTANCE);
        constats.assertThat(controlees).as("entités contrôlées").isGreaterThanOrEqualTo(31);
        constats.assertAll();
    }

    private static Object cleDEssai(Class<?> type) {
        if (type == Long.class || type == long.class) {
            return 987_654_321L;
        }
        if (type == Short.class || type == short.class) {
            return (short) 2099;
        }
        if (type == Integer.class || type == int.class) {
            return 987_654;
        }
        if (type == UUID.class) {
            return UUID.fromString("00000000-0000-4000-8000-000000000042");
        }
        throw new AssertionError("Type de clé non prévu par le test : " + type);
    }

    /** Une instance par le constructeur sans argument de JPA, sa clé posée comme après un enregistrement. */
    private static Object instance(Class<?> classe, EntityType<?> type, Object cle) throws Exception {
        Constructor<?> constructeur = classe.getDeclaredConstructor();
        constructeur.setAccessible(true);
        Object entite = constructeur.newInstance();
        Field champ = (Field) type.getId(type.getIdType().getJavaType()).getJavaMember();
        champ.setAccessible(true);
        champ.set(entite, cle);
        return entite;
    }

    /**
     * Donne à la cible l'état de l'entité, champ par champ. Une référence encore nulle, parce
     * qu'elle naît dans un autre constructeur, reçoit d'abord une valeur : une égalité sur une
     * clé nulle ne prouverait rien.
     */
    private static void copier(Object entite, Object cible) throws Exception {
        for (Class<?> classe = entite.getClass(); classe != Object.class; classe = classe.getSuperclass()) {
            for (Field champ : classe.getDeclaredFields()) {
                if (Modifier.isStatic(champ.getModifiers())) {
                    continue;
                }
                champ.setAccessible(true);
                if (champ.getType() == UUID.class && champ.get(entite) == null) {
                    champ.set(entite, UUID.randomUUID());
                }
                champ.set(cible, champ.get(entite));
            }
        }
    }
}
