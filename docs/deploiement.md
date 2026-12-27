# Déployer AutoServ+

Ce document décrit deux choses : comment répéter un déploiement complet sur le poste
de développement, et comment déployer sur un serveur. Les deux emploient les mêmes
fichiers : même `Dockerfile`, même `docker-compose.prod.yml`, même `Caddyfile`. Seule
la variable `DOMAINE` diffère.

C'est délibéré. Une répétition qui s'appuierait sur une configuration approchante ne
prouverait rien de celle qui part en production : elle validerait la répétition.

| Mode | `DOMAINE` | Qui termine le HTTPS |
|---|---|---|
| Répétition locale | `:80` | le tunnel `cloudflared` |
| Serveur | `1-2-3-4.sslip.io` | Caddy, par ACME / Let's Encrypt |

---

## A. Prérequis

- Docker Engine et le greffon `compose` : sous Windows, Docker Desktop les fournit
  tous les deux.
- git.
- Un compte Mollie en mode test, pour éprouver le paiement réel : un jeton
  `test_...`, ou un jeton d'organisation `access_...` accompagné de son identifiant de
  profil `pfl_...`.

Sous `dev` et `demo`, le compte Mollie n'est pas indispensable. Sans `MOLLIE_API_KEY`,
l'application se rabat sur une passerelle bouchonnée qui simule le parcours de bout en
bout : on peut payer une commande, obtenir sa facture et demander un remboursement sans
compte chez le prestataire. La page de paiement s'annonce alors comme simulée.

Sous `prod`, le démarrage est refusé sans `MOLLIE_API_KEY`, avec une clé `test_...`, ou
avec un jeton d'accès et `MOLLIE_MODE_TEST=true`. Sur la page de test de Mollie, le payeur
choisit lui-même l'issue du paiement, et une facture numérotée suivrait sans encaissement.
Une répétition sous `prod` demande donc un compte Mollie activé en mode réel. Le paiement
de test s'éprouve sous `demo`.

Ni Java ni Maven n'ont à être installés : la compilation a lieu dans l'image.

---

## B. Répétition locale par tunnel Cloudflare

L'objectif est d'obtenir une adresse publique en HTTPS pointant vers la pile qui
tourne sur le poste. Cela permet d'éprouver ce qu'aucune URL en `localhost` ne permet :
le retour de paiement depuis Mollie, et surtout l'appel du webhook, que Mollie émet
depuis ses propres serveurs et qui ne peut donc pas viser une machine privée.

### 1. Configuration

```bash
cp .env.example .env
```

Puis, dans `.env` :

```
DOMAINE=:80
COOKIE_SECURE=true
DB_PASSWORD=<un mot de passe quelconque, sans caractère dollar>
MFA_CLE_MAITRE=<sortie de : openssl rand -base64 32>
SPRING_PROFILES_ACTIVE=prod
EXPLOITANT_EMAIL=<adresse du compte d'exploitation>
EXPLOITANT_MOT_DE_PASSE=<mot de passe initial, à changer au premier accès>
GARAGE_NOM_COMMERCIAL=<enseigne, ou rien pour reprendre la raison sociale>
GARAGE_RAISON_SOCIALE=<dénomination>
GARAGE_FORME_JURIDIQUE=<SRL, SA... ou rien pour une personne physique>
GARAGE_RUE=<rue du siège>
GARAGE_NUMERO_RUE=<numéro>
GARAGE_CODE_POSTAL=<code postal>
GARAGE_LOCALITE=<localité>
GARAGE_PAYS=Belgique
GARAGE_BCE=<0000.000.000>
GARAGE_RPM=<RPM et siège du tribunal, si une forme juridique est donnée>
GARAGE_TVA=<BE suivi des dix chiffres du BCE>
GARAGE_IBAN=<IBAN du garage>
GARAGE_TELEPHONE=<téléphone>
GARAGE_COURRIEL=<courriel>
GARAGE_LANGUES_DOCUMENTS=<nl en Flandre, fr en Wallonie, fr,nl ou nl,fr à Bruxelles>
HEBERGEUR_NOM=<dénomination de l'hébergeur>
HEBERGEUR_ADRESSE=<adresse postale sur une ligne, pays compris>
HEBERGEUR_SITE=<adresse du site de l'hébergeur>
HEBERGEUR_HORS_UNION=false
SMTP_HOTE=host.docker.internal
SMTP_PORT=1025
SMTP_STARTTLS=false
COURRIEL_EXPEDITEUR=ne-pas-repondre@autoservplus.test
```

Les courriels de la répétition partent vers Mailpit, le serveur de test du
`docker-compose.yml` de développement, démarré depuis la racine du dépôt par
`docker compose up -d mailpit`. Il reçoit tout et ne délivre rien, et sa boîte web est
sur <http://localhost:8025>. Depuis le conteneur de l'application, `host.docker.internal`
désigne le poste sous Docker Desktop. Sous `prod`, le démarrage est refusé sans
`SMTP_HOTE` ni `COURRIEL_EXPEDITEUR` : sans relais, les courriels partiraient au journal,
liens à jeton compris.

Sans `MFA_CLE_MAITRE`, l'application refuse de démarrer, sous tout profil : elle
chiffre les secrets du second facteur, obligatoire pour tout compte du back-office.

La répétition tourne sous `prod`, comme une mise en service réelle, donc avec
l'identité réelle du garage. Sous ce profil, l'application refuse de démarrer si l'une
des onze variables obligatoires manque ou est vide, si `GARAGE_RPM` manque alors que
`GARAGE_FORME_JURIDIQUE` est donnée, si `GARAGE_RPM` ou `GARAGE_RPM_NL` n'a pas la forme
attendue, ou si le numéro d'entreprise, le numéro de TVA ou l'IBAN échoue à sa clé de
contrôle. Le message nomme toutes les variables fautives en une fois.

La mention du registre des personnes morales s'écrit « RPM », ou « RPR » en néerlandais,
suivi du siège du tribunal de l'entreprise dans le ressort duquel la société a son siège
(Code des sociétés et des associations, art. 2:20) : « RPM Bruxelles », « RPR Gent,
afdeling Gent », « RPM Hainaut, division Charleroi ». Le contrôle porte sur cette forme,
en majuscules, et non sur le nom du siège, qui reste libre : une liste des sièges et des
divisions serait périmée à la première réforme de la carte judiciaire. Restent facultatives `GARAGE_NOM_COMMERCIAL`, que remplace alors la raison
sociale, ainsi que `GARAGE_FORME_JURIDIQUE` et `GARAGE_RPM`, pour un garage tenu par une
personne physique.

Les mentions légales nomment l'hébergeur de la plateforme, lu de `HEBERGEUR_NOM`,
`HEBERGEUR_ADRESSE` et `HEBERGEUR_SITE`, et non de la configuration du garage, qui ne
choisit pas le déploiement. Sous `prod`, le démarrage est refusé si l'une des trois manque.
Sous `demo`, elles valent Railway par défaut. `HEBERGEUR_HORS_UNION` dit si l'hébergeur est
établi hors de l'Union : la politique de confidentialité décrit alors son transfert (cadre de
protection des données UE-États-Unis pour Railway) et le registre des traitements le déclare
aux États-Unis. Elle vaut `true` sous `demo` et `false` par défaut, pour Hetzner.

