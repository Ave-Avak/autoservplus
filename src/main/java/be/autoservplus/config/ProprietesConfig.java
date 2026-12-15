package be.autoservplus.config;

import be.autoservplus.common.debit.ProprietesPlafonds;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Point d'enregistrement unique des blocs de {@code @ConfigurationProperties}. Le
 * projet n'employant pas {@code @ConfigurationPropertiesScan}, la déclaration est
 * explicite : un bloc de propriétés se lie ici, et nulle part ailleurs.
 *
 * <p>La classe s'appelait {@code FacturationConfig} tant qu'elle ne portait que
 * l'identité du garage. Le nom a suivi le second bloc plutôt que de le contredire :
 * les identifiants du prestataire de paiement ne relèvent pas de la facturation, et
 * un nom qui ment sur son contenu coûte plus cher qu'un renommage.</p>
 */
@Configuration
@EnableConfigurationProperties({IdentiteGarage.class, MollieProprietes.class,
        ProprietesCourriel.class, HebergeurPlateforme.class, ProprietesPlafonds.class})
public class ProprietesConfig {
}
