# Conventions de développement d'AutoServ+

## Rythme de dépôt

L'historique Git fait partie du dossier remis. Le règlement de l'épreuve intégrée prévoit
qu'un défaut de dépôt régulier du code sur une plateforme de versioning empêche la
présentation devant le jury.

- Un commit minimum par jour travaillé.
- Un commit par unité de travail achevée : une fonctionnalité, une correction, un test.
- Jamais de commit fourre-tout mêlant plusieurs sujets sans rapport.

## Format des messages

Convention *Conventional Commits*, rédigée en français.

    <type>(<portée>): <ce qui change pour le client, le garage ou le comptable>

    [corps : ce que l'utilisateur voyait avant, puis le pourquoi, au plus trois phrases]

    [pied facultatif : Refs F14, RM-19]

Le titre se comprend sans ouvrir le code : un verbe actif, aucun jargon interne, environ
72 caractères et 90 au plus. On écrit « fix(vente): le client peut de nouveau payer après
un paiement refusé chez Mollie », et non « fix(vente): tentative de paiement restée
ouverte reprise par la page gardée à la création ».

### Types

| Type | Usage |
| --- | --- |
| `feat` | Nouvelle fonctionnalité |
| `fix` | Correction d'anomalie |
| `test` | Ajout ou modification de tests |
| `refactor` | Réécriture sans changement de comportement |
| `docs` | Documentation, Javadoc, README |
| `style` | Mise en forme et typographie, sans changement de sens |
| `build` | Construction : Maven, dépendances, feuille de style compilée, image |
| `chore` | Configuration, outillage |
| `perf` | Amélioration de performance |
| `ci` | Chaîne d'intégration continue |

### Portées

La portée nomme le module ou le sujet touché, sans accent. Portées employées au moins cinq
fois dans l'historique, de la plus fréquente à la moins fréquente (décompte du
14 décembre 2026, `git log`) :

- modules métier : `vente`, `identite`, `reservation`, `intervention`, `catalogue`, `rgpd`,
  `facturation`, `legal`, `rendez-vous`, `retractation`, `api`, `paiement`, `messagerie`,
  `communication`, `pilotage`, `planning`, `notification`, `mfa`, `journal`, `galerie`, `avis`
- écrans : `back-office`, `vitrine`, `navigation`, `site`, `ui`, `gabarits`, `accessibilite`,
  `cookies`
- transverses : `securite`, `config`, `demonstration`, `demo`, `deploiement`, `i18n`, `bd`,
  `tests`, `readme`

Un commit qui touche tout le projet s'écrit sans portée.

### Exemple

    feat(identite): le nouveau membre confirme son adresse par un lien reçu par courriel

    Un compte créé était actif aussitôt, sans preuve que l'adresse appartenait à la
    personne inscrite. Le lien porte un jeton qui expire après vingt-quatre heures, pour
    qu'une adresse saisie par erreur ne reste pas réservée.

    Refs F1

À proscrire : `maj`, `wip`, `divers`, `ça marche`. Un message doit permettre de comprendre le
contenu du commit sans ouvrir le diff.

## Étiquettes de version

| Étiquette | Contenu |
| --- | --- |
| `v0.1.0` | Socle technique |
| `v0.2.0` | Comptes et authentification |
| `v0.2.1` | Verrouillage temporaire et réinitialisation du mot de passe |
| `v0.3.0` | Catalogue |
| `v0.4.0` | Véhicules |
| `v1.0.0` | Version remise avec le rapport écrit, le 26 novembre 2026 |

## Règle sur les tests

Une règle métier se teste dans un test unitaire de l'entité ou du service qui la porte, et
le parcours qui la traverse dans un test d'intégration.

- `*Test.java` : tests unitaires, sans base de données, exécutés par `mvnw test`
- `*IT.java` : tests d'intégration sur PostgreSQL via Testcontainers, exécutés par `mvnw verify`

`mvnw verify` échoue si JaCoCo mesure moins de 60 % des instructions couvertes sur
l'ensemble du projet (`pom.xml`). La classe de démarrage, la configuration et la couche web
sont exclues du calcul : elles se testent de bout en bout, en intégration.

## Avant chaque commit

1. `mvnw test` passe
2. Aucun `System.out.println` ni code mort
3. Aucune chaîne destinée à l'utilisateur en dur : tout passe par `i18n/messages*.properties`
4. Aucun secret dans le code : tout par variable d'environnement