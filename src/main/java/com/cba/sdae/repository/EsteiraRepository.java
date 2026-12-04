package com.cba.sdae.repository;

import com.cba.sdae.model.Esteira;
import com.cba.sdae.model.EstadoEsteira;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface EsteiraRepository extends JpaRepository<Esteira, Long> {
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Esteira e SET e.excluidoEm = :excluidoEm, e.excluidoPor = :excluidoPor WHERE e.id = :id AND e.excluidoEm IS NULL")
    int marcarComoExcluida(@Param("id") Long id,
                           @Param("excluidoEm") LocalDateTime excluidoEm,
                           @Param("excluidoPor") String excluidoPor);

    long countByAtiva(Boolean ativa);

    long countByEstado(EstadoEsteira estado);

    long countByAtivaAndEstado(Boolean ativa, EstadoEsteira estado);

    List<Esteira> findByEstado(EstadoEsteira estado);
}