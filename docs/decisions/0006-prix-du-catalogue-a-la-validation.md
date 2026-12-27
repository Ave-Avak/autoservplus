# Prix du catalogue au moment de la validation

Date : 2026-12-05 (`a0238e0`), conditions générales alignées le 2026-12-13 (CGV-2026-06, `f368bd4`).

Contexte : le prix et le taux de TVA d'une ligne étaient figés à son ajout au panier. Un panier ancien se payait
donc à un prix qui n'était plus celui du catalogue.

Décision : au récapitulatif et à la validation, chaque ligne reprend le prix et le taux actuels du catalogue.
Le client voit « Le prix de ... est passé de ... à ... » avant de valider. Si le prix change entre l'affichage
du récapitulatif et la validation, la commande n'est pas enregistrée et le récapitulatif s'affiche de nouveau.

Conséquences : le client ne paie jamais un prix qu'il n'a pas vu (CDE, art. VI.45). Une fois la commande
validée, ses prix sont figés.