Cinq mentions s'écrivent autrement en néerlandais : la forme juridique, la rue, la
localité, le pays et la mention du registre des personnes morales. Un siège bruxellois,
qui émet ses documents dans les deux langues, en saisit la variante dans
`GARAGE_FORME_JURIDIQUE_NL`, `GARAGE_RUE_NL`, `GARAGE_LOCALITE_NL`, `GARAGE_PAYS_NL` et
`GARAGE_RPM_NL` (« BV », « Brussel », « België », « RPR Brussel »). Ces cinq variables sont
facultatives. Elles servent à toute facture, note de crédit, formulaire de rétractation
ou version des conditions générales rédigée en néerlandais, quel que soit l'ordre donné
à `GARAGE_LANGUES_DOCUMENTS`, et une variable absente laisse la valeur de base. Un siège
flamand n'en a pas besoin : ses valeurs de base sont déjà en néerlandais. Le pays du
client, lui, s'imprime tel qu'il l'a saisi.

`COOKIE_SECURE=true` alors que Caddy sert en clair n'est pas une erreur : ce que voit
le navigateur, c'est le tunnel, et le tunnel est en HTTPS.

`URL_PUBLIQUE` reste vide pour l'instant : l'adresse n'existe pas encore.

> Une variable présente mais vide n'est pas une variable absente. Docker Compose
> transmet une ligne `GARAGE_RUE=` comme une variable définie à la chaîne vide. Sous
> `prod`, le contrôle de démarrage la refuse. Sous `demo`, elle masque la valeur de
> démonstration et vide l'identité sur la facture et les mentions légales, sans erreur.
> Pour chaque variable : la renseigner, ou ne pas l'écrire du tout.
>
> `MOLLIE_PROFILE_ID` mérite la même vigilance, avec une conséquence plus brutale : avec
> un jeton d'accès, un profil vide fait refuser le démarrage, ce qui vaut mieux que
> ses deux alternatives, rompre devant un client ou simuler en silence alors qu'un
> identifiant réel a été fourni.

La liste complète des variables, avec leur rôle et leur valeur sous `demo` et sous `prod`,
est en partie F.

Le commentaire de `.env.example` fait référence pour choisir l'identifiant Mollie (clé
API `test_`/`live_`, jeton d'organisation `access_` ou jeton d'accès avancé) et pour
savoir lequel des trois oblige à renseigner `MOLLIE_PROFILE_ID`.

### 2. Démarrage sur une base vierge

```bash
docker compose -f docker-compose.prod.yml up -d --build
```

La répétition part d'une base vierge, sans dump ni jeu de données de démonstration (seed data), parce que
c'est ce qu'est une mise en service réelle : Flyway crée le schéma et ses données de
référence à partir des seules migrations de `db/migration`. Un volume `postgres` resté
d'une répétition précédente se vide d'abord par `down -v` (étape 6).

La première construction dure plusieurs minutes : elle télécharge les dépendances
Maven. Les suivantes réemploient la couche mise en cache tant que `pom.xml` ne change
pas.

> Le dump ne sert qu'aux serveurs de démonstration, sous `demo` (section C). Il a été
> pris sur une base où ce profil était actif, V900 comprise, et précède les migrations
> de schéma ajoutées depuis. Sous `demo`, Flyway les applique après coup
> (`out-of-order`). Sous `prod`, il les refuserait : de numéro inférieur à V900, elles
> seraient classées « ignorées » et la validation échouerait. Le dump publié est à
> régénérer au gel du code, par `docs/regenerer-dump.sh`.

Vérification :

```bash
curl -s http://localhost/actuator/health     # {"status":"UP"}
docker compose -f docker-compose.prod.yml ps # trois services, app et postgres « healthy »
```

### 3. Ouverture du tunnel

Installation, une seule fois :

```powershell
winget install --id Cloudflare.cloudflared
```

Puis, dans un terminal qui doit rester ouvert :

```bash
cloudflared tunnel --url http://localhost:80
```

`cloudflared` affiche une adresse de la forme
`https://mot-mot-mot-mot.trycloudflare.com`. Aucun compte Cloudflare n'est requis.

> Cette adresse change à chaque relance du tunnel. C'est la principale gêne de ce
> mode : toute interruption impose de reprendre l'étape suivante.

### 4. Report de l'adresse

Dans `.env` :

```
URL_PUBLIQUE=https://mot-mot-mot-mot.trycloudflare.com
```

Puis recharger le seul conteneur applicatif. Ni la base ni le proxy n'ont à
redémarrer :

```bash
docker compose -f docker-compose.prod.yml up -d app
```

Cette variable ne sert pas à l'affichage. Elle construit l'adresse de retour de
paiement et celle du webhook (`URL_PUBLIQUE/webhooks/paiement`). Une valeur périmée
laisse le paiement aboutir chez Mollie sans que la commande soit jamais mise à jour
ici : le membre paie et sa commande reste en attente.

### 5. Parcours à éprouver

Depuis l'adresse `trycloudflare.com`, dans un navigateur :

1. Page d'accueil, page de contact et mentions légales : l'identité et les horaires
   proviennent respectivement des variables `GARAGE_*` et de la table
   `plage_ouverture`.
2. Connexion avec le compte d'exploitation (`EXPLOITANT_EMAIL`). Le premier accès
   impose un nouveau mot de passe et l'enrôlement du second facteur. Depuis le
   back-office, créer une pièce au catalogue : une base vierge n'en porte aucune.
3. Inscription d'un membre. Le courriel de vérification arrive dans la boîte de
   Mailpit, <http://localhost:8025>, avec un lien absolu vers l'adresse
   `trycloudflare.com`.
4. Commande et paiement : ajouter la pièce au panier, valider, payer.
5. Retour sur le site après paiement, puis téléchargement de la facture.
6. Retour du membre et réception du webhook :

   ```bash
   docker compose -f docker-compose.prod.yml logs -f app
   ```

Le retour du membre et le webhook empruntent le même chemin idempotent : le statut est
relu chez Mollie, jamais déduit de ce que la requête affirme. Voir les deux arriver
tour à tour, sans double facture, est ce que cette répétition sert à montrer. Deux
lignes de journal le montrent, une par déclencheur :

```
Notification du prestataire pour le paiement tr_XXXXXXXX : statut relu = REUSSI, commande passee PAYEE, facture emise.
Retour du membre pour la commande CMD-2026-0002 : statut relu chez le prestataire = REUSSI, deja traite, aucune ecriture.
```

L'ordre des deux dépend de qui arrive le premier : Mollie notifie parfois avant que le
navigateur n'ait fini de revenir. Ce qui compte est ailleurs : une seule des deux
porte « facture emise », l'autre dit « deja traite, aucune ecriture ». C'est cela,
l'idempotence, rendue lisible : le second passage relit le même statut et n'écrit rien.
Deux lignes portant toutes deux « facture emise » signaleraient une double émission.

Deux autres fins possibles pour la ligne de retour :

- `statut relu chez le prestataire = aucun, aucune tentative n a quitte le site`, le
  membre est revenu sur une commande dont le paiement n'a jamais été initié.
