/*
 * Bouton « Afficher » / « Masquer » des champs de mot de passe (fragments/mot-de-passe).
 *
 * Le bouton est caché dans le gabarit et montré ici seulement : sans JavaScript, le champ
 * reste un champ de mot de passe ordinaire. Le champ repasse en type="password" à l'envoi
 * du formulaire, pour que le navigateur ne propose pas de retenir la saisie comme un texte
 * ordinaire et que la page suivante, revenue par l'historique, ne montre rien en clair.
 */
(function () {
    document.querySelectorAll('[data-afficher-mot-de-passe]').forEach(function (bouton) {
        const champ = document.getElementById(bouton.dataset.afficherMotDePasse);
        if (!champ) {
            return;
        }

        function montrer(visible) {
            champ.type = visible ? 'text' : 'password';
            bouton.textContent = visible ? bouton.dataset.libelleMasquer : bouton.dataset.libelleAfficher;
            bouton.setAttribute('aria-label', visible ? bouton.dataset.ariaMasquer : bouton.dataset.ariaAfficher);
        }

        bouton.hidden = false;
        bouton.addEventListener('click', function () {
            montrer(champ.type === 'password');
        });
        if (champ.form) {
            champ.form.addEventListener('submit', function () {
                montrer(false);
            });
        }
    });
})();
