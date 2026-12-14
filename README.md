# AutoServ+

Plateforme de gestion pour garage automobile indépendant : prise de rendez-vous en
ligne, suivi des interventions d'atelier, vente de pièces et facturation.

Application web monolithique, mono-tenant, destinée à un seul garage.

## Stack

| Domaine | Technologie |
|---|---|
| Langage | Java 21 (Temurin) |
| Cadre applicatif | Spring Boot 3.5.16 (Web, Data JPA, Security, Validation, Actuator) |
| Base de données | PostgreSQL 16, migrations Flyway |
| Vues | Thymeleaf, HTMX, Bootstrap 5.3.9 compilé au build (feuille du site), `css/autoservplus.css` pour les écrans pas encore migrés |
| Documents PDF | OpenPDF 2.0.5 |
| Internationalisation | FR / NL / EN |
| Tests | JUnit 5, Mockito, Testcontainers |

OpenPDF remplace iText. Depuis la version 5, iText est sous AGPL, dont les obligations
sont incompatibles avec une distribution propriétaire. OpenPDF dérive d'iText 4,
antérieur à ce changement de licence.

## Prérequis

Il faut Java 21 (Temurin recommandé) et Docker, pour la base de données et les tests
d'intégration. Une instance locale de PostgreSQL 16 peut remplacer le conteneur.

Maven n'a pas à être installé : le dépôt fournit le wrapper (`mvnw`, `mvnw.cmd`).

## Démarrage

```bash
git clone https://github.com/Ave-Avak/autoservplus.git
cd autoservplus
docker compose up -d
openssl rand -base64 32                     # une seule fois : conserver la valeur
export MFA_CLE_MAITRE='<valeur conservée>'
./mvnw spring-boot:run -Dspring-boot.run.profiles=demo
```

Sous Windows, employer `mvnw.cmd` et encadrer le paramètre. En PowerShell, la clé se
définit par `$env:MFA_CLE_MAITRE = '<valeur conservée>'` :
`mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=demo"`

La clé maître est requise en local aussi. Sans `MFA_CLE_MAITRE`, l'application refuse de
démarrer, quel que soit le profil, car elle chiffre les secrets du second facteur. Il
faut la générer une fois et la réutiliser à chaque démarrage. Une clé neuve rendrait
illisibles les seconds facteurs déjà enrôlés. `openssl` est fourni avec Git pour Windows.

La feuille du site (`static/css/site.css`) et le script de Bootstrap
(`static/js/bootstrap.bundle.min.js`) ne sont pas dans le dépôt. Maven les produit dans
`target/classes` à la phase `generate-resources`, depuis les sources Sass de
`src/main/scss` et la version de Bootstrap du `pom.xml`. `spring-boot:run` et tout build
Maven passent par cette phase. Lancée autrement, depuis IntelliJ IDEA par exemple,
l'application les cherche sans les trouver et le site s'affiche sans style. Il suffit
alors d'un `mvnw generate-resources` (`mvnw.cmd generate-resources` sous Windows) avant le
premier lancement, puis après chaque modification d'un fichier `.scss`. Dans IntelliJ, la
même commande peut s'ajouter à la configuration de lancement, en tâche « Run Maven Goal »
de la liste « Before launch ».

L'application écoute sur <http://localhost:8080>.