- rien du tout, précédé d'un `WARN Prestataire de paiement indisponible pour la
  commande ...`, Mollie n'a pas pu être relu. C'est la ligne à chercher quand le
  paiement échoue : elle porte le code HTTP renvoyé par le prestataire.

> Si aucune ligne « Notification du prestataire » n'apparaît, Mollie n'a pas appelé
> le webhook. La cause la plus fréquente est une `URL_PUBLIQUE` périmée : l'adresse du
> tunnel change à chaque relance. Le parcours aboutit malgré tout : c'est le retour du
> membre qui réconcilie, et sa ligne porte alors « facture emise » puisqu'il est le
> premier à constater. Voir « Limites connues ».

Reprendre un paiement sans refaire le panier. Un paiement qui échoue ou qu'on
abandonne ne détruit pas la commande : le panier a été converti, la commande existe,
elle reste `EN_ATTENTE_PAIEMENT` et repayable pendant le délai RM-21 de 30 minutes,
après quoi le job d'expiration l'annule. La reprise se fait depuis « Mes commandes »
ou le détail de la commande, qui portent tous deux le bouton « Procéder au
paiement » :

```
https://<adresse-du-tunnel>/commandes
https://<adresse-du-tunnel>/commandes/<reference>
```

Il reste également sur la page de confirmation
(`/commande/<reference>/confirmation`), point de chute du retour de paiement.

C'est ce qui a permis de relancer le parcours après le blocage CSP, sans reconstituer le
panier. La reprise ne dépend plus de l'historique du navigateur : la colonne
« Paiement » de la liste porte le bouton sur toute commande encore en attente, et le
détail le reprend sous « Documents et démarches ».

### 6. Arrêt

```bash
docker compose -f docker-compose.prod.yml down     # conserve les données
docker compose -f docker-compose.prod.yml down -v  # détruit aussi les volumes
```

> Le nom du projet est fixé dans `docker-compose.prod.yml` (`autoservplus-prod`) et
> non déduit du répertoire courant. Sans cela, un `down -v` lancé depuis un autre
> répertoire viserait un projet fantôme, ne détruirait rien, et l'on croirait repartir
> d'une base neuve alors qu'elle porte l'état précédent.

---

## C. Serveur Hetzner CX22

### 1. Création

Dans la console Hetzner Cloud :

- Image : Ubuntu 24.04
- Type : CX22 (2 vCPU, 4 Go, 40 Go)
- Localisation : Falkenstein ou Nuremberg. L'Allemagne est dans l'Union, ce que le
  registre des traitements affirme des sous-traitants d'hébergement.
- Clé SSH : en déposer une, et ne pas retenir l'authentification par mot de passe.
- Pare-feu : n'ouvrir en entrée que 22, 80 et 443.

Le pare-feu Hetzner agit en amont de la machine. C'est lui qui rend inoffensif l'oubli
le plus courant, celui d'un port de base de données resté ouvert : ici, le compose n'en
publie de toute façon aucun.

### 2. Première connexion et compte de travail

```bash
ssh root@<ip>

adduser autoserv
usermod -aG sudo autoserv
rsync --archive --chown=autoserv:autoserv ~/.ssh /home/autoserv/
```

Travailler en `root` fonctionnerait. Un compte dédié évite qu'une commande distraite
s'exécute avec tous les droits, et laisse une trace de qui a agi.

### 3. Docker

Depuis le dépôt officiel, et non depuis celui d'Ubuntu, dont la version est plus
ancienne et ne fournit pas le greffon `compose` :

```bash
sudo apt update && sudo apt install -y ca-certificates curl
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg \
     -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc

echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] \
https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo $VERSION_CODENAME) stable" \
  | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null

sudo apt update
sudo apt install -y docker-ce docker-ce-cli containerd.io \
                    docker-buildx-plugin docker-compose-plugin

sudo usermod -aG docker autoserv
```

Se déconnecter puis se reconnecter pour que l'appartenance au groupe prenne effet.

> Appartenir au groupe `docker` équivaut à disposer des droits `root` : le démon
> s'exécute avec eux. Il faut le savoir avant d'y ajouter quelqu'un.

### 4. Dépôt et configuration

```bash
git clone https://github.com/Ave-Avak/autoservplus.git
cd autoservplus
cp .env.example .env
nano .env
```

Pour une machine d'adresse `203.0.113.7` :

```
DOMAINE=203-0-113-7.sslip.io
URL_PUBLIQUE=https://203-0-113-7.sslip.io
COOKIE_SECURE=true
DB_PASSWORD=<mot de passe long, propre à cette machine>
MFA_CLE_MAITRE=<sortie de : openssl rand -base64 32, propre à cette machine>
SPRING_PROFILES_ACTIVE=demo
```

Sauvegarder `MFA_CLE_MAITRE` hors de la machine, et à part des sauvegardes de la
base. La perdre rend indéchiffrables tous les seconds facteurs enrôlés. La ranger avec
la base redonnerait d'un coup ce que le chiffrement sépare.

`sslip.io` résout un nom en l'adresse IP qu'il contient. Il n'y a donc aucun
enregistrement DNS à créer pour obtenir un certificat Let's Encrypt valable, ce qui
permet de servir en HTTPS avant d'avoir acheté un domaine. Le jour où un vrai domaine
existera, il suffira de faire pointer son enregistrement `A` vers la machine et de
changer ces deux lignes.

Ce serveur est un déploiement de démonstration : il tourne sous `demo`, comme Railway.
Ce profil fournit l'identité d'un garage de démonstration, dont le numéro d'entreprise
est faux exprès, et aucune ligne `GARAGE_*` ne doit figurer dans `.env` : une ligne vide
masquerait la valeur de démonstration. `demo` publie aussi des mots de passe et un
secret de second facteur, il ne sert donc jamais à une mise en service réelle.

Pour une mise en service réelle, `SPRING_PROFILES_ACTIVE=prod` et les variables
`GARAGE_*` de la répétition locale (section B.1), renseignées avec l'identité réelle du
garage. Sans elles, le démarrage est refusé.

### 5. Démarrage

Le serveur de démonstration charge le dump avant le premier démarrage, ce que la
répétition locale ne fait plus. Le dump publié précède les dernières migrations de
schéma : sous `demo`, Flyway les applique après lui. Il est à régénérer au gel du code.

```bash
docker compose -f docker-compose.prod.yml up -d postgres
docker compose -f docker-compose.prod.yml exec -T postgres \
    psql -U autoservplus -d autoservplus < docs/dump_autoservplus.sql
docker compose -f docker-compose.prod.yml up -d --build
```

Charger le dump reste un choix de démonstration. Pour une mise en service réelle,
sauter cette étape : Flyway crée alors le schéma et ses données de référence, sans
aucun compte membre ni mot de passe publié.

> La construction compile l'application sur le serveur. Sur un CX22, comptez
> plusieurs minutes, l'essentiel étant le téléchargement des dépendances Maven. C'est
> le prix d'un déploiement sans registre d'images. Il n'est payé qu'une fois, les
> constructions suivantes réemployant la couche de dépendances.

### 6. Vérification

```bash
docker compose -f docker-compose.prod.yml ps
docker compose -f docker-compose.prod.yml logs caddy | grep -i certificate
curl -I https://203-0-113-7.sslip.io
```

L'obtention du certificat prend quelques secondes après le premier démarrage. Tant
qu'elle n'a pas abouti, le site répond en erreur TLS, et il suffit d'attendre. Si elle se
prolonge, la cause est presque toujours l'une des deux suivantes :
le port 80 n'est pas joignable depuis l'extérieur, alors qu'ACME s'en sert pour la
vérification, ou `DOMAINE` ne résout pas vers cette machine.

Liste de contrôle avant de considérer le déploiement fait :

- [ ] `docker compose -f docker-compose.prod.yml ps` : trois services, `app` et
      `postgres` marqués `healthy`.
- [ ] `curl -I https://<domaine>` : réponse `200`, certificat accepté sans avertissement.
- [ ] `http://<domaine>` redirige vers `https://`.
- [ ] La page de contact affiche l'identité et les horaires attendus.
- [ ] Connexion avec un compte, puis téléchargement d'une facture.
- [ ] En-tête `Strict-Transport-Security` présent dans la réponse.
- [ ] Le paiement aboutit et la commande passe à « payée », donc le webhook a été reçu.
- [ ] `.env` n'est pas versionné : `git status` ne le mentionne pas.
- [ ] Démonstration : `SPRING_PROFILES_ACTIVE=demo`, aucune ligne `GARAGE_*` dans `.env`.
- [ ] Mise en service réelle : `SPRING_PROFILES_ACTIVE=prod`, jamais `demo`, et les
      variables `GARAGE_*` renseignées avec l'identité réelle du garage.
