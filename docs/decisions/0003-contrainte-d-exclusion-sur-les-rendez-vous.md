# Contrainte d'exclusion contre la double réservation

Date : 2026-08-21 (`5f7129a`, migration V13).

Contexte : un rendez-vous occupe un intervalle de temps sur un poste de l'atelier. Deux clients peuvent
demander le même créneau au même instant. Un contrôle fait seulement dans le code laisse passer les deux
demandes si elles lisent l'agenda avant que l'une écrive.

Décision : la base refuse elle-même deux rendez-vous actifs qui se chevauchent sur un même poste, par une
contrainte d'exclusion `EXCLUDE USING gist (poste_id WITH =, tstzrange(debut, fin, '[)') WITH &&)`.
L'extension `btree_gist` permet de combiner l'égalité du poste et le chevauchement des intervalles.

Conséquences : de deux transactions simultanées sur le même intervalle, la seconde est rejetée quel que soit
l'état du code, et le service traduit ce refus pour le client. La retenue d'un créneau pendant le paiement suit
le même principe, sur sa propre table.
