package be.autoservplus.api.service;

import be.autoservplus.api.domain.IdempotenceApi;
import be.autoservplus.api.repository.IdempotenceApiRepository;
import be.autoservplus.api.service.dto.ArticleEcrit;
import be.autoservplus.api.web.dto.ArticleEcriture;
import be.autoservplus.catalogue.domain.Piece;
import be.autoservplus.catalogue.domain.TauxTvaBelge;
import be.autoservplus.catalogue.domain.Traductions;
import be.autoservplus.catalogue.service.AdminCatalogueService;
import be.autoservplus.catalogue.service.CatalogueService;
import be.autoservplus.catalogue.service.DoublonCatalogueException;
import be.autoservplus.catalogue.service.dto.ArticleVue;
import be.autoservplus.catalogue.service.dto.DonneesPiece;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Écriture du catalogue des produits par l'API : création, remplacement, retrait.
 *
 * <p>Les règles sont celles du back-office, appliquées par le même service
 * ({@link AdminCatalogueService}) : unicité de la référence du fabricant, catégorie de
 * produits, taux de TVA belges, historique de chaque champ modifié. Cette classe n'y ajoute
 * que ce qui est propre à un appel de logiciel : la clé d'idempotence, et la traduction des
 * refus en réponses qu'un programme sait lire.</p>
 *
 * <p><b>L'API ne voit que les articles en vente.</b> Remplacer ou retirer un article
 * retiré répond comme pour une référence inconnue, à une exception près : retirer deux fois
 * le même article réussit deux fois, l'état demandé étant atteint. Le retrait est une
 * désactivation et non une suppression : les commandes et les interventions passées
 * gardent leur lien vers l'article, et le gérant peut le remettre en vente au back-office.</p>
 *
 * <p><b>Transactions menées à la main.</b> Deux envois simultanés de la même création
 * se heurtent à une contrainte d'unicité, qui condamne la transaction en cours. La réponse
 * du renvoi se lit donc dans une transaction neuve, ce qu'une méthode
 * {@code @Transactional} ne permet pas depuis sa propre classe.</p>
 */
@Service
public class EcritureArticlesService {

    private static final BigDecimal TAUX_PAR_DEFAUT = new BigDecimal("21.00");

    private final AdminCatalogueService catalogue;
    private final CatalogueService lecture;
    private final IdempotenceApiRepository idempotences;
    private final ObjectMapper json;
    private final Clock horloge;
    private final TransactionTemplate transaction;

    public EcritureArticlesService(AdminCatalogueService catalogue, CatalogueService lecture,
                                   IdempotenceApiRepository idempotences, ObjectMapper json, Clock horloge,
                                   PlatformTransactionManager transactions) {
        this.catalogue = catalogue;
        this.lecture = lecture;
        this.idempotences = idempotences;
        this.json = json;
        this.horloge = horloge;
        this.transaction = new TransactionTemplate(transactions);
    }

    /**
     * Crée l'article, ou rend celui qu'une requête précédente a créé sous la même clé
     * d'idempotence.
     *
     * @param cleIdempotence valeur de l'en-tête Idempotency-Key, ou {@code null}
     * @param clef           référence de la clé d'API de la requête, lue du contexte de sécurité
     * @throws RefusEcritureException    refus du catalogue, ou clé d'idempotence déjà
     *                                   utilisée pour un autre contenu
     * @throws DoublonCatalogueException référence du fabricant déjà enregistrée
     */
    @PreAuthorize("hasAuthority('PORTEE_ECRITURE')")
    public ArticleEcrit creer(ArticleEcriture demande, UUID cleIdempotence, UUID clef, Locale langue) {
        String empreinte = empreinte(demande);
        try {
            return transaction.execute(etat -> {
                Optional<ArticleEcrit> dejaFait = rejouer(cleIdempotence, clef, empreinte, langue);
                if (dejaFait.isPresent()) {
                    return dejaFait.get();
                }
                Piece piece = ecrire(() -> catalogue.creerPiece(donnees(demande)));
                if (cleIdempotence != null) {
                    idempotences.saveAndFlush(new IdempotenceApi(clef, cleIdempotence, empreinte,
                            piece.getReference(), Instant.now(horloge)));
                }
                return new ArticleEcrit(ArticleVue.de(piece, langue), false);
            });
        } catch (DataIntegrityViolationException e) {
            // Une autre requête a écrit entre la lecture et l'insertion : le renvoi simultané de
            // la même création, ou une création concurrente de la même référence.
            return transaction.execute(etat -> rejouer(cleIdempotence, clef, empreinte, langue))
                    .orElseThrow(() -> doublonOuDefaut(demande, e));
        }
    }

