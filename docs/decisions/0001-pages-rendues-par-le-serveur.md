# Pages rendues par le serveur, sans framework JavaScript

Date : 2026-12-18. Le choix est appliqué depuis le premier écran, en août 2026, et n'avait pas été écrit.

Contexte : le site d'un garage est fait de pages à lire et de formulaires à remplir. Le référencement local vit
du HTML rendu, et l'application est développée, déployée et sécurisée par une seule personne.

Décision : toutes les pages, vitrine et back-office compris, sont rendues par le serveur avec Thymeleaf. HTMX
recharge une partie de page quand il le faut, Bootstrap donne l'apparence. Aucun React, Angular ni équivalent.

Conséquences : une seule surface est à sécuriser et à déployer. Le fonctionnement sans script n'est vérifié
qu'en trois points (`EcransDansLeNavigateurIT`) : le menu se déplie sur l'accueil et la liste des
prestations, le champ de mot de passe reste ordinaire, et le panier garde un bouton d'envoi. Les formulaires protégés par Cloudflare Turnstile (inscription, mot de passe
oublié, nouvel envoi du lien de vérification, connexion après des échecs) demandent JavaScript. Le
choix se rouvre seulement pour un écran manipulé en continu, comme un planning d'atelier partagé en direct entre
plusieurs mécaniciens. Un tel composant serait limité à cet écran et branché sur l'API versionnée existante.