- [ ] Les mentions légales et une facture portent la dénomination, la forme juridique
      et la mention RPM attendues.

---

## D. Exploitation

### Mettre à jour

```bash
cd ~/autoservplus
git pull
docker compose -f docker-compose.prod.yml up -d --build
```

L'application est reconstruite et redémarrée. La base et le proxy ne bougent pas. Les
volumes survivent. L'interruption dure le temps du démarrage (une trentaine de
secondes) et l'arrêt est propre : l'ordre d'arrêt atteint bien la machine virtuelle
Java, qui laisse ses requêtes en cours se terminer et referme proprement son pool de
connexions.

### Basculer une démonstration sur une nouvelle version

Une démonstration (Railway ou serveur sous `demo`) bascule toujours sur une base vierge,
jamais sur une base qui a servi. Les données d'amorçage de `db/demo` se jouent sous le seul profil
`demo` et supposent une base où elles sont seules : V923 pose des rendez-vous à venir sur des
postes et des heures fixés d'avance, que la contrainte de non-chevauchement refuse dès
qu'un rendez-vous réel occupe le même poste. V931 et V990 suspendent le déclencheur qui
protège les factures émises : V990 renumérote toutes les factures de la base dans l'ordre
de leurs dates, V931 y fige le véhicule et l'adresse du client. Dans le jeu de données d'une
base vierge, ces factures sont fictives et aucun client ne les a reçues. Sur une base qui a
servi, ce serait réécrire des factures envoyées. En production réelle (`prod`), `db/demo`
n'est jamais chargé et aucune migration ne touche au déclencheur.

Avant de commencer, noter le déploiement actif : c'est le point de retour. Mesurer la
durée de chaque étape.

1. Sauvegarder la base, puis vérifier que le fichier se relit :

   ```bash
   pg_dump --format=custom --no-owner --file=demo-avant-bascule.dump "$URL_BASE"
   pg_restore --list demo-avant-bascule.dump | head
   ```

   `$URL_BASE` est l'adresse de connexion de la base. Sur Railway, la base n'est pas
   exposée par défaut, et les sauvegardes du service demandent l'offre Pro. Sans offre Pro,
   la sauvegarde passe par SSH dans le conteneur de la base, qui ne l'expose pas. Il faut
   une clé enregistrée sur le compte Railway, une seule fois :

   ```bash
   ssh-keygen -t ed25519 -f ~/.ssh/railway_ed25519
   railway ssh keys add
   railway link                  # projet et environnement de la démonstration
   ```

   `railway ssh` seul échoue au premier accès (« Host key verification failed ») : il ne
   peut pas faire confirmer la clé du serveur `ssh.railway.com`. Railway ne publie pas
   l'empreinte de cette clé et indique qu'elle peut changer. La comparer à celle relevée le
   5 décembre 2026, avant la première connexion :

   ```bash
   ssh-keyscan -t ed25519 ssh.railway.com | ssh-keygen -lf -
   # 256 SHA256:+S1xg92FrnHz6pY3bpkmh1OGtWQGNANXilPzlxA7B1g ssh.railway.com (ED25519)
   ```

   Si elle diffère, s'arrêter et passer par l'accès public décrit plus bas. Sinon, écrire le
   bloc de connexion du service dans un fichier à part, et accepter la clé du serveur dans
   un fichier à part aussi, sans toucher au `known_hosts` du poste. Ces commandes se lancent
   depuis Git Bash, jamais depuis Windows PowerShell : la barre oblique inverse n'y continue
   pas la ligne, et la redirection `>` y réencode la sortie en UTF-16, ce qui corrompt le
   fichier de sauvegarde.

   ```bash
   railway ssh config --service <service PostgreSQL> -i ~/.ssh/railway_ed25519 \
       --path ./ssh_config_railway
   ssh -F ./ssh_config_railway -o StrictHostKeyChecking=accept-new \
       -o UserKnownHostsFile=./known_hosts_railway railway-<service en minuscules> \
       'pg_dump --format=custom --no-owner -U "$PGUSER" -d "$PGDATABASE"' > demo-avant-bascule.dump
   pg_restore --list demo-avant-bascule.dump | head
   ```

   Éprouvé le 5 décembre 2026 sur « recette » : une seconde, 684 194 octets, 760 entrées
   lues par `pg_restore --list`, et une restauration à blanc qui retrouve le schéma et ses
   lignes. Ouvrir l'accès public de la base le temps de la sauvegarde est l'autre voie :
   la base reste derrière son mot de passe, mais elle est joignable d'Internet pendant ce
   temps. Une démonstration qui n'a reçu que des essais peut se passer de sauvegarde, une
   base qui a servi devant un tiers non.

2. Arrêter l'application, pour qu'aucune requête n'écrive pendant la remise à zéro (sur
   Railway, retirer le déploiement actif du service de l'application). Jamais le service
   PostgreSQL : arrêté, il se relance par un nouveau déploiement de son image, qui garde son
   volume et ses identifiants, mais la remise à zéro attend alors qu'il soit de nouveau prêt.

3. Vider la base sans supprimer le service qui l'héberge, pour garder ses identifiants
   et l'adresse que l'application lit. Sur Railway, l'onglet Data du service PostgreSQL
   permet de lancer les mêmes instructions sans exposer la base :

   ```bash
   psql "$URL_BASE" -c "DROP SCHEMA public CASCADE" -c "CREATE SCHEMA public"
   psql "$URL_BASE" -c "\dt"     # aucune table
   ```

4. Relire les variables de l'application sans les changer : `SPRING_PROFILES_ACTIVE=demo`,
   Mollie en mode test, `URL_PUBLIQUE`, `MFA_CLE_MAITRE`. Au démarrage, le profil `demo`
   pose le secret du second facteur de l'administrateur de démonstration.

5. Déployer la nouvelle version, seulement maintenant. Sur Railway, chaque poussée de la
   branche redéploie : poussée avant l'étape 3, elle jouerait les nouvelles migrations sur
   l'ancienne base. Au démarrage, Flyway crée le schéma et joue le jeu de données de
   démonstration dans l'ordre des numéros, jusqu'à V999, puis V1000 à V1008, migrations du
   schéma. Le journal se termine par la version du schéma et le démarrage de l'application.

Contrôles d'après bascule :

```sql
SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1; -- 1008
SELECT count(*) FROM flyway_schema_history WHERE NOT success;              -- 0
SELECT count(*) FROM rdv WHERE statut IN ('HONORE', 'ABSENT', 'EXPIRE')
   AND fin > now();                                                         -- 0
SELECT count(*) FROM rdv WHERE statut IN ('EN_ATTENTE', 'CONFIRME')
   AND debut < now();                                                       -- 0
SELECT count(*) FROM (SELECT date_emission, lag(date_emission) OVER
   (PARTITION BY exercice ORDER BY sequence_annuelle) AS precedente FROM facture) f
 WHERE f.precedente > f.date_emission;                                      -- 0
```

Puis, dans le navigateur : connexion des deux comptes du README, second facteur compris,
une réservation qui prend le numéro suivant de l'année, une facture d'atelier en PDF, une
notification qui ouvre son objet, un paiement en mode test jusqu'au retour de Mollie, les
photos du catalogue.

Retour arrière, si le déploiement échoue ou qu'un contrôle bloque : vider de nouveau la
base (étape 3), restaurer la sauvegarde, puis redéployer la version notée au départ.

```bash
pg_restore --no-owner --dbname="$URL_BASE" demo-avant-bascule.dump
# sans accès public, par le même bloc de connexion que la sauvegarde :
ssh -F ./ssh_config_railway -o UserKnownHostsFile=./known_hosts_railway \
    railway-<service en minuscules> \
    'pg_restore --no-owner -U "$PGUSER" -d "$PGDATABASE"' < demo-avant-bascule.dump
```

