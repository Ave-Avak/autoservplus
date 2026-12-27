# Créneau retenu pendant le paiement

Date : 2026-12-05 (`ba975da`), précisée le 2026-12-06 (`73e014a`).

Contexte : le client choisit la date d'une prestation avant de payer en ligne. Sans retenue, un autre client
peut prendre le même créneau pendant le paiement, et le premier paie un rendez-vous qu'il n'a plus.

Décision : le créneau choisi est retenu dès la validation de la commande, dans une table à part protégée par
une contrainte d'exclusion par poste. La commande attend son paiement 30 minutes. Un paiement encore en cours
chez le prestataire la prolonge, au plus 95 minutes (30 minutes, plus une heure de vie d'un paiement Bancontact,
plus 5 minutes pour une notification en retard). Le paiement fait de la retenue le rendez-vous, l'annulation la
libère. Un client n'a qu'une commande en attente de paiement : une nouvelle commande annule la précédente
restée sans paiement ouvert, ou est refusée si un paiement y est en cours.

Conséquences : le client qui paie dans le délai a son créneau. Le double paiement de deux commandes en attente
n'est plus possible. Un créneau peut encore se perdre si le garage ferme la plage pendant le paiement : le
garage en est averti avant de valider, et le client choisit une autre date ou se rétracte.
