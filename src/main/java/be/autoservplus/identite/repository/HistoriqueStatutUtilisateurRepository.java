package be.autoservplus.identite.repository;

import be.autoservplus.identite.domain.HistoriqueStatutUtilisateur;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface HistoriqueStatutUtilisateurRepository
        extends JpaRepository<HistoriqueStatutUtilisateur, Long> {

    /**
     * Chronologie d'un compte, du plus récent au plus ancien.
     *
     * <p>L'auteur est chargé en JOIN FETCH : l'écran le nomme pour chaque ligne, et
     * le laisser paresseux produirait une requête par ligne, le défaut N+1 sur un
     * écran dont l'intérêt est précisément de lister plusieurs événements.</p>
     */
    @Query("""
           select h from HistoriqueStatutUtilisateur h
           left join fetch h.auteur
           where h.utilisateur.id = :compte
           order by h.horodatage desc, h.id desc
           """)
    List<HistoriqueStatutUtilisateur> historiqueDe(@Param("compte") Long compte);
}
