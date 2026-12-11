package be.autoservplus.pilotage.repository;

import be.autoservplus.pilotage.service.dto.LigneClassement;
import be.autoservplus.pilotage.service.dto.MontantCategorie;
import be.autoservplus.pilotage.service.dto.MontantPeriode;
import be.autoservplus.pilotage.service.dto.RepartitionStatut;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agrégations du tableau de bord (BL-1).
 *
 * <p><b>Un composant a {@link EntityManager} plutôt qu'une interface Spring Data</b> :
 * ces requêtes traversent plusieurs agregats (factures, rendez-vous, lignes de panier)
 * et n'appartiennent à aucune entité racine. Les accrocher à un
 * {@code JpaRepository<Facture, Long>} laisserait croire qu'elles font partie du
 * cycle de vie de la facture.</p>
 *
 * <p>Tout est calculé <b>en base</b>, jamais en mémoire : le tableau de bord doit
 * rester constant en coût quand le volume grandit, et charger toutes les factures
 * d'un exercice pour en faire la somme côté Java ne tiendrait pas.</p>
 */
@Repository
public class IndicateursRepository {

    @PersistenceContext
    private EntityManager em;

    /**
     * Chiffre d'affaires facture sur une période, HTVA et TVAC.
     *
     * <p>Assis sur les <b>factures</b> et non sur les commandes payées : la facture
     * porte le montant légal, figé à l'émission, et c'est elle qui fait foi devant
     * l'administration. Une commande remboursée garde son montant. C'est l'avoir qui
     * la contre-passe, et il est compté à part.</p>
     */
    public MontantPeriode chiffreAffaireFacture(Instant debut, Instant fin) {
        Object[] ligne = (Object[]) em.createQuery("""
                        SELECT COALESCE(SUM(f.montantHtva), 0), COALESCE(SUM(f.montantTvac), 0), COUNT(f)
                        FROM Facture f
                        WHERE f.dateEmission >= :debut AND f.dateEmission < :fin
                        """)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getSingleResult();
        return new MontantPeriode((BigDecimal) ligne[0], (BigDecimal) ligne[1], (Long) ligne[2]);
    }

    /** Montant des avoirs émis sur la période, qui vient en déduction du CA. */
    public MontantPeriode avoirsEmis(Instant debut, Instant fin) {
        Object[] ligne = (Object[]) em.createQuery("""
                        SELECT COALESCE(SUM(a.montantHtva), 0), COALESCE(SUM(a.montantTvac), 0), COUNT(a)
                        FROM Avoir a
                        WHERE a.dateEmission >= :debut AND a.dateEmission < :fin
                        """)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getSingleResult();
        return new MontantPeriode((BigDecimal) ligne[0], (BigDecimal) ligne[1], (Long) ligne[2]);
    }

    /** Rendez-vous de la période, par statut. Un rendez-vous compte au jour de son créneau. */
    @SuppressWarnings("unchecked")
    public List<RepartitionStatut> rendezVousParStatut(Instant debut, Instant fin) {
        return em.createQuery("""
                        SELECT new be.autoservplus.pilotage.service.dto.RepartitionStatut(
                            CAST(r.statut AS string), COUNT(r))
                        FROM Rdv r
                        WHERE r.debut >= :debut AND r.debut < :fin
                        GROUP BY r.statut
                        ORDER BY COUNT(r) DESC
                        """)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getResultList();
    }

    /**
     * Minutes de rendez-vous non annulés sur la période, tous postes confondus.
     *
     * <p>Les statuts REFUSE, ANNULE et EXPIRE sont exclus : un créneau libéré n'a occupé
     * personne. ABSENT est <b>conservé</b> : le poste est bien resté bloqué, le client
     * ne s'est simplement pas présenté, et masquer ce temps ferait croire à une
     * capacité disponible qui ne l'était pas.</p>
     */
    public long minutesReservees(Instant debut, Instant fin) {
        // Requête native : HQL ne sait pas convertir un intervalle en minutes.
        // FUNCTION('EXTRACT', EPOCH FROM ...) n'est pas du HQL valide : l'analyseur
        // s'arrête sur le FROM interne. Le projet est PostgreSQL seul (contrainte
        // d'exclusion btree_gist, index partiels), descendre en SQL ici ne ferme
        // aucune porte. Le filtre deleted_at reproduit le @SQLRestriction de Rdv,
        // que le natif court-circuite.
        Number minutes = (Number) em.createNativeQuery("""
                        SELECT COALESCE(SUM(EXTRACT(EPOCH FROM (fin - debut)) / 60), 0)
                        FROM rdv
                        WHERE debut >= :debut AND debut < :fin
                          AND statut NOT IN ('ANNULE', 'REFUSE', 'EXPIRE')
                          AND deleted_at IS NULL
                        """)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getSingleResult();
        return minutes == null ? 0L : minutes.longValue();
    }

