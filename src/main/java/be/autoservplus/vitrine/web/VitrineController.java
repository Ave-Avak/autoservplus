package be.autoservplus.vitrine.web;

import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.vitrine.service.HorairesOuvertureService;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Page de contact publique du garage.
 *
 * <p>Elle répond à une obligation, pas à un confort : l'article VI.45 du Code de
 * droit économique impose au professionnel qui vend à distance de rendre
 * accessibles son identité, son adresse geographique, son téléphone et son adresse
 * de courriel <b>avant</b> que le consommateur ne soit lié. Le site les portait
 * jusqu'ici sur les seules mentions légales, atteignables depuis le pied de page.
 * Une page de contact nommée comme telle est la forme sous laquelle un visiteur les
 * cherche réellement.</p>
 *
 * <p><b>Rien n'est écrit en dur ici.</b> L'identité vient de la configuration
 * {@code autoservplus.garage.*} (la même qui imprime l'en-tête des factures et
 * alimente les pages légales) et les horaires viennent de {@code plage_ouverture},
 * la table dont sont déduits les créneaux reservables. Les deux blocs de cette page
 * sont donc, par construction, ceux que le client rencontrera ensuite sur son devis
 * et dans l'agenda de réservation.</p>
 *
 * <p>Aucun service intermédiaire pour l'identité, même choix qu'aux pages légales :
 * le contrôleur n'assemble que des données déjà produites ailleurs. Les horaires,
 * eux, demandent un regroupement et une notion de fermeture : cela vaut un service
 * ({@link HorairesOuvertureService}), pas une boucle dans le gabarit.</p>
 */
@Controller
public class VitrineController {

    private final IdentiteGarage garage;
    private final HorairesOuvertureService horaires;

    public VitrineController(IdentiteGarage garage, HorairesOuvertureService horaires) {
        this.garage = garage;
        this.horaires = horaires;
    }

    @GetMapping("/contact")
    public String contact(Model modele) {
        // Adresse et pays dans la langue de la page, comme le pied de page du site.
        modele.addAttribute("garage", garage.pour(LocaleContextHolder.getLocale()));
        modele.addAttribute("horaires", horaires.semaine());
        return "vitrine/contact";
    }
}
