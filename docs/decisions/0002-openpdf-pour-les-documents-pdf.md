# OpenPDF pour les documents PDF, jamais iText

Date : 2026-08-22 (`2d8c3c3`).

Contexte : l'application produit des factures, des notes de crédit, des devis et des documents de fin de
travaux en PDF. iText, version 5 et suivantes, est publié sous AGPL, dont les obligations ne sont pas
compatibles avec un logiciel vendu sans en acheter la licence commerciale.

Décision : les PDF sont composés avec OpenPDF, sous MPL 2.0 et LGPL. iText ne revient pas dans le `pom.xml`.

Conséquences : la licence de toute dépendance nouvelle est vérifiée avant son entrée, pour la même raison.
OpenPDF n'applique pas les fonctions typographiques des polices, d'où les polices réduites et préparées dans
`outils/polices`.