    /**
     * Prestations les plus réalisées sur la période, par quantité.
     *
     * <p><b>Lu sur les lignes d'intervention, pas sur le panier.</b> Le classement porte
     * sur ce que l'atelier a réellement exécuté. Une ligne en texte libre, sans
     * prestation du catalogue, n'y entre pas.</p>
     *
     * <p>Borné sur {@code fin_reelle} : une prestation compte quand elle est faite, pas
     * quand elle est planifiée. Les interventions en cours n'y figurent pas.</p>
     *
     * <p>Regroupé par prestation et non par libellé figé : depuis V66 le libellé d'une
     * ligne est écrit dans la langue du document, et la même prestation réalisée pour
     * un membre francophone et pour un membre néerlandophone formerait deux rangs. Le
     * nom affiché est le libellé courant du catalogue, dans la langue demandée. Requête
     * native : une prestation retirée du catalogue garde son rang, le natif ne filtrant
     * pas {@code deleted_at}.</p>
     *
     * @param langue {@code fr}, {@code nl} ou {@code en}, le français quand la traduction manque
     */
    public List<LigneClassement> topPrestations(Instant debut, Instant fin, String langue, int limite) {
        return classement("""
                SELECT %s AS libelle, SUM(l.quantite) AS quantite, SUM(l.prix_unitaire_htva * l.quantite)
                FROM ligne_intervention l
                JOIN intervention i ON i.id = l.intervention_id AND i.deleted_at IS NULL
                JOIN service a ON a.id = l.service_id
                WHERE i.fin_reelle >= :debut AND i.fin_reelle < :fin
                GROUP BY a.id
                ORDER BY quantite DESC, libelle
                """, debut, fin, langue, limite);
    }

    /**
     * Pièces les plus vendues en ligne sur la période, par quantité.
     *
     * <p><b>Ventes en ligne seulement</b> : les pièces posées par l'atelier passent par
     * {@code ligne_intervention} et ne sont pas comptées ici. Mêler les deux sources
     * dans un même classement additionnerait des chiffres qui ne se facturent pas de la
     * même façon : le garage lit ici ce que sa boutique a vendu.</p>
     *
     * <p>Les lignes des commandes facturées pendant la période, la part en ligne de
     * {@link #chiffreAffaireParCategorie}. Comptées à la date de commande, une commande
     * annulée ou jamais payée entrait au classement, et son total dépassait le chiffre
     * d'affaires de sa catégorie.</p>
     *
     * <p>Regroupé par pièce, nommée par son libellé courant dans la langue demandée,
     * pour la raison donnée à {@link #topPrestations}.</p>
     */
    public List<LigneClassement> topPieces(Instant debut, Instant fin, String langue, int limite) {
        return classement("""
                SELECT %s AS libelle, SUM(l.quantite) AS quantite, SUM(l.prix_unitaire_htva * l.quantite)
                FROM ligne_panier l
                JOIN piece a ON a.id = l.piece_id
                WHERE EXISTS (SELECT 1 FROM facture f
                              WHERE f.commande_id = l.commande_id
                                AND f.date_emission >= :debut AND f.date_emission < :fin)
                GROUP BY a.id
                ORDER BY quantite DESC, libelle
                """, debut, fin, langue, limite);
    }

    @SuppressWarnings("unchecked")
    private List<LigneClassement> classement(String requete, Instant debut, Instant fin, String langue, int limite) {
        List<Object[]> lignes = em.createNativeQuery(requete.formatted(libelleCourant("a")))
                .setParameter("langue", langue)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .setMaxResults(limite)
                .getResultList();
        return lignes.stream()
                .map(ligne -> new LigneClassement((String) ligne[0], ((Number) ligne[1]).longValue(),
                        (BigDecimal) ligne[2]))
                .toList();
    }

    /**
     * Libellé d'un article ou d'une catégorie dans la langue du paramètre {@code langue},
     * le français quand la traduction manque ou n'est faite que d'espaces. Même règle que
     * {@code TexteLocalise.choisir}, écrite en SQL parce que le libellé sert aussi au tri.
     */
    private static String libelleCourant(String alias) {
        return """
                CASE :langue
                    WHEN 'nl' THEN COALESCE(NULLIF(BTRIM(%1$s.libelle_nl), ''), %1$s.libelle)
                    WHEN 'en' THEN COALESCE(NULLIF(BTRIM(%1$s.libelle_en), ''), %1$s.libelle)
                    ELSE %1$s.libelle
                END""".formatted(alias);
    }