    /**
     * Remplace tout ce qui s'écrit d'un article en vente.
     *
     * @throws RessourceIntrouvableException référence inconnue ou article retiré
     * @throws RefusEcritureException        refus du catalogue, ou référence du fabricant changée
     */
    @PreAuthorize("hasAuthority('PORTEE_ECRITURE')")
    public ArticleVue remplacer(UUID reference, ArticleEcriture demande, Locale langue) {
        return transaction.execute(etat -> {
            ArticleVue actuel = lecture.produitActif(reference, langue);
            if (!actuel.code().equals(demande.code())) {
                throw new RefusEcritureException(
                        "La référence du fabricant d'un article ne change pas : « %s ».".formatted(actuel.code()));
            }
            Piece piece = ecrire(() -> catalogue.modifierPiece(reference, donnees(demande)));
            return ArticleVue.de(piece, langue);
        });
    }

    /**
     * Retire l'article de la vente. Sans effet sur un article déjà retiré.
     *
     * @throws RessourceIntrouvableException référence inconnue
     */
    @PreAuthorize("hasAuthority('PORTEE_SUPPRESSION')")
    public void retirer(UUID reference) {
        catalogue.retirerPiece(reference);
    }

    private Optional<ArticleEcrit> rejouer(UUID cleIdempotence, UUID clef, String empreinte, Locale langue) {
        if (cleIdempotence == null) {
            return Optional.empty();
        }
        return idempotences.findByClefReferenceAndCle(clef, cleIdempotence).map(precedente -> {
            if (!precedente.memeRequete(empreinte)) {
                throw new RefusEcritureException(
                        "Cette clé d'idempotence a déjà servi à une autre requête. Tirez-en une nouvelle.");
            }
            // L'article de la première requête, même retiré depuis : le renvoi reçoit sa réponse.
            Piece piece = lecture.pieceParReference(precedente.getReferenceRessource());
            return new ArticleEcrit(ArticleVue.de(piece, langue), true);
        });
    }

    /** Les refus du catalogue qui tiennent au contenu de la requête deviennent des refus d'écriture. */
    private static Piece ecrire(Supplier<Piece> ecriture) {
        try {
            return ecriture.get();
        } catch (RessourceIntrouvableException e) {
            // Ici, seule la catégorie nommée dans le corps peut manquer : l'article lui-même a
            // été lu avant. Un 404 dirait à tort que l'adresse appelée n'existe pas.
            throw new RefusEcritureException(e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new RefusEcritureException(e.getMessage());
        }
    }

    private RuntimeException doublonOuDefaut(ArticleEcriture demande, DataIntegrityViolationException e) {
        if (e.getMessage() != null && e.getMessage().contains("uq_piece_fabricant")) {
            return new DoublonCatalogueException("code", demande.code(),
                    "La référence du fabricant « %s » est déjà enregistrée.".formatted(demande.code()));
        }
        return e;
    }

    private static DonneesPiece donnees(ArticleEcriture demande) {
        ArticleEcriture.Traduction nl = demande.nl();
        ArticleEcriture.Traduction en = demande.en();
        return new DonneesPiece(demande.codeCategorie(), demande.code(), demande.libelle(), demande.marque(),
                demande.description(), demande.prixHtva(),
                demande.tauxTva() == null ? TAUX_PAR_DEFAUT : TauxTvaBelge.verifier(demande.tauxTva()),
                demande.quantiteStock(), demande.seuilAlerte() == null ? 0 : demande.seuilAlerte(), true,
                new Traductions(nl == null ? null : nl.libelle(), en == null ? null : en.libelle(),
                        nl == null ? null : nl.description(), en == null ? null : en.description()));
    }

    /** Empreinte du contenu validé, et non du texte reçu : deux mises en forme du même JSON sont la même requête. */
    private String empreinte(ArticleEcriture demande) {
        try {
            return ClefsApiService.empreinte(json.writeValueAsString(demande));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Requête d'écriture non sérialisable", e);
        }
    }
}
