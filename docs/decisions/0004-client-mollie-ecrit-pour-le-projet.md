# Client Mollie écrit pour le projet

Date : 2026-08-22 (`ac14597`), choix revu et gardé le 2026-11-24.

Contexte : le paiement passe par Mollie (Bancontact et carte) et n'emploie que quelques appels : créer un
paiement, le relire, le rembourser, relire ses remboursements. Mollie publie un SDK Java.

Décision : l'application appelle l'API de Mollie par `RestClient`, déjà fourni par Spring Boot, derrière
`MollieGateway`. Le vocabulaire de Mollie ne sort pas de cette classe, les statuts sont projetés vers ceux de
l'application.

Conséquences : aucune dépendance de plus, ni cycle de version à suivre ni exceptions propres à retraduire.
Changer de prestataire ne touche que cette frontière. En contrepartie, une évolution de l'API de Mollie se
reporte à la main, et les tests de `MollieGatewayTest` tiennent le contrat sur les réponses documentées.