    /**
     * Commandes conclues mais non encore encaissées, avec le montant en jeu.
     *
     * <p><b>Et non « factures impayées ».</b> En V1 une facture n'est émise que sur
     * {@code CommandePayeeEvent} et {@code date_echeance} est laissée nulle : toute
     * facture existante est donc payée par construction, un compteur de factures
     * impayées vaudrait toujours zéro. Ce qui reste réellement à encaisser, ce sont
     * les commandes en attente de paiement : c'est cela qui est affiché.</p>
     */
    public MontantPeriode commandesAEncaisser() {
        Object[] ligne = (Object[]) em.createQuery("""
                        SELECT COALESCE(SUM(c.montantHtva), 0), COALESCE(SUM(c.montantTvac), 0), COUNT(c)
                        FROM Commande c
                        WHERE c.statut = be.autoservplus.vente.domain.StatutCommande.EN_ATTENTE_PAIEMENT
                        """)
                .getSingleResult();
        return new MontantPeriode((BigDecimal) ligne[0], (BigDecimal) ligne[1], (Long) ligne[2]);
    }

    /**
     * Rendez-vous annulés de la période, partagés entre le membre et le garage.
     *
     * <p>L'auteur se lit dans {@code origineAnnulation} (V1002), que chaque annulation de
     * l'entité écrit. Une annulation à la suppression du compte du client compte de son côté :
     * c'est lui qui l'a provoquée. La présence d'un motif en tenait lieu avant V1002, qui a repris
     * les lignes existantes sur cette règle.</p>
     *
     * @return deux nombres : annulations par le membre, puis par le garage
     */
    public long[] annulationsMembreEtGarage(Instant debut, Instant fin) {
        Object[] ligne = (Object[]) em.createQuery("""
                        SELECT COALESCE(SUM(CASE WHEN r.origineAnnulation
                                                 = be.autoservplus.reservation.domain.OrigineAnnulation.GARAGE
                                            THEN 0 ELSE 1 END), 0),
                               COALESCE(SUM(CASE WHEN r.origineAnnulation
                                                 = be.autoservplus.reservation.domain.OrigineAnnulation.GARAGE
                                            THEN 1 ELSE 0 END), 0)
                        FROM Rdv r
                        WHERE r.statut = be.autoservplus.reservation.domain.StatutRdv.ANNULE
                          AND r.debut >= :debut AND r.debut < :fin
                        """)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getSingleResult();
        return new long[]{((Number) ligne[0]).longValue(), ((Number) ligne[1]).longValue()};
    }

    /**
     * Nouveaux clients : comptes de membre dont l'adresse a été vérifiée pendant la
     * période.
     *
     * <p>Une inscription jamais confirmée n'est pas un client. La date est celle de la
     * vérification (V63). Un compte vérifié avant V63, ou inséré vérifié par une graine,
     * n'en porte pas : il est daté de sa création, seule date connue. Un compte supprimé
     * depuis n'est plus compté, son adresse n'étant plus vérifiée après l'anonymisation.</p>
     */
    public long nouveauxClients(Instant debut, Instant fin) {
        // Requête native : COALESCE mêle une colonne de l'entité et une colonne d'audit
        // héritée, et le filtre deleted_at reproduit le @SQLRestriction que le natif
        // court-circuite. Repli sur created_at : un compte vérifié avant V63, ou inséré
        // vérifié par une graine, n'a pas de date de vérification.
        Number nombre = (Number) em.createNativeQuery("""
                        SELECT COUNT(*)
                        FROM utilisateur
                        WHERE type_utilisateur = 'MEMBRE'
                          AND email_verifie
                          AND deleted_at IS NULL
                          AND COALESCE(email_verifie_le, created_at) >= :debut
                          AND COALESCE(email_verifie_le, created_at) < :fin
                        """)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getSingleResult();
        return nombre.longValue();
    }

    /**
     * Commandes payées pendant la période, assiette du panier moyen.
     *
     * <p>Bornée sur la date de paiement : une commande remboursée depuis la garde, elle a
     * bien été passée et payée à ce montant. Une commande jamais payée n'en a pas.</p>
     */
    public MontantPeriode commandesPayees(Instant debut, Instant fin) {
        Object[] ligne = (Object[]) em.createQuery("""
                        SELECT COALESCE(SUM(c.montantHtva), 0), COALESCE(SUM(c.montantTvac), 0), COUNT(c)
                        FROM Commande c
                        WHERE c.datePaiement >= :debut AND c.datePaiement < :fin
                        """)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getSingleResult();
        return new MontantPeriode((BigDecimal) ligne[0], (BigDecimal) ligne[1], (Long) ligne[2]);
    }

