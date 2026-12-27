# Aucune ressource externe chargée par le navigateur, sauf Turnstile

Date : 2026-08-20 pour la politique de contenu (`18baeec`), exception Turnstile admise le 2026-09-21
(`a70066a`).

Contexte : chaque ressource chargée depuis un autre domaine transmet à ce tiers l'adresse IP du visiteur et la
page visitée, et élargit ce qu'un script injecté pourrait faire.

Décision : scripts, styles, polices et images sont servis par l'application, HTMX et Bootstrap compris. La
politique de contenu n'autorise que le site lui-même. Seul Cloudflare Turnstile, qui protège les formulaires
publics contre les robots, est admis en script et en trame. Le départ vers la page de paiement de Mollie est
une navigation et non une ressource chargée.

Conséquences : aucun CDN, aucune mesure d'audience ni traceur côté navigateur, et pas de carte embarquée tant
qu'elle demanderait un script tiers. Toute exception nouvelle passe par une décision écrite ici.
