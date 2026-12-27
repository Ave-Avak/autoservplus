# Pages rendues par le serveur, sans framework JavaScript

Date : 2026-12-18. Le choix est appliqué depuis le premier écran, en août 2026, et n'avait pas été écrit.

Contexte : le site d'un garage est fait de pages à lire et de formulaires à remplir. Le référencement local vit
du HTML rendu, et l'application est développée, déployée et sécurisée par une seule personne.

Décision : toutes les pages, vitrine et back-office compris, sont rendues par le serveur avec Thymeleaf. HTMX
recharge une partie de page quand il le faut, Bootstrap donne l'apparence. Aucun React, Angular ni équivalent.

Conséquences : les pages fonctionnent sans JavaScript et une seule surface est à sécuriser et à déployer. Le
choix se rouvre seulement pour un écran manipulé en continu, comme un planning d'atelier partagé en direct entre
plusieurs mécaniciens. Un tel composant serait limité à cet écran et branché sur l'API versionnée existante.
