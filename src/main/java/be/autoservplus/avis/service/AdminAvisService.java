package be.autoservplus.avis.service;

import be.autoservplus.avis.domain.Avis;
import be.autoservplus.avis.repository.AvisRepository;
import be.autoservplus.avis.service.dto.AvisVue;
import be.autoservplus.common.exception.RessourceIntrouvableException;
import be.autoservplus.reservation.repository.ParametreAtelierRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Modération des avis par le garage (BL-4).
 *
 * <p><b>À posteriori, jamais à priori.</b> {@code avis.publie} vaut {@code true} par
 * défaut en base : l'avis est en ligne dès son dépôt, et la modération sert à retirer
 * ce qui est illicite, diffamatoire ou hors sujet. Un dispositif où le garage
 * approuverait chaque avis avant publication ne produirait plus des avis mais une
 * sélection, ce que la pratique commerciale loyale (livre VI du Code de droit
 * économique) n'admet pas.</p>
 *
 * <p><b>Masquer n'est pas supprimer.</b> Un avis retiré de l'affichage garde sa ligne,
 * son auteur et sa date : le garage doit pouvoir justifier un retrait, et une
 * suppression physique effacerait la preuve de ce qui a été retiré.</p>
 *
 * <p><b>Deux axes indépendants</b>, comme le schéma du socle les a prévus :
 * {@code publie} dit ce que le public voit, {@code signale} marque un avis à examiner.
 * Un avis peut être signalé sans être masqué (un doute qui n'a pas encore été tranché)
 * ou masqué sans être signalé (retrait assumé). Le signalement <b>par le membre</b>
 * reste une évolution V2 : en V1 les deux axes sont posés par le garage.</p>
 *
 * <p>{@code @PreAuthorize} de classe en défense en profondeur : la protection d'URL
 * {@code /admin/**} filtre déjà le rôle, le service refuse en second.</p>
 */
@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMINISTRATEUR')")
public class AdminAvisService {

    private final AvisRepository avis;
    private final ParametreAtelierRepository parametres;

    public AdminAvisService(AvisRepository avis, ParametreAtelierRepository parametres) {
        this.avis = avis;
        this.parametres = parametres;
    }

    /** Tous les avis, masqués compris : la modération doit voir ce qu'elle a retiré. */
    /** Avis de la modération, par page, filtrés sur leur état ou tous. */
    public Page<AvisVue> pourModeration(FiltreAvis filtre, Pageable pagination) {
        ZoneId zone = parametres.courants().zone();
        return avis.pourModeration(FiltreAvis.publies(filtre), FiltreAvis.signales(filtre), pagination)
                .map(a -> AvisVue.de(a, a.getDateDepot().atZone(zone).toLocalDate()));
    }

    @Transactional
    public void masquer(UUID reference) {
        charger(reference).masquer();
    }

    @Transactional
    public void publier(UUID reference) {
        charger(reference).publier();
    }

    @Transactional
    public void signaler(UUID reference) {
        charger(reference).signaler();
    }

    @Transactional
    public void leverLeSignalement(UUID reference) {
        charger(reference).leverLeSignalement();
    }

    private Avis charger(UUID reference) {
        return avis.findByReference(reference)
                .orElseThrow(() -> new RessourceIntrouvableException("Avis", reference));
    }
}
