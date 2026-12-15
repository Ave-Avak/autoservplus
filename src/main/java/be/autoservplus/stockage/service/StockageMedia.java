package be.autoservplus.stockage.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.UUID;

/**
 * Stockage des fichiers deposes par le back-office (fondation upload, prérequis des
 * illustrations du catalogue et de son import par fichier CSV).
 *
 * <p><b>Hors du webroot.</b> La racine par défaut est {@code ./data/uploads}, un
 * répertoire que rien ne sert statiquement : aucun fichier depose n'est atteignable par
 * son chemin. Les images passent par un contrôleur qui vérifie ce qu'il sert : c'est
 * ce qui permet à la CSP de rester {@code img-src 'self'} sans rien relâcher, puisque
 * les images sont servies par l'application elle-même.</p>
 *
 * <p><b>Le nom d'origine n'est jamais réutilisé.</b> Ni comme nom de fichier, ni pour
 * en déduire un type. Un nom fourni par le client peut contenir {@code ../}, un octet
 * nul, un nom reserve Windows ({@code CON}, {@code PRN}) ou 4 000 caractères. Le
 * fichier est enregistré sous un UUID, avec l'extension du type <b>reconnu aux octets
 * d'en-tête</b> : il n'existe donc aucun chemin par lequel une valeur du client
 * atteigne le système de fichiers.</p>
 *
 * <p><b>Trois contrôles, dans cet ordre</b> : fichier non vide, taille sous le plafond,
 * type reconnu. Le plafond est vérifié avant la lecture du contenu pour ne pas charger
 * en mémoire ce qu'on va refuser.</p>
 */
@Service
public class StockageMedia {

    private static final Logger log = LoggerFactory.getLogger(StockageMedia.class);

    private final Path racine;
    private final long tailleMaximale;

    public StockageMedia(@Value("${autoservplus.stockage.racine:./data/uploads}") String racine,
                         @Value("${autoservplus.stockage.taille-max-octets:5242880}") long tailleMaximale) {
        this.racine = Path.of(racine).toAbsolutePath().normalize();
        this.tailleMaximale = tailleMaximale;
    }

    public long tailleMaximale() {
        return tailleMaximale;
    }

    /**
     * Enregistre un fichier et rend son chemin <b>relatif</b> à la racine.
     *
     * <p>Relatif et non absolu, comme pour l'archive des factures : un chemin absolu
     * stocké en base casserait au premier changement de machine ou de volume.</p>
     *
     * @param sousDossier rangement logique ({@code prestations}, {@code interventions})
     * @return chemin relatif du type {@code prestations/3f2a....jpg}
     * @throws TypeFichierRefuseException      contenu non reconnu comme image admise
     * @throws FichierTropVolumineuxException  au-delà du plafond applicatif
     */
    public String enregistrer(MultipartFile fichier, String sousDossier) {
        if (fichier == null || fichier.isEmpty()) {
            throw new TypeFichierRefuseException(TypeMedia.libelleDesTypesAdmis());
        }
        if (fichier.getSize() > tailleMaximale) {
            throw new FichierTropVolumineuxException(tailleMaximale);
        }

        TypeMedia type = reconnaitre(fichier);
        // Nom entièrement fabrique : rien de ce que le client a envoyé ne s'y retrouve.
        String nom = UUID.randomUUID() + type.extension();
        Path dossier = resoudre(sousDossier);

        try {
            Files.createDirectories(dossier);
            try (InputStream flux = fichier.getInputStream()) {
                Files.copy(flux, dossier.resolve(nom), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Enregistrement du media impossible", e);
        }
        return sousDossier + "/" + nom;
    }

    /** Contenu d'un fichier déjà enregistre, adresse par son chemin relatif. */
    public byte[] lire(String cheminRelatif) {
        try {
            return Files.readAllBytes(cheminSur(cheminRelatif));
        } catch (IOException e) {
            throw new UncheckedIOException("Lecture du media impossible", e);
        }
    }

    /**
     * Dimensions d'un fichier déjà enregistré, lues dans son en-tête. Rien si le fichier
     * manque ou si son en-tête est illisible : la photo reste affichable sans elles.
     */
    public Optional<DimensionsImage> dimensionsDe(String cheminRelatif) {
        if (!existe(cheminRelatif)) {
            return Optional.empty();
        }
        return DimensionsImage.lire(lire(cheminRelatif));
    }

    /**
     * Dépose un fichier fourni par l'application elle-même sous le chemin donné, s'il n'y
     * est pas déjà. Réservé aux photos de démonstration : un fichier présent n'est jamais
     * remplacé, pour qu'un redémarrage n'efface rien de ce que le volume porte.
     *
     * @return vrai si le fichier a été écrit
     */
    public boolean deposerSiAbsent(String cheminRelatif, InputStream contenu) {
        Path cible = cheminSur(cheminRelatif);
        if (Files.exists(cible)) {
            return false;
        }
        try {
            Files.createDirectories(cible.getParent());
            Files.copy(contenu, cible);
        } catch (IOException e) {
            throw new UncheckedIOException("Dépôt du média " + cheminRelatif + " impossible", e);
        }
        return true;
    }

    public boolean existe(String cheminRelatif) {
        return Files.isRegularFile(cheminSur(cheminRelatif));
    }

    /**
     * Supprime un fichier. L'absence n'est pas une erreur : la ligne de base a pu être
     * effacée avant le fichier, ou le fichier avoir déjà disparu d'un volume restaure.
     */
    public void supprimer(String cheminRelatif) {
        try {
            Files.deleteIfExists(cheminSur(cheminRelatif));
        } catch (IOException e) {
            log.warn("Suppression du media {} impossible : {}", cheminRelatif, e.getMessage());
        }
    }

    /** Type MIME à servir, déduit de l'extension que nous avons nous-mêmes posée. */
    public String typeMimeDe(String cheminRelatif) {
        for (TypeMedia type : TypeMedia.values()) {
            if (cheminRelatif.endsWith(type.extension())) {
                return type.typeMime();
            }
        }
        return "application/octet-stream";
    }

    private TypeMedia reconnaitre(MultipartFile fichier) {
        byte[] entete = new byte[TypeMedia.octetsNecessaires()];
        try (InputStream flux = fichier.getInputStream()) {
            int lus = flux.readNBytes(entete, 0, entete.length);
            if (lus < entete.length) {
                throw new TypeFichierRefuseException(TypeMedia.libelleDesTypesAdmis());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Lecture du fichier depose impossible", e);
        }
        return TypeMedia.reconnaitre(entete)
                .orElseThrow(() -> new TypeFichierRefuseException(
                        TypeMedia.libelleDesTypesAdmis()));
    }

    /**
     * Résout un chemin sous la racine en <b>refusant toute evasion</b>.
     *
     * <p>Ceinture et bretelles : les noms de fichiers sont déjà fabriques par nous, mais
     * le sous-dossier vient du code appelant et une faute de frappe future ne doit pas
     * pouvoir écrire ailleurs. La normalisation puis la vérification d'appartenance
     * arrêtent {@code ../} comme les chemins absolus.</p>
     */
    private Path resoudre(String relatif) {
        Path cible = racine.resolve(relatif).normalize();
        if (!cible.startsWith(racine)) {
            throw new IllegalArgumentException("Chemin de stockage hors de la racine.");
        }
        return cible;
    }

    private Path cheminSur(String cheminRelatif) {
        return resoudre(cheminRelatif);
    }
}