Le profil `demo` charge quinze mois d'activité d'un garage, sur deux exercices, qui
couvrent tous les parcours : 116 clients, 135 véhicules, 32 prestations, 456 rendez-vous
dans leurs sept statuts, 384 dossiers d'atelier, 478 factures et 29 notes de crédit, 142
commandes en ligne, 110 devis, 168 avis, messagerie et notifications. Chaque valeur
est tirée du rang de la ligne, sans hasard, et toute date est relative au jour du
déploiement. Ce jeu de données de démonstration (seed data) suppose une base vierge :
une démonstration se rebascule selon
[`docs/deploiement.md`](docs/deploiement.md#basculer-une-démonstration-sur-une-nouvelle-version).

| Rôle | Adresse | Mot de passe |
|---|---|---|
| Administrateur | `admin@bielle-bleue.test` | `bielle-bleue-atelier-2026` |
| Membre | `marie.dupont@demo.test` | `marie-conduit-une-golf-bleue` |

Les données de démonstration sont fictives : garage, clients, véhicules, articles et
prix. Les adresses de courriel sont en `.test`, un domaine réservé aux essais qui ne
joint personne, et celles des comptes anonymisés en `.invalid`, comme l'application les
écrit. L'historique de démonstration est fictif et couvre quinze mois. Pour qu'il le
puisse, le jeu de données avance sous `demo` la date d'effet des premières versions des CGV, de la
politique cookies et du formulaire de rétractation au début de cet historique, alors que
ces textes ont été rédigés en août 2026. Leur contenu ne change pas.

Le compte administrateur n'existe que sous le profil `demo`, créé par le jeu de données de démonstration (V910).
L'administrateur d'origine de V10 (`admin@autoservplus.be`), dont le mot de passe a été
publié, est suspendu sur toute base, par V45 hors du profil `demo` et par V910 sous ce
profil, et il ne se réactive pas. Un administrateur d'exploitation se crée par lien de
définition, depuis l'écran des comptes du back-office.

### Second facteur de l'administrateur de démonstration

La vérification en deux étapes est obligatoire au back-office, démonstration comprise.
Après le mot de passe, l'application demande un code. Ajoutez le compte dans une
application d'authentification (Google Authenticator, Aegis, 2FAS...) en saisissant à la
main la clé publiée ci-dessous, puis entrez le code à six chiffres qu'elle affiche.

| Clé TOTP publiée | Paramètres |
|---|---|
| `IF2X I32T MVZH MK2E MVWW 6LKU J5KF AMRW` | SHA-1, six chiffres, trente secondes |

Au démarrage sous le profil `demo`, le secret est posé si l'administrateur n'en a pas,
ou si celui en place ne se déchiffre plus après un changement de clé maître. Un secret
lisible n'est jamais réécrit. La base restaurée depuis le dump démarre sans le profil
`demo` : le secret n'y est pas posé, et l'enrôlement est demandé à la première connexion.

> Le profil `demo` ne doit jamais être activé en production. Il crée des comptes dont
> les mots de passe sont publiés dans ce dépôt, et des données fictives.

Sans ce profil, l'application démarre sur une base qui ne contient que les données de
référence (catalogue, postes d'atelier, horaires) et aucun compte membre.

## API

L'API est servie sous `/api/v1`. Sa documentation interactive est à
<http://localhost:8080/api/v1/docs>, le contrat OpenAPI 3.1 à `/api/v1/openapi.json` et
`/api/v1/openapi.yaml`.

La lecture est publique : prestations, produits, garage et créneaux libres, sans clé.

```bash
curl http://localhost:8080/api/v1/prestations
```

L'écriture des produits demande une clé d'API. Aucune clé n'est livrée avec le jeu de
démonstration : une clé publiée dans ce dépôt ouvrirait l'écriture du catalogue à
quiconque le lit, sur toute instance démarrée avec ce jeu. Elle se crée en une minute :

1. Se connecter au back-office avec le compte administrateur ci-dessus.
2. Ouvrir « Paramètres », puis « Clés d'API », puis « Nouvelle clé ».
3. Donner un libellé, cocher « Ajout et modification » et « Suppression », créer.
4. Copier la clé affichée. Elle ne le sera plus : la base n'en garde que l'empreinte.

La clé se présente dans l'en-tête `Authorization`, et nulle part ailleurs :

```bash
curl -X POST http://localhost:8080/api/v1/articles   -H "Authorization: Bearer asp_..."   -H "Content-Type: application/json"   -H "Idempotency-Key: 7a3f9c1d-4e8b-4f2a-9c6d-1b5e7f3a2c8d"   -d '{"code":"BOSCH-0986","libelle":"Filtre à huile","codeCategorie":"P_FILTRES","prixHtva":12.50,"quantiteStock":6}'
```

`docs/api/autoservplus.postman_collection.json` rejoue le parcours complet dans Postman :
lecture, création, renvoi de la même création, remplacement, retrait, puis les refus
(sans clé, clé dans l'adresse, champ hors bornes, catégorie inconnue). Il suffit de coller
la clé dans la variable `clefApi` de la collection. Chaque écriture apparaît au journal
d'audit du back-office, signée par le début de la clé.

## Restaurer la base de démonstration

[`docs/dump_autoservplus.sql`](docs/dump_autoservplus.sql) contient le schéma et le jeu
de démonstration de la version 1.1.0, produits le 14 décembre 2026 sur une base vierge
sous le profil `demo`. Il se restaure sans Maven ni Flyway, puis l'application démarre
sous le profil `demo`, avec la clé maître définie comme à tout démarrage :

```bash
docker compose up -d
docker exec -i autoservplus-db psql -U autoservplus -d autoservplus < docs/dump_autoservplus.sql
export MFA_CLE_MAITRE='<valeur conservée>'
./mvnw spring-boot:run -Dspring-boot.run.profiles=demo
```

Flyway valide les migrations déjà enregistrées et n'en rejoue aucune. Sans le profil
`demo`, l'application refuse de démarrer : les migrations du jeu (`db/demo`) sont en base
mais hors du chemin de Flyway, et leur numéro est inférieur à celui des dernières
migrations de schéma (section « Structure »).

Le dump fige les dates au jour où il a été produit. Restauré plus tard, il montre des
rendez-vous confirmés déjà passés. Pour un jeu aux dates du jour, la base vierge sous le
profil `demo` reste la voie à suivre (section « Démarrage »). L'en-tête du dump détaille
la procédure et ses limites.

## Déploiement

`docker-compose.yml` ne démarre qu'une base de données. C'est le compose de
développement, et il reste tel quel. Le déploiement s'appuie sur des fichiers distincts
(`Dockerfile`, `docker-compose.prod.yml` et `deploy/Caddyfile`), qui démarrent la base,
l'application et un proxy Caddy chargé du HTTPS.

```bash
cp .env.example .env    # puis renseigner DOMAINE, URL_PUBLIQUE, DB_PASSWORD
docker compose -f docker-compose.prod.yml up -d --build
```

Les mêmes fichiers servent à répéter le déploiement sur le poste de développement,
derrière un tunnel Cloudflare, et à déployer sur un serveur. Seule la variable `DOMAINE`
change. La procédure complète figure dans [`docs/deploiement.md`](docs/deploiement.md) :
chargement du jeu de démonstration, mise en service sur un serveur Hetzner, sauvegardes
et limites connues.

L'instance de démonstration remise au jury délivre réellement ses courriels depuis le
12 décembre 2026, par un relais SMTP réglé dans ses variables d'environnement. Sans relais,
le profil `demo` écrit les courriels au journal.

## Tests

```bash
./mvnw verify
```

La commande exécute les tests unitaires (Surefire, suffixe `Test`), les tests
d'intégration (Failsafe, suffixe `IT`) et la vérification de couverture. Sur le commit
`f58a020` de la version 1.1.0, sous Java 21 : 2 242 tests unitaires et 1 579 tests
d'intégration, sans échec, et 94 % des instructions couvertes pour un seuil de JaCoCo
de 60 %.

Les tests d'intégration démarrent un seul PostgreSQL 16 par Testcontainers, partagé par
toutes les classes d'intégration. Docker doit donc être disponible et démarré. Chaque
classe reçoit sa propre base de données dans ce conteneur, avec l'isolation d'un serveur
par classe pour le prix d'un seul.

Une classe d'intégration ouvre les écrans dans Chromium, piloté par Playwright. Au premier
`verify`, Playwright télécharge ses navigateurs hors du dépôt, Firefox et WebKit compris :
un peu plus d'un gigaoctet dans `~/.cache/ms-playwright` (`%LOCALAPPDATA%\ms-playwright`
sous Windows). Pour n'installer que Chromium, environ 750 Mo, lancer d'abord la commande
ci-dessous, puis définir `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1` avant le `verify`.

```bash
./mvnw exec:java -e -D exec.classpathScope=test -D exec.mainClass=com.microsoft.playwright.CLI -D exec.args="install chromium"
```

La planification est désactivée en test. L'ordonnanceur n'y rend aucun service, et chaque
contexte gardait le sien vivant jusqu'à la fin de la machine virtuelle. Le job concerné
(expiration des commandes impayées) est couvert par un test unitaire qui l'appelle
directement, avec une horloge figée.

JaCoCo fait échouer la build sous 60 % d'instructions couvertes sur l'ensemble du projet.

L'intégration continue (GitHub Actions, `.github/workflows/ci.yml`) exécute
`./mvnw -B compile` puis `./mvnw -B verify` sur Ubuntu avec Java 21, à chaque poussée et
à chaque demande de tirage visant `main`.

## Structure

```
src/main/java/be/autoservplus/
├── identite/        comptes, authentification, vérification d'adresse
├── reservation/     véhicules, disponibilités, rendez-vous, export iCalendar
├── intervention/    dossiers d'atelier, machine à six états, accord sur devis
├── catalogue/       prestations, pièces, stock, back-office
├── vente/           panier, commande, paiement
├── devis/           devis tirés du panier, en PDF
├── facturation/     factures, notes de crédit, PDF, archivage
├── retractation/    demandes d'annulation et remboursements
├── legal/           documents contractuels et versionnage du texte
├── rgpd/            export des données, suppression de compte, anonymisation
├── cookies/         consentement par finalité
├── vitrine/         pages publiques (contact, horaires)
├── communication/   courriels transactionnels
├── notification/    notifications applicatives
├── messagerie/      fils de discussion entre membre et garage
├── avis/            avis et modération
├── galerie/         photographies de prestations et d'interventions
├── pilotage/        tableau de bord
├── journal/         journal d'audit
├── comptabilite/    exports comptables
├── importcsv/       import de catalogue
├── api/             API REST : lecture publique, écriture par clé d'API
├── stockage/        stockage des fichiers déposés
├── i18n/            résolution de la langue
├── navigation/      fil d'Ariane des pages
├── common/          types et exceptions partagés
└── config/          sécurité, horloge, propriétés

src/main/resources/db/
├── migration/       schéma et données de référence, toujours appliqués (V1 à V90 et ses sous-versions, puis V993, V997 et V1000 à V1008, sans V34)
└── demo/            jeu de démonstration, appliqué sous le profil `demo` seulement (V897 à V999_1)
```

La séparation entre `migration` et `demo` a une raison. Les tests d'intégration partent
d'une base sans données transactionnelles, et plusieurs vérifient des états initiaux
qu'un jeu de démonstration rendrait faux.

Le numéro V34 est libre, et le trou est voulu. Le jeu de données de démonstration
l'occupait, puis il est devenu `db/demo/V900`. Flyway ne tolère une migration appliquée mais non
résolue (ce qu'est `db/demo` pour toute base démarrée sans le profil `demo`) que si son
numéro dépasse toutes les migrations connues. En dessous, la validation échoue et
l'application refuse de démarrer. Numérotée 34, cette migration n'était tolérée que par un
hasard de numérotation, et la migration suivante l'aurait fait échouer. Une migration ne
se renumérote pas après coup, donc le trou reste.

V16 et V17 portent « demo » dans leur nom alors qu'elles sont toujours appliquées.
L'écart est assumé. Elles sèment le catalogue et les postes d'atelier, sans lesquels la
réservation ne propose aucun créneau. Ce sont donc des données de référence, que leur
nom décrit mal. Une migration déjà appliquée ne se renomme pas, car son empreinte
changerait et Flyway refuserait toute base existante.

## Configuration

Toutes les valeurs sont surchargeables par variable d'environnement. Les valeurs par
défaut conviennent à un poste de développement et ne doivent pas être employées en
production.

| Variable | Défaut | Rôle |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/autoservplus` | Connexion à la base |
| `DB_USER` / `DB_PASSWORD` | `autoservplus` | Identifiants de la base |
| `SERVER_PORT` | `8080` | Port d'écoute |
| `SPRING_PROFILES_ACTIVE` | `dev` | Profil actif |
| `DOMAINE` | *aucun* | Lu par Caddy au déploiement. `:80` sert en HTTP derrière un tunnel. Un nom de domaine déclenche l'obtention d'un certificat Let's Encrypt |
| `COOKIE_SECURE` | `false` | Pose l'attribut `Secure` sur le cookie de session. À mettre à `true` dès que le site est joint en HTTPS |
| `JAVA_OPTS` | `-XX:MaxRAMPercentage=75` | Options de la machine virtuelle Java dans le conteneur |
| `URL_PUBLIQUE` | `http://localhost:8080` | Adresse publique, employée là où une URL absolue est indispensable |
| `FACTURES_ARCHIVE` | `./data/factures` | Répertoire d'archivage des factures (conservation sept ans) |
| `MEDIAS_RACINE` | `./data/uploads` | Répertoire des fichiers déposés |
| `GARAGE_RAISON_SOCIALE`, `GARAGE_TVA`, `GARAGE_BCE`, `GARAGE_IBAN`, etc. | valeurs de démonstration | Identité légale imprimée sur les factures et les mentions légales |
| `GARAGE_LANGUES_DOCUMENTS` | `fr` (`fr,nl` sous `demo`) | Langues des factures et des avoirs, la première par défaut. Elles suivent la région du siège : `nl` en Flandre, `fr` en Wallonie, les deux à Bruxelles. Toute autre valeur fait refuser le démarrage |
| `MOLLIE_API_KEY` | *vide* | Clé ou jeton Mollie. Vide, le paiement passe par une passerelle bouchonnée |
| `MOLLIE_PROFILE_ID` | *vide* | Identifiant de profil Mollie, requis avec un jeton d'organisation |
| `MOLLIE_MODE_TEST` | `true` | Emploie le mode test de Mollie plutôt que des paiements réels |
| `MFA_CLE_MAITRE` | *vide* | Clé AES-256 des secrets du second facteur (`openssl rand -base64 32`). Obligatoire sous tout profil, en local comme en production. Sans elle, le démarrage est refusé |
| `MFA_CLE_VERSION` / `MFA_CLES_PRECEDENTES` | `1` / *vide* | Rotation de la clé : version active, et anciennes clés au format `1:base64` |
| `EXPLOITANT_EMAIL` / `EXPLOITANT_MOT_DE_PASSE` | *vides* | Compte super-administrateur créé au premier démarrage. Son mot de passe doit être changé à la première connexion |

Les valeurs `GARAGE_*` livrées sont des valeurs de démonstration explicites, car une
facture portant un faux numéro de TVA n'est pas une facture. La liste complète figure
dans [`src/main/resources/application.yml`](src/main/resources/application.yml).

Le prestataire de paiement est choisi sur la présence d'un identifiant, et non sur le
profil actif. Sans `MOLLIE_API_KEY`, une passerelle bouchonnée simule le parcours de bout
en bout, ce qui permet de payer une commande et d'obtenir sa facture sans compte Mollie.
Avec un identifiant, les appels partent chez le prestataire.

Aucun secret réel n'est versionné dans ce dépôt.

## Contribution

Les conventions de commit, de branches et de tests sont décrites dans
[CONTRIBUTING.md](CONTRIBUTING.md).

## Contexte et licence

Projet réalisé dans le cadre d'une épreuve intégrée de bachelier en informatique
(ICC Bruxelles, 2025-2026).

Aucune licence n'est déclarée. En l'absence de fichier `LICENSE`, le code reste sous
droit d'auteur exclusif de son auteur, et aucun droit de réutilisation n'est accordé.
