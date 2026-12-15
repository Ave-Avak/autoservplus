/*
 * Bouton qui copie la valeur d'un champ dans le presse-papiers.
 *
 * Le bouton est caché dans le gabarit et montré ici seulement : sans JavaScript, ou sans
 * l'API du presse-papiers (page hors HTTPS), le champ en lecture seule reste et se copie
 * à la main. Le texte affiché après la copie vient de data-copiee, rédigé par le gabarit
 * dans la langue de la page.
 */
document.addEventListener('DOMContentLoaded', function () {
    if (!navigator.clipboard) {
        return;
    }
    document.querySelectorAll('[data-copier]').forEach(function (bouton) {
        const champ = document.getElementById(bouton.dataset.copier);
        if (!champ) {
            return;
        }
        bouton.hidden = false;
        bouton.addEventListener('click', function () {
            navigator.clipboard.writeText(champ.value).then(function () {
                bouton.textContent = bouton.dataset.copiee;
            });
        });
    });
});
