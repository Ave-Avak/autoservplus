# Une installation par garage

Date : 2026-12-27. Le schéma est conçu ainsi depuis août 2026 (migration V13).

Contexte : l'application sert un garage à la fois. Un même serveur pourrait porter plusieurs garages dans une
seule base, à condition que chaque table et chaque requête sachent à quel garage une ligne appartient.

Décision : chaque garage a sa propre installation, avec son application et sa base. Le schéma ne porte aucune
colonne de garage. L'identité du garage (dénomination, adresse, numéros d'entreprise et de TVA, IBAN) vient de
la configuration de l'installation (`autoservplus.garage`), et les réglages de l'atelier tiennent sur une seule
ligne de `parametre_atelier`, bornée par une contrainte.

Conséquences : les données d'un garage ne peuvent pas se mêler à celles d'un autre, faute de requête qui
oublierait un filtre. La numérotation légale des factures et des notes de crédit, continue par exercice, est
propre à chaque garage sans rien y ajouter. Sauvegarde, restauration et suppression se font garage par garage.
En contrepartie, chaque mise à jour se déploie sur chaque installation, et le coût d'hébergement se compte par
garage. Ce choix se réexamine avant d'installer un deuxième garage : passer à plusieurs garages par base
demanderait une clé de garage sur les tables métier et dans toutes les requêtes.