    /**
     * Chiffre d'affaires facturé hors TVA par catégorie du catalogue, du plus fort au
     * plus faible, sur la même assiette que le chiffre d'affaires facturé : les factures
     * des commandes en ligne et celles de l'atelier.
     *
     * <p>Une facture de commande compte les lignes de la commande. Une facture d'atelier
     * compte les lignes que {@code Intervention.lignesAFacturer} retient : pour un dossier
     * né d'un rendez-vous, les lignes du devis et les ajouts acceptés, hors lignes déjà
     * payées en ligne. Pour un dossier né d'une commande, les seuls ajouts acceptés, le
     * reste étant sur la facture de la commande. Sans les factures d'atelier, le tableau
     * de bord annonçait un chiffre d'affaires et, juste en dessous, « aucune vente » par
     * catégorie sur la même période.</p>
     *
     * <p>Requête native : une ligne porte une pièce ou une prestation, et la catégorie se
     * lit par un COALESCE sur deux jointures externes. Un article retiré du catalogue garde
     * sa catégorie, le natif ne filtrant pas {@code deleted_at}. La catégorie porte son
     * libellé dans la langue demandée.</p>
     */
    @SuppressWarnings("unchecked")
    public List<MontantCategorie> chiffreAffaireParCategorie(Instant debut, Instant fin, String langue) {
        List<Object[]> lignes = em.createNativeQuery("""
                        SELECT x.libelle, SUM(x.htva) AS htva
                        FROM (
                            SELECT cat.id AS categorie, %1$s AS libelle, l.prix_unitaire_htva * l.quantite AS htva
                            FROM facture f
                            JOIN ligne_panier l ON l.commande_id = f.commande_id
                            LEFT JOIN piece p ON p.id = l.piece_id
                            LEFT JOIN service s ON s.id = l.service_id
                            JOIN categorie cat ON cat.id = COALESCE(p.categorie_id, s.categorie_id)
                            WHERE f.date_emission >= :debut AND f.date_emission < :fin
                            UNION ALL
                            SELECT cat.id, %1$s, l.prix_unitaire_htva * l.quantite
                            FROM facture f
                            JOIN intervention i ON i.id = f.intervention_id
                            JOIN ligne_intervention l ON l.intervention_id = i.id
                            LEFT JOIN piece p ON p.id = l.piece_id
                            LEFT JOIN service s ON s.id = l.service_id
                            JOIN categorie cat ON cat.id = COALESCE(p.categorie_id, s.categorie_id)
                            WHERE f.date_emission >= :debut AND f.date_emission < :fin
                              AND CASE WHEN i.commande_id IS NULL
                                       THEN (NOT l.ajoutee_en_cours OR l.accord_membre IS TRUE)
                                            AND l.ligne_panier_id IS NULL
                                       ELSE l.ajoutee_en_cours AND l.accord_membre IS TRUE END
                        ) x
                        GROUP BY x.categorie, x.libelle
                        ORDER BY htva DESC, x.libelle
                        """.formatted(libelleCourant("cat")))
                .setParameter("langue", langue)
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getResultList();
        return lignes.stream()
                .map(ligne -> new MontantCategorie((String) ligne[0], (BigDecimal) ligne[1]))
                .toList();
    }

    /**
     * Chiffre d'affaires facturé hors TVA par jour de l'atelier. Seuls les jours qui ont
     * une facture y figurent, l'appelant complète les autres.
     *
     * <p>Le jour se calcule en base, dans le fuseau de l'atelier : une facture émise à
     * 23 h 30 à Bruxelles appartient à ce jour-là, pas au lendemain du serveur en UTC.</p>
     */
    @SuppressWarnings("unchecked")
    public Map<LocalDate, BigDecimal> chiffreAffaireParJour(Instant debut, Instant fin, ZoneId zone) {
        List<Object[]> lignes = em.createNativeQuery("""
                        SELECT CAST(date_emission AT TIME ZONE :zone AS date) AS jour, SUM(montant_htva)
                        FROM facture
                        WHERE date_emission >= :debut AND date_emission < :fin
                        GROUP BY jour
                        ORDER BY jour
                        """)
                .setParameter("zone", zone.getId())
                .setParameter("debut", debut)
                .setParameter("fin", fin)
                .getResultList();
        Map<LocalDate, BigDecimal> parJour = new LinkedHashMap<>();
        for (Object[] ligne : lignes) {
            LocalDate jour = ligne[0] instanceof LocalDate date ? date : ((Date) ligne[0]).toLocalDate();
            parJour.put(jour, (BigDecimal) ligne[1]);
        }
        return parJour;
    }
}