Éprouvé le 5 décembre 2026 sans toucher à la base de l'application : la sauvegarde prise
avant la deuxième répétition, restaurée par ce bloc SSH dans une base temporaire du même
conteneur (`CREATE DATABASE`, `pg_restore -d <base temporaire>`), retrouve en six secondes
le schéma à V990, 110 comptes, 467 factures, 27 notes de crédit et 456 rendez-vous. La
base temporaire est ensuite supprimée.

Une migration de `db/demo` ne se joue jamais seule sur une base déjà amorcée. Chacune lit le
jeu de données tel que les précédentes l'ont laissé au jour du déploiement et date ses lignes
par rapport à lui. Le 6 décembre 2026, le déploiement de nouvelles migrations de
démonstration sur la base de « recette », amorcée la veille, a échoué dans V994 (« aucun
rendez-vous pour le paiement arrivé sur incident »). La base a été vidée et la démonstration
rebasculée en entier. Sur base vierge, les 139 migrations sont passées sans échec.

La bascule du jury est prévue le samedi 12 décembre 2026 à 10:00. Le jeu de démonstration
dépend de l'heure où il est joué, et cette heure est l'une des six où `GraineAHeureDecaleeIT`
le joue à chaque build, sous une horloge de base décalée.

Après la bascule du jury, aucune nouvelle migration de démonstration ne part sur son instance. Une correction du jeu de démonstration demande une nouvelle bascule
complète, sur base vierge, avec la sauvegarde et les contrôles ci-dessus.

#### Journée du samedi 12 décembre 2026

Avant la bascule, sur l'instance du jury : clés Turnstile émises par Cloudflare pour l'adresse
de cette instance (`TURNSTILE_CLE_SITE`, `TURNSTILE_CLE_SECRETE`, de la même paire),
`DB_POOL_MAX` réglé sur l'offre PostgreSQL. Courriels, base, volume et mise en veille sont
décrits plus bas, dans « Instance du jury sur Railway ». Liste complète des variables en partie F.

L'instance suit la branche `groupe/i-vitrine-demonstration`, déploiement automatique coupé :
aucune poussée ne la redéploie avant ou pendant la bascule, et la fusion dans `main` vient après.

1. Sauvegarde de la base de l'instance, relue par `pg_restore --list` (étape 1 ci-dessus).
2. 10:00 : bascule complète sur base vierge, étapes 2 à 5 ci-dessus.
3. Contrôles d'après bascule : dernière version 1008, aucun échec Flyway, requêtes de contrôle.
4. Connexion de chaque compte du README sur l'instance, second facteur compris.
5. Parcours courts : une réservation, un paiement Mollie de test jusqu'au retour, une facture
   d'atelier en PDF, une notification qui ouvre son objet, les photos du catalogue. La page
   d'inscription montre le widget Turnstile, et une inscription aboutit : une clé de site sans
   sa clé secrète, ou émise pour une autre adresse, se voit ici et pas ailleurs. Puis un
   courriel réel : une demande de réinitialisation du mot de passe vers une boîte que l'on
   consulte, reçue en moins de cinq minutes, hors du dossier des indésirables, le lien ouvrant
   la page de l'instance.
6. Redéploiement de contrôle : les PDF et les photos sont toujours servis, preuve que le
   volume `/data` est monté.
7. Commits de documentation (dump régénéré, README, ce guide), sans changement de code.
8. Fusion dans `main`. Le dernier verify complet porte sur `aaac101`. Les commits suivants ne
   changent que des commentaires et des documents, et les classes compilées sont identiques
   octet pour octet, ce que `javap` prouve commit par commit.
9. Tag `v1.1.0` et archive `.zip` faite sur ce tag.
10. Retrait de la clé SSH Railway et des deux fichiers de connexion, ci-dessous.

Après la dernière bascule de la démonstration (celle du jury), retirer la clé du compte
Railway et effacer les deux fichiers de connexion :

```bash
railway ssh keys remove
rm ./ssh_config_railway ./known_hosts_railway
```

#### Instance du jury sur Railway, état au 12 décembre 2026

Ce qui a changé sur l'instance le 12 décembre 2026, sans aucune valeur secrète : les variables
sont nommées ici, leurs valeurs vivent dans Railway seulement.

- Offre Railway passée de Hobby à Pro le 12 décembre. Hobby bloque le SMTP sortant (ports
  25, 465, 587 et 2525) : chaque envoi finissait en `SocketTimeoutException` au bout des 5 s
  de `SMTP_DELAI_CONNEXION`. Retour prévu en Hobby après l'oral. Le relais repasse alors au
  journal, en retirant `SMTP_HOTE`.
- Courriels par le relais SMTP de Gmail, `smtp.gmail.com`, port 587, STARTTLS, authentifié par
  un mot de passe d'application (`SMTP_HOTE`, `SMTP_PORT`, `SMTP_IDENTIFIANT`, `SMTP_SECRET`,
  `COURRIEL_EXPEDITEUR`). C'est un réglage de démonstration : Brevo reste le relais prévu
  pour une production réelle (section « Courriels »).
- Base sur un nouveau service PostgreSQL 16, `Postgres-cJj9`, la version du développement et
  des tests. `DB_URL`, `DB_USER` et `DB_PASSWORD` sont des références Railway aux variables
  de ce service, jamais des valeurs recopiées.
- Volume monté sur `/data` dans le service de l'application (`FACTURES_ARCHIVE=/data/factures`,
  `MEDIAS_RACINE=/data/uploads`), avec `RAILWAY_RUN_UID=0`. Railway monte ses volumes au nom
  de root, et le compte sans privilège de l'image (`autoserv`, `Dockerfile`) ne pourrait pas y
  écrire. L'application tourne donc sous root sur cette instance, écart limité à la
  démonstration. Preuve du 12 décembre : les factures 2026-0407 et 2026-0408 ont survécu à un
  redéploiement.
- Mise en veille coupée sur l'application et sur `Postgres-cJj9`.
- Point de retour : l'ancien service PostgreSQL (PostgreSQL 18), intact et en veille. Pour
  revenir, remettre `DB_URL`, `DB_USER` et `DB_PASSWORD` sur ses références, puis redéployer
  `a941c10`.

### Sauvegarder

La base et l'archive des factures sont à sauvegarder. La seconde est une obligation
légale de conservation de sept ans (Code TVA art. 60, tel que modifié par la loi du
18 décembre 2025 portant des dispositions diverses) : elle ne se reconstruit pas.

```bash
sudo mkdir -p /var/backups/autoservplus
sudo chown autoserv:autoserv /var/backups/autoservplus
```

`/home/autoserv/sauvegarde.sh` :

```bash
#!/bin/bash
set -euo pipefail

DEST=/var/backups/autoservplus
HORODATAGE=$(date +%Y%m%d-%H%M%S)
cd /home/autoserv/autoservplus

# --clean --if-exists : le fichier se restaure sur une base non vide sans intervention.
docker compose -f docker-compose.prod.yml exec -T postgres \
    pg_dump -U autoservplus --clean --if-exists autoservplus \
    | gzip > "$DEST/base-$HORODATAGE.sql.gz"

docker run --rm \
    -v autoservplus-prod_factures:/data:ro \
    -v "$DEST":/sauvegarde \
    alpine tar czf "/sauvegarde/factures-$HORODATAGE.tar.gz" -C /data .

# Rétention de quatorze jours. Le disque du CX22 fait 40 Go ; sans purge, il se
# remplit sans bruit et c'est PostgreSQL qui s'arrête en premier.
find "$DEST" -name '*.gz' -mtime +14 -delete
```

```bash
chmod +x /home/autoserv/sauvegarde.sh
crontab -e
```

