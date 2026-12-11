package be.autoservplus.legal.service;

import be.autoservplus.common.temps.FuseauGarage;
import be.autoservplus.identite.domain.Langue;
import be.autoservplus.legal.domain.TypeDocumentVersionne;
import be.autoservplus.legal.domain.VersionDocument;
import be.autoservplus.legal.repository.VersionDocumentRepository;
import be.autoservplus.legal.service.dto.TexteArchiveVue;
import be.autoservplus.legal.service.dto.VersionEnVigueurVue;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Résolution des versions de documents engageants (F24).
 *
 * <p>Ce service remplace trois constantes {@code *_VERSION_COURANTE} qui vivaient dans
 * l'entité {@code Consentement}. La différence n'est pas de style : avec une constante,
 * publier une nouvelle rédaction supposait de <b>recompiler et redéployer</b>, et rien
 * n'obligeait à le faire. On pouvait modifier le texte sans toucher la constante, et
 * les acceptations passées continuaient à paraitre couvrir la nouvelle version. Avec
 * une table, publier c'est insérer des lignes, et le texte de chaque version reste
 * consultable indéfiniment.</p>
 *
 * <p><b>Lecture seule.</b> Aucune méthode n'écrit : l'amorcage est fait par la migration
 * V33, et une publication ultérieure passera par une migration elle aussi. Une archive
 * légale écrite par du code applicatif serait modifiable par du code applicatif.</p>
 */
@Service
@Transactional(readOnly = true)
public class VersionsDocumentsService {

    private final VersionDocumentRepository versions;
    private final Clock horloge;
    private final FuseauGarage fuseau;

    public VersionsDocumentsService(VersionDocumentRepository versions, Clock horloge, FuseauGarage fuseau) {
        this.versions = versions;
        this.horloge = horloge;
        this.fuseau = fuseau;
    }

    /**
     * Identifiant de la version en vigueur, à figer sur une preuve de consentement.
     *
     * <p>Absence traitée comme une erreur et non comme un défaut silencieux : écrire une
     * preuve sans version reviendrait à enregistrer que le membre a accepté « quelque
     * chose ». Mieux vaut refuser la commande que produire une preuve qui ne prouve
     * rien. L'absence ne peut venir que d'une base incompletement migrée, jamais
     * d'une saisie utilisateur.</p>
     */
    public String versionCourante(TypeDocumentVersionne type) {
        return versionEnVigueur(type)
                .map(VersionEnVigueurVue::version)
                .orElseThrow(() -> new IllegalStateException(
                        "Aucune version en vigueur pour le document " + type
                                + " : la table version_document n a pas ete amorcee (V33)."));
    }

    /**
     * Version en vigueur et son jour d'entrée en vigueur au garage, pour l'affichage public.
     * Le jour se lit dans le fuseau du garage : formatée par la page dans celui du serveur
     * (UTC sous Docker), une version entrée en vigueur à 0 h 30 à Bruxelles était datée de la veille.
     */
    public Optional<VersionEnVigueurVue> versionEnVigueur(TypeDocumentVersionne type) {
        return versions.versionsEnVigueur(type, horloge.instant(), PageRequest.of(0, 1))
                .stream()
                .findFirst()
                .flatMap(version -> texteDe(type, version, Langue.fr)
                        .map(ligne -> new VersionEnVigueurVue(ligne.getVersion(), fuseau.jour(ligne.getDateEffet()))));
    }

    /**
     * Texte archive d'une version donnée, dans la langue demandée.
     *
     * <p>La langue demandée prime, mais l'absence ne rend pas 404 : une version publiée
     * avant l'ajout d'une langue n'existe pas dans celle-ci, et répondre « introuvable »
     * à qui cherche un texte qui existe bel et bien serait faux. On sert alors le
     * français (langue par défaut du projet) en annonçant la langue réellement
     * servie.</p>
     */
    public Optional<TexteArchiveVue> archive(TypeDocumentVersionne type, String version, Locale locale) {
        List<VersionDocument> lignes = versions.findByTypeDocumentAndVersionOrderByLangue(type, version);
        if (lignes.isEmpty()) {
            return Optional.empty();
        }
        Langue demandee = langueDe(locale);
        VersionDocument servie = lignes.stream()
                .filter(ligne -> ligne.getLangue() == demandee)
                .findFirst()
                .or(() -> lignes.stream().filter(ligne -> ligne.getLangue() == Langue.fr).findFirst())
                .orElse(lignes.getFirst());

        return Optional.of(new TexteArchiveVue(
                servie.getVersion(), fuseau.jour(servie.getDateEffet()), servie.getLangue().name(),
                servie.getContenu(), servie.isActif(),
                lignes.stream().map(ligne -> ligne.getLangue().name()).toList()));
    }

    private Optional<VersionDocument> texteDe(TypeDocumentVersionne type, String version, Langue langue) {
        return versions.findByTypeDocumentAndVersionAndLangue(type, version, langue);
    }

    /**
     * Toute locale hors {fr, nl, en} retombe sur le français, comme
     * {@code ResolveurLangueSession} le fait côté web : l'ensemble des langues servies
     * est fermé, et il doit l'être au même endroit dans les deux sens.
     */
    private Langue langueDe(Locale locale) {
        if (locale == null) {
            return Langue.fr;
        }
        for (Langue langue : Langue.values()) {
            if (langue.name().equalsIgnoreCase(locale.getLanguage())) {
                return langue;
            }
        }
        return Langue.fr;
    }
}
