# Langue gardée en session, sans cookie de langue

Date : 2026-08-24 (`7fba959`).

Contexte : le site existe en français, en néerlandais et en anglais. Le visiteur choisit sa langue, le membre
la retrouve depuis son profil à la connexion.

Décision : la langue choisie est gardée dans la session (`ResolveurLangueSession`), jamais dans un cookie à
part. Seules les trois langues du site sont acceptées.

Conséquences : la session est déjà un cookie strictement nécessaire, déclaré au bandeau des cookies. Un cookie
de langue en plus aurait demandé de trancher s'il relève de l'exemption de l'article 129 de la loi du 13 juin
2005, pour un simple confort. Le membre retrouve sa langue, gardée sur son compte, à chaque connexion. Le
visiteur sans compte perd son choix en fermant son navigateur et reçoit ensuite la langue de son navigateur,
ramenée aux trois langues du site.