```
30 3 * * * /home/autoserv/sauvegarde.sh >> /var/log/autoserv-sauvegarde.log 2>&1
```

Restaurer :

```bash
gunzip -c /var/backups/autoservplus/base-20260825-033000.sql.gz \
  | docker compose -f docker-compose.prod.yml exec -T postgres \
        psql -U autoservplus -d autoservplus
```

> Une sauvegarde dont la restauration n'a jamais été essayée n'est pas une sauvegarde.
> L'essayer une fois, sur la répétition locale plutôt que sur le serveur.

### Où vivent les données

Rien de ce qui compte n'est dans le répertoire de déploiement. Tout est dans des
volumes nommés, qui survivent à `down`, à `git pull` et à la reconstruction de l'image :

| Volume | Contenu | Perte si supprimé |
|---|---|---|
| `autoservplus-prod_pgdata` | base de données | tout le métier |
| `autoservplus-prod_factures` | factures et notes de crédit PDF | archive légale de sept ans |
| `autoservplus-prod_uploads` | photographies déposées | galerie |
| `autoservplus-prod_caddy_data` | certificat TLS et sa clé | nouvelle émission, dans la limite des quotas Let's Encrypt |

Seul `docker compose down -v` les détruit, jamais `down` seul.

### Journaux

```bash
docker compose -f docker-compose.prod.yml logs -f app
docker compose -f docker-compose.prod.yml logs --since 1h caddy
```

Docker ne purge rien par défaut : sur un disque de 40 Go, les journaux d'un service qui
tourne des mois finissent par le remplir. Poser une limite dans
`/etc/docker/daemon.json` :

```json
{
  "log-driver": "json-file",
  "log-opts": { "max-size": "10m", "max-file": "3" }
}
```

```bash
sudo systemctl restart docker
```

La limite ne vaut que pour les conteneurs créés ensuite : recréer la pile après ce
changement.

### Courriels

L'application remet ses courriels, en texte brut, à un relais SMTP. Le fournisseur est
un réglage, aucun appel ne lui est propre :

| Variable | Rôle |
|---|---|
| `SMTP_HOTE` | hôte du relais. Vide : courriels écrits au journal, refusé sous `prod` |
| `SMTP_PORT` | 587 par défaut |
| `SMTP_IDENTIFIANT`, `SMTP_SECRET` | authentification, quand le relais en demande une |
| `SMTP_STARTTLS` | `true` par défaut, chiffrement exigé avant l'authentification |
| `COURRIEL_EXPEDITEUR` | adresse d'expédition, obligatoire sous `prod` |
| `SMTP_DELAI_CONNEXION`, `SMTP_DELAI_LECTURE` | 5 s et 10 s par défaut |

Un courriel part après la validation de la transaction qui l'a demandé, dans la même
requête : les délais bornent ce qu'un relais lent fait attendre au visiteur. Un échec de
remise est journalisé avec le type du courriel et la cause, jamais avec son corps, qui
peut porter un lien à jeton.

En production, le relais prévu est Brevo : `smtp-relay.brevo.com`, port 587, STARTTLS.
L'identifiant et le secret sont ceux de l'onglet SMTP du compte, distincts de la clé
API. Avant le premier envoi :

1. Accepter l'accord de sous-traitance de Brevo (RGPD art. 28) : les adresses et les
   prénoms des membres lui sont transmis.
2. Authentifier le domaine d'expédition par les enregistrements que Brevo fournit : SPF,
   DKIM, et une politique DMARC. Sans eux, Gmail et Yahoo refusent ou classent en
   indésirables. Un expéditeur sur une adresse gratuite n'est pas une solution, DMARC le
   rejette.
3. Désactiver le suivi des ouvertures et des clics dans les paramètres du compte. Le
   suivi des ouvertures insère un pixel, un traceur que la page cookies ne couvre pas,
   et le suivi des clics réécrit les liens, ce qui ferait passer les liens à jeton par
   un domaine de Brevo.

Brevo documente aussi des en-têtes SMTP propres à son relais, qui règlent certains
comportements message par message. L'application n'en émet aucun : le réglage du compte
fait foi, et changer de fournisseur reste une affaire de variables.

Un serveur de démonstration en ligne peut passer par Mailtrap Email Testing. La boîte de
test capte les courriels sans les délivrer, et chaque message s'y lit avec ses liens :
`SMTP_HOTE=sandbox.smtp.mailtrap.io`, port 587 ou 2525, identifiants de la boîte. Sans
relais, le profil `demo` écrit les courriels au journal.

Le poste de développement passe par Mailpit, service `mailpit` du `docker-compose.yml`, ports
liés à `localhost` seulement. `SMTP_HOTE=localhost`, `SMTP_PORT=1025`,
`SMTP_STARTTLS=false`, boîte sur <http://localhost:8025>.

### Clé maître du second facteur

`MFA_CLE_MAITRE` chiffre (AES-256-GCM) les secrets TOTP en base. Sans elle,
l'application refuse de démarrer, sous tout profil.

Générer, une fois par machine, jamais recopiée d'un poste à l'autre :

```bash
openssl rand -base64 32
```

La valeur doit décoder en exactement 32 octets. Toute autre longueur arrête le
démarrage avec un message qui le dit.

Sauvegarder à part de la base. La clé se range hors de la machine (gestionnaire de
mots de passe, coffre hors ligne) et jamais dans `/var/backups/autoservplus` ni dans
la même archive que `base-*.sql.gz`. Qui détient le dump sans la clé ne lit aucun secret.
Qui détient les deux les lit tous. Une sauvegarde de la base restaurée sans sa clé rend
le second facteur inutilisable pour tous les comptes enrôlés.

Rotation. La nouvelle clé prend un numéro de version supérieur. L'ancienne reste
lisible le temps de la migration :

```
MFA_CLE_MAITRE=<nouvelle clé>
MFA_CLE_VERSION=2
MFA_CLES_PRECEDENTES=1:<ancienne clé>
```

Plusieurs anciennes clés se séparent par des virgules (`1:<clé>,2:<clé>`). Après
`docker compose -f docker-compose.prod.yml up -d`, chaque connexion réussie par code
TOTP rechiffre le secret du compte sous la clé active : une connexion par code de
secours ne le fait pas. Ce qui reste à migrer :

```sql
SELECT mfa_cle_version, count(*) FROM utilisateur
 WHERE mfa_secret_chiffre IS NOT NULL GROUP BY mfa_cle_version;
```

L'ancienne clé ne quitte `MFA_CLES_PRECEDENTES` qu'une fois son compte à zéro. Un compte
qui ne se connecte plus la retient indéfiniment : la garder, ou réinitialiser ce compte.

Perte de la clé. Aucun secret enrôlé ne se déchiffre plus : chaque compte concerné
voit « La vérification n'a pas pu aboutir » à la connexion, et le journal de
l'application porte une ligne `ERROR` « Secret TOTP indechiffrable » avec la référence
du compte. Aucun échec n'est compté, aucun code de secours n'est essayé.

1. Générer une nouvelle clé, sous une version supérieure à celle qui est perdue, et
   laisser `MFA_CLES_PRECEDENTES` vide. Redémarrer.
2. Le super-administrateur est lui-même concerné, son second facteur étant obligatoire :
   lui appliquer la procédure ci-dessous, puis se connecter et se réenrôler.
3. Il réinitialise ensuite chaque compte touché depuis sa fiche
   (`/admin/comptes/<référence>`, « Réinitialiser la vérification en deux étapes ») :
   sessions fermées, titulaire averti, nouvel enrôlement imposé aux comptes du
   back-office à leur connexion suivante. La liste :

   ```sql
   SELECT reference, email, type_utilisateur FROM utilisateur
    WHERE mfa_cle_version = 1;   -- la version perdue
   ```

