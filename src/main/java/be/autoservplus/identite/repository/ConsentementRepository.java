package be.autoservplus.identite.repository;

import be.autoservplus.identite.domain.Consentement;
import be.autoservplus.identite.domain.TypeDocumentConsentement;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * Accès aux preuves d'acceptation. Table append-only : ce repository sert a
 * écrire une preuve et à la relire, jamais à la modifier ni à la supprimer.
 */
public interface ConsentementRepository extends JpaRepository<Consentement, Long> {

    List<Consentement> findByUtilisateurEmailAndTypeDocument(
            String email, TypeDocumentConsentement typeDocument);

    /** Preuve rattachée à une commande (V52) : CGV acceptées ou renonciation VI.53 décidée. */
    Optional<Consentement> findFirstByCommandeIdAndTypeDocumentOrderByDateConsentementDesc(
            Long commandeId, TypeDocumentConsentement typeDocument);
}
