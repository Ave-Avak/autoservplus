package be.autoservplus.rgpd.repository;

import be.autoservplus.reservation.domain.AbonnementAgenda;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * Abonnements du membre à l'agenda pour l'export (F22), révoqués compris : la ligne
 * révoquée reste en base, datée, donc détenue.
 */
public interface AbonnementAgendaExportRepository extends Repository<AbonnementAgenda, Long> {

    @Query("""
            SELECT a FROM AbonnementAgenda a
            WHERE a.membre.email = :email
            ORDER BY a.createdAt, a.id
            """)
    List<AbonnementAgenda> pourMembre(@Param("email") String email);
}