Perte du seul super-administrateur : téléphone et codes de secours perdus, ou clé
perdue. Personne ne peut le réinitialiser depuis l'application : un super-administrateur
ne réinitialise pas son propre second facteur. La procédure passe par la base, sur la
machine, par quelqu'un qui en détient l'accès :

```bash
docker compose -f docker-compose.prod.yml exec -T postgres \
    psql -U autoservplus -d autoservplus -v ON_ERROR_STOP=1 \
         -v adresse='exploitant@garage.be' <<'SQL'
BEGIN;

-- Un seul super-administrateur vivant sous cette adresse, sinon \gset echoue et
-- ON_ERROR_STOP arrete tout avant la moindre ecriture.
SELECT id AS compte
  FROM utilisateur
 WHERE lower(email) = lower(:'adresse')
   AND type_utilisateur = 'SUPER_ADMINISTRATEUR'
   AND deleted_at IS NULL \gset

UPDATE utilisateur
   SET mfa_secret_chiffre  = NULL,
       mfa_cle_version     = NULL,
       mfa_active_le       = NULL,
       mfa_dernier_pas     = NULL,
       mfa_echecs          = 0,
       mfa_verrouillages   = 0,
       verrouille_jusqu_a  = NULL,
       tentatives_echouees = 0,
       updated_at          = now(),
       updated_by          = 'procedure-exploitation'
 WHERE id = :compte;

UPDATE code_secours
   SET invalide_le = now(), updated_at = now()
 WHERE utilisateur_id = :compte
   AND consomme_le IS NULL
   AND invalide_le IS NULL;

INSERT INTO evenement_securite_compte (utilisateur_id, type, horodatage, auteur_id)
VALUES (:compte, 'MFA_REINITIALISE', now(), NULL);

COMMIT;
SQL
```

Sortie attendue : `UPDATE 1`, `UPDATE n` (codes de secours encore utilisables),
`INSERT 0 1`, `COMMIT`. Une adresse inconnue, ou celle d'un simple administrateur,
s'arrête sur `no rows returned for \gset` sans rien écrire. La trace apparaît au journal
de sécurité de la fiche avec l'auteur « Système » : le geste ne vient d'aucun compte de
l'application. À la connexion suivante, le mot de passe conduit à l'enrôlement d'un
nouveau second facteur. Si le téléphone a pu être volé, redémarrer l'application
(`docker compose -f docker-compose.prod.yml restart app`) : les sessions vivent en
mémoire, et la base ne les atteint pas.

---

## E. Limites connues

Elles sont énumérées ici pour être opposables, non pour être découvertes en
démonstration.

- Brevo n'est pas activé. L'application remet ses courriels à tout relais SMTP, mais
  l'activation de Brevo attend un domaine authentifié (section « Courriels »). D'ici là,
  la production n'a pas de relais. L'instance du jury délivre ses courriels par le relais
  de Gmail depuis le 12 décembre 2026, sous l'offre Pro de Railway (« Instance du jury sur
  Railway »). Un autre serveur de démonstration écrit ses courriels au journal ou les
  remet à Mailtrap.

- Mollie fonctionne en mode test sur le serveur de démonstration, sous `demo` :
  `MOLLIE_MODE_TEST=true`, aucun mouvement d'argent réel. Clé absente, une passerelle
  bouchonnée prend le relais et la chaîne marchande reste parcourable de bout en bout.
  Sous `prod`, ni la clé absente ni le mode test ne sont admis.

- Un remboursement accepté par Mollie est compté comme fait. Mollie notifie ensuite son
  passage à `processing`, `refunded` ou `failed` par l'adresse de notification du paiement.
  Seul l'échec change quelque chose : le paiement passe « remboursement non abouti », le
  garage et le client sont prévenus, et le garage note un virement (V1003).

- Aucune sauvegarde hors site. Les archives décrites plus haut vivent sur le disque
  de la machine qu'elles sauvegardent. Un serveur perdu les emporte. Les recopier
  ailleurs (Hetzner Storage Box, ou tout autre stockage distant) est le complément
  qui manque, et il manque volontairement : il suppose des identifiants à gérer.

- Aucun instantané de machine. Hetzner en propose. Aucun n'est programmé.

- `sslip.io` est provisoire. Il rend le HTTPS possible sans domaine, mais il fait
  dépendre le site d'un service tiers pour la résolution, et l'adresse contient l'IP :
  donc changer de machine change l'adresse publique. À remplacer par un domaine.

- Le contenu légal n'a pas été relu par un juriste. Les trois pages le signalent par
  une bannière. Des conditions générales mal rédigées sont inopposables, ce qui est pire
  qu'une absence de conditions générales.

- Mono-tenant. Une pile sert un garage. Deux garages demandent deux déploiements.

- Aucune supervision. Ni métrique, ni alerte, ni identifiant de corrélation dans les
  journaux. Une panne se constate en consultant le site.

## F. Variables d'environnement

Toutes les variables que lit `src/main/resources/application.yml`, relevé du 2026-12-10.
`application-dev.yml` n'en lit aucune. Sous `demo`, les variables `GARAGE_` et
`COURRIEL_EXPEDITEUR` valent l'identité de démonstration, et les quatre `HEBERGEUR_` valent
Railway, quand elles ne sont pas écrites. Sous `prod`, une variable obligatoire absente ou
vide fait refuser le démarrage, et le message les nomme toutes. Une ligne présente mais vide
n'est pas une ligne absente (partie B.1) : renseigner, ou ne pas écrire.

