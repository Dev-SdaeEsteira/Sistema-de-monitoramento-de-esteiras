package com.cba.sdae.repository;

import com.cba.sdae.model.NivelRisco;
import com.cba.sdae.model.Sensor;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SensorRepository extends JpaRepository<Sensor, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Sensor s JOIN FETCH s.esteira WHERE s.id = :id")
    Optional<Sensor> findByIdForUpdate(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Sensor s SET s.excluidoEm = :excluidoEm, s.excluidoPor = :excluidoPor WHERE s.id = :id AND s.excluidoEm IS NULL")
    int marcarComoExcluido(@Param("id") Long id,
                           @Param("excluidoEm") LocalDateTime excluidoEm,
                           @Param("excluidoPor") String excluidoPor);

    @Query(value = "SELECT * FROM sensores WHERE id = :id", nativeQuery = true)
    Optional<Sensor> findByIdIncluindoExcluidos(@Param("id") Long id);

    List<Sensor> findByEsteira_Id(Long esteiraId);

    List<Sensor> findByNivelRisco(NivelRisco nivelRisco);

    long countByNivelRisco(NivelRisco nivelRisco);

    @Query("SELECT DISTINCT s FROM Sensor s LEFT JOIN FETCH s.esteira")
    List<Sensor> findAllWithEsteira();

    @Query("SELECT COALESCE(MAX(s.leituraAtual), 0.0) FROM Sensor s")
    Double findMaxLeituraAtual();
}
