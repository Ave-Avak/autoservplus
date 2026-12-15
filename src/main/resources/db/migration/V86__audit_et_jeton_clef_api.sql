-- =====================================================================================
-- Clés d'API : auteur de la révocation, jeton de création, ligne immuable (D1, BL-7).
--
-- 1) AUTEUR DE LA RÉVOCATION
--    Le journal d'audit lit la création dans created_at et created_by. La révocation avait
--    sa date, pas son auteur : updated_by ne peut pas le tenir, puisque la dernière
--    utilisation réécrira la ligne après elle. Comme l'annulation d'un encaissement (V75),
--    la révocation porte sa date et son auteur, ou rien.
--
-- 2) JETON DE CRÉATION
--    Le formulaire de création porte un jeton tiré par le serveur, inscrit sur la clé créée.
--    Recharger la page de la clé renvoie le même formulaire : l'unicité refuse ce second
--    envoi, et deux envois simultanés n'en laissent passer qu'un. Le jeton sur la ligne, et
--    non en session : deux formulaires ouverts dans deux onglets ne se gênent pas, et rien
--    ne dépend de l'instance qui a servi le formulaire. Le jeton n'est pas un secret.
--
-- 3) IMMUABLE UNE FOIS CRÉÉE
--    Le journal lit la clé elle-même, sans table d'historique. Ce qu'il affiche ne doit
--    donc plus changer : libellé, empreinte, préfixe, portées et jeton sont figés, la
--    révocation se pose une fois et ne se retire pas, la ligne ne se supprime pas.
--
-- Les lignes qu'une base aurait reçues depuis V85 reçoivent un jeton tiré au hasard, et une
-- clé déjà révoquée prend pour auteur son dernier modificateur, qui est celui qui l'a
-- révoquée tant que rien d'autre n'écrit dans la table.
-- =====================================================================================

ALTER TABLE clef_api
    ADD COLUMN revoquee_par   VARCHAR(120),
    ADD COLUMN jeton_creation UUID NOT NULL DEFAULT gen_random_uuid();

UPDATE clef_api
SET revoquee_par = COALESCE(updated_by, 'systeme')
WHERE revoquee_le IS NOT NULL;

-- Une clé créée sans jeton serait une clé créée hors du formulaire : la base la refuse.
ALTER TABLE clef_api ALTER COLUMN jeton_creation DROP DEFAULT;

ALTER TABLE clef_api
    ADD CONSTRAINT uq_clef_api_jeton_creation UNIQUE (jeton_creation),
    ADD CONSTRAINT ck_clef_api_revoquee_par CHECK ((revoquee_le IS NULL) = (revoquee_par IS NULL));

COMMENT ON COLUMN clef_api.revoquee_par IS 'Administrateur qui a révoqué la clé.';
COMMENT ON COLUMN clef_api.jeton_creation IS 'Jeton du formulaire de création. Son unicité refuse un second envoi du même formulaire.';

CREATE OR REPLACE FUNCTION fn_clef_api_immuable() RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Une clé d''API ne se supprime pas, elle se révoque.';
    END IF;
    IF OLD.libelle               IS DISTINCT FROM NEW.libelle
       OR OLD.clef_hachee        IS DISTINCT FROM NEW.clef_hachee
       OR OLD.prefixe            IS DISTINCT FROM NEW.prefixe
       OR OLD.portee_ecriture    IS DISTINCT FROM NEW.portee_ecriture
       OR OLD.portee_suppression IS DISTINCT FROM NEW.portee_suppression
       OR OLD.jeton_creation     IS DISTINCT FROM NEW.jeton_creation
       OR (OLD.revoquee_le IS NOT NULL AND (OLD.revoquee_le IS DISTINCT FROM NEW.revoquee_le
           OR OLD.revoquee_par IS DISTINCT FROM NEW.revoquee_par)) THEN
        RAISE EXCEPTION 'Une clé d''API créée est immuable, seule sa révocation se pose.';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER tg_clef_api_immuable
    BEFORE UPDATE OR DELETE ON clef_api
    FOR EACH ROW EXECUTE FUNCTION fn_clef_api_immuable();