| Variable | Rôle | Sous `demo` | Sous `prod` | Obligatoire |
|---|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | Profil de l'application. `demo` sème le jeu de démonstration, `prod` exige l'identité réelle et refuse les réglages de test. | `demo` | `prod` | oui, `dev` sinon |
| `SERVER_PORT` | Port d'écoute de l'application dans son conteneur, celui que vise le proxy (Caddy, ou le routage de Railway). | 8080 | 8080 | non, 8080 |
| `URL_PUBLIQUE` | Adresse publique du site, reprise dans les liens des courriels et dans les adresses de retour et de notification remises à Mollie. | adresse de l'instance | adresse du site, en `https://` | oui en ligne |
| `COOKIE_SECURE` | Cookie de session marqué Secure, envoyé en HTTPS seulement. | `true` | `true` | oui en HTTPS, `false` sinon |
| `DB_URL` | Adresse JDBC de la base PostgreSQL. | celle du service PostgreSQL (Railway), ou `jdbc:postgresql://postgres:5432/autoservplus` sous Compose | idem | oui hors poste local |
| `DB_USER` | Compte de la base. Sous Compose, il crée aussi le compte dans le conteneur PostgreSQL. | celui du service PostgreSQL | idem | oui hors poste local |
| `DB_PASSWORD` | Mot de passe de ce compte, sans caractère dollar. | secret | secret long, propre à la machine | oui hors poste local |
| `DB_POOL_MAX` | Connexions ouvertes au plus par l'application, à régler sur l'offre PostgreSQL de l'hébergeur. | selon l'offre | selon l'offre | non, 10 |
| `MFA_CLE_MAITRE` | Clé AES-256 qui chiffre les secrets du second facteur (`openssl rand -base64 32`). | clé propre à l'instance | clé propre à la machine, sauvegardée à part | oui, démarrage refusé sans elle |
| `MFA_CLE_VERSION` | Version de la clé maître courante, pour sa rotation. | 1 | 1, puis incrémentée à chaque rotation | non, 1 |
| `MFA_CLES_PRECEDENTES` | Anciennes clés maîtres pendant une rotation, au format décrit sous « Clé maître du second facteur ». | vide | vide hors rotation | non |
| `EXPLOITANT_EMAIL` | Adresse du compte d'exploitation créé au premier démarrage s'il n'existe pas. Jamais réappliquée ensuite. | vide, la graine porte ses comptes | adresse de l'exploitant | non |
| `EXPLOITANT_MOT_DE_PASSE` | Mot de passe initial de ce compte, à changer au premier accès. | vide | mot de passe initial | avec `EXPLOITANT_EMAIL` |
| `EXPLOITANT_NOM` | Nom de ce compte. | vide | nom | non, « Exploitant » |
| `EXPLOITANT_PRENOM` | Prénom de ce compte. | vide | prénom | non, « AutoServ+ » |
| `GARAGE_RAISON_SOCIALE` | Dénomination légale, sur les factures, notes de crédit et mentions légales. | identité de démonstration par défaut | dénomination réelle | oui sous `prod` |
| `GARAGE_NOM_COMMERCIAL` | Enseigne affichée, à défaut la raison sociale. | idem | enseigne, ou absente | non |
| `GARAGE_FORME_JURIDIQUE` | SRL, SA..., absente pour une personne physique. | idem | forme réelle | non |
| `GARAGE_RUE` | Rue du siège. | idem | rue réelle | oui sous `prod` |
| `GARAGE_NUMERO_RUE` | Numéro du siège. | idem | numéro réel | oui sous `prod` |
| `GARAGE_CODE_POSTAL` | Code postal du siège. | idem | code réel | oui sous `prod` |
| `GARAGE_LOCALITE` | Localité du siège. | idem | localité réelle | oui sous `prod` |
| `GARAGE_PAYS` | Pays du siège. | idem | Belgique | oui sous `prod` |
| `GARAGE_BCE` | Numéro d'entreprise, contrôlé par sa clé. | idem | numéro réel | oui sous `prod` |
| `GARAGE_RPM` | « RPM » ou « RPR » suivi du siège du tribunal de l'entreprise. | idem | mention réelle | oui avec une forme juridique |
| `GARAGE_TVA` | Numéro de TVA, contrôlé par sa clé. | idem | numéro réel | oui sous `prod` |
| `GARAGE_IBAN` | IBAN du garage, imprimé sur les factures. Aucun IBAN de client n'est gardé. | idem | IBAN réel | oui sous `prod` |
| `GARAGE_TELEPHONE` | Téléphone de l'atelier. | idem | téléphone réel | oui sous `prod` |
| `GARAGE_COURRIEL` | Courriel de l'atelier, destinataire des avis au garage. | idem | courriel réel | oui sous `prod` |
| `GARAGE_LANGUES_DOCUMENTS` | Langues des documents émis : `nl` en Flandre, `fr` en Wallonie, `fr,nl` ou `nl,fr` à Bruxelles. | `fr,nl` | selon le siège | non, `fr` |
| `GARAGE_FORME_JURIDIQUE_NL` | Forme juridique en néerlandais (BV...). | idem | siège bruxellois | non |
| `GARAGE_RUE_NL` | Rue en néerlandais. | idem | siège bruxellois | non |
| `GARAGE_LOCALITE_NL` | Localité en néerlandais. | idem | siège bruxellois | non |
| `GARAGE_PAYS_NL` | Pays en néerlandais. | idem | siège bruxellois | non |
| `GARAGE_RPM_NL` | « RPR » ou « RPM » suivi du siège, en néerlandais. | idem | siège bruxellois | non |
| `HEBERGEUR_NOM` | Hébergeur de la plateforme, dans les mentions légales. | Railway par défaut | hébergeur réel | oui sous `prod` |
| `HEBERGEUR_ADRESSE` | Son adresse postale sur une ligne, pays compris. | idem | adresse réelle | oui sous `prod` |
| `HEBERGEUR_SITE` | Son site. | idem | site réel | oui sous `prod` |
| `HEBERGEUR_HORS_UNION` | L'hébergeur est établi hors de l'Union : choisit le texte des transferts de la politique de confidentialité et le pays déclaré de l'hébergeur. | `true` (Railway, États-Unis) | `false` (Hetzner, Allemagne) | non, `false` |
| `SMTP_HOTE` | Relais SMTP des courriels. Sans relais, les courriels partent au journal. | `smtp.gmail.com` pour l'instance du jury | relais réel | oui sous `prod` |
| `SMTP_PORT` | Port du relais. | 587 | 587 | non, 587 |
| `SMTP_IDENTIFIANT` | Identifiant du relais. | adresse du compte Gmail | identifiant réel | selon le relais |
| `SMTP_SECRET` | Secret du relais. | mot de passe d'application Gmail | secret réel | selon le relais |
| `SMTP_STARTTLS` | Chiffrement STARTTLS vers le relais. | `true` | `true` | non, `true` |
| `SMTP_DELAI_CONNEXION` | Attente maximale de la connexion au relais. | 5s | 5s | non, 5s |
| `SMTP_DELAI_LECTURE` | Attente maximale d'une réponse du relais. | 10s | 10s | non, 10s |
| `COURRIEL_EXPEDITEUR` | Adresse d'expédition, vérifiée chez le relais. | adresse du compte Gmail | expéditeur vérifié | oui sous `prod` |
| `MOLLIE_API_KEY` | Clé ou jeton Mollie. Absente sous `demo`, une passerelle simulée prend le relais. | clé `test_...` ou jeton, ou absente | clé `live_...` ou jeton | oui sous `prod` |
| `MOLLIE_PROFILE_ID` | Profil `pfl_...`, lu au tableau de bord Mollie. | avec un jeton | avec un jeton | oui avec un jeton `access_` |
| `MOLLIE_MODE_TEST` | Mode test de Mollie avec un jeton d'organisation. | `true` | `false` | non, `true` |
| `TURNSTILE_CLE_SITE` | Clé publique du widget Turnstile (Cloudflare) des formulaires publics, émise pour l'adresse du site. | clé émise pour l'adresse de l'instance du jury | clé émise pour le domaine | non, sans elle pas de widget |
| `TURNSTILE_CLE_SECRETE` | Clé secrète de la vérification côté serveur. Sans elle, avertissement au démarrage hors `demo`, et la connexion n'exige plus de vérification humaine après trois échecs. | clé de la même paire | clé de la même paire | non, recommandée sous `prod` |
| `FACTURES_ARCHIVE` | Répertoire de l'archive des factures et notes de crédit PDF, conservées sept ans. Sur un volume sauvegardé. | `/data/factures`, volume monté sur `/data` | `/data/factures`, volume nommé | oui en ligne, sinon `./data/factures` |
| `MEDIAS_RACINE` | Répertoire des photos déposées au back-office, hors webroot. | `/data/uploads` | `/data/uploads` | oui en ligne, sinon `./data/uploads` |
| `MEDIAS_TAILLE_MAX` | Taille maximale d'une photo, en octets. | 5242880 | 5242880 | non, 5 Mo |
| `MEDIAS_TAILLE_MAX_HTTP` | Taille maximale d'un fichier reçu par le conteneur. | 25MB | 25MB | non, 25MB |
| `MEDIAS_REQUETE_MAX` | Taille maximale d'une requête reçue par le conteneur. | 25MB | 25MB | non, 25MB |
| `FACTURATION_PLAFOND_ESPECES` | Total TVAC au-delà duquel une facture ne se règle pas en espèces (loi du 18 septembre 2017, art. 67). | 3000.00 | 3000.00 | non, à changer avec la loi seulement |

`docker-compose.prod.yml` lit en plus `DOMAINE` (adresse servie par Caddy) et `DB_NOM` (nom de la
base créée), et le `Dockerfile` lit `JAVA_OPTS` (options de la JVM). Toutes trois sont décrites
dans `.env.example`, aucune n'est lue par l'application.
