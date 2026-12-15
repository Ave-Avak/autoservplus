-- COOKIES-2026-03 : la phrase d'introduction du bandeau raccourcie pour qu'il tienne dans un tiers
-- de l'écran à 320 px, avec un lien vers la page des cookies. Finalités, durées et notes
-- inchangées, mot pour mot. Le texte affiché depuis le 2026-11-26 n'était plus celui de
-- COOKIES-2026-02 : cette version le rend de nouveau opposable. COOKIES-2026-02 reste archivée,
-- inactive.
--
-- Les choix déjà exprimés ne sont pas redemandés : les finalités et les durées n'ont pas changé,
-- et le bandeau ne lit que la présence du cookie de préférence. Chaque preuve garde la version
-- sous laquelle elle a été donnée.

INSERT INTO version_document
    (type_document, version, langue, date_effet, contenu, empreinte, actif, created_by, updated_by)
VALUES ('COOKIES', 'COOKIES-2026-03', 'fr',
        CURRENT_TIMESTAMP,
        concat_ws(chr(10),
            'Votre choix sur les cookies',
            'Seuls les cookies nécessaires sont déposés sans votre accord.',
            'Strictement nécessaires',
            'Toujours actifs',
            'Maintenir votre session et votre panier, et protéger les formulaires contre la falsification de requête.',
            'Durée : la session, et six mois pour la mémorisation de ce choix.',
            'Mesure d''audience',
            'Autoriser la mesure d''audience',
            'Comprendre quelles pages sont consultées, afin d''améliorer le site.',
            'Durée : treize mois au maximum.',
            'Marketing',
            'Autoriser la publicité ciblée',
            'Vous proposer des offres du garage adaptées à ce que vous avez consulté.',
            'Durée : treize mois au maximum.',
            'À ce jour, AutoServ+ n''installe aucun cookie de mesure d''audience ni de marketing. Votre choix est enregistré et conditionnera leur chargement s''ils sont ajoutés.',
            'Votre choix est conservé six mois, puis la question vous est reposée.',
            'Vous pouvez modifier votre choix à tout moment. Il s''applique immédiatement. Les cookies strictement nécessaires ne peuvent pas être désactivés : sans eux, le site ne fonctionne plus.'),
        'f3ae32251ec5f97105f0848e947b7f54eb22f73611a4fc6c5385b808dc37ad41', TRUE, 'systeme', 'systeme');

INSERT INTO version_document
    (type_document, version, langue, date_effet, contenu, empreinte, actif, created_by, updated_by)
VALUES ('COOKIES', 'COOKIES-2026-03', 'nl',
        CURRENT_TIMESTAMP,
        concat_ws(chr(10),
            'Uw keuze over cookies',
            'Zonder uw toestemming plaatsen we enkel noodzakelijke cookies.',
            'Strikt noodzakelijk',
            'Altijd actief',
            'Uw sessie en uw winkelmandje behouden, en de formulieren beschermen tegen vervalsing van aanvragen.',
            'Duur: de sessie, en zes maanden voor het bewaren van deze keuze.',
            'Publieksmeting',
            'Publieksmeting toestaan',
            'Begrijpen welke pagina''s worden geraadpleegd, om de site te verbeteren.',
            'Duur: hoogstens dertien maanden.',
            'Marketing',
            'Gerichte reclame toestaan',
            'U aanbiedingen van de garage voorstellen die aansluiten bij wat u hebt geraadpleegd.',
            'Duur: hoogstens dertien maanden.',
            'Op dit ogenblik plaatst AutoServ+ geen enkele cookie voor publieksmeting of marketing. Uw keuze wordt bewaard en bepaalt of ze geladen worden zodra ze worden toegevoegd.',
            'Uw keuze wordt zes maanden bewaard, daarna wordt de vraag opnieuw gesteld.',
            'U kunt uw keuze op elk moment wijzigen. Ze geldt onmiddellijk. Strikt noodzakelijke cookies kunnen niet worden uitgeschakeld: zonder hen werkt de site niet meer.'),
        'd8babc55705ef11b730a3d175156182f615fac7671726c3f3360c9c5fa209526', TRUE, 'systeme', 'systeme');

INSERT INTO version_document
    (type_document, version, langue, date_effet, contenu, empreinte, actif, created_by, updated_by)
VALUES ('COOKIES', 'COOKIES-2026-03', 'en',
        CURRENT_TIMESTAMP,
        concat_ws(chr(10),
            'Your cookie choice',
            'Only necessary cookies are set without your consent.',
            'Strictly necessary',
            'Always active',
            'Keeping your session and your basket, and protecting forms against request forgery.',
            'Duration: the session, and six months for storing this choice.',
            'Audience measurement',
            'Allow audience measurement',
            'Understanding which pages are viewed, in order to improve the site.',
            'Duration: thirteen months at most.',
            'Marketing',
            'Allow targeted advertising',
            'Offering you garage deals matching what you have viewed.',
            'Duration: thirteen months at most.',
            'As of today, AutoServ+ sets no audience measurement or marketing cookie. Your choice is recorded and will govern their loading if they are added.',
            'Your choice is kept for six months, after which you will be asked again.',
            'You can change your choice at any time. It takes effect immediately. Strictly necessary cookies cannot be disabled: without them the site no longer works.'),
        '2860895bffbb057d660b6a63033ad0d0b37550df905fc696ab7a599137892975', TRUE, 'systeme', 'systeme');

UPDATE version_document
SET actif      = FALSE,
    updated_at = now(),
    updated_by = 'systeme'
WHERE type_document = 'COOKIES' AND version = 'COOKIES-2026-02';
