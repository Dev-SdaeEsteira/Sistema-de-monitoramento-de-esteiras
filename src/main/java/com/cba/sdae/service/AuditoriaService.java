package com.cba.sdae.service;

import com.cba.sdae.model.Auditoria;
import com.cba.sdae.repository.AuditoriaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditoriaService {

    private static final Logger log = LoggerFactory.getLogger(AuditoriaService.class);

    private final AuditoriaRepository auditoriaRepository;

    public AuditoriaService(AuditoriaRepository auditoriaRepository) {
        this.auditoriaRepository = auditoriaRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void registrar(String acao, String entidade, Long entidadeId, String usuario, String detalhes) {
        try {
            String usuarioSeguro = (usuario == null || usuario.isBlank()) ? "sistema" : truncar(usuario, 255);
            String detalhesSeguro = truncar(detalhes, 1000);
            Auditoria auditoria = new Auditoria(acao, entidade, entidadeId, usuarioSeguro, detalhesSeguro);
            auditoriaRepository.save(auditoria);
            log.debug("Auditoria registrada: {} {} por {}", acao, entidade, usuarioSeguro);
        } catch (Exception e) {
            log.error("Erro ao registrar auditoria: {}", e.getMessage(), e);
            // Não lançar exceção para não interromper a operação principal
        }
    }

    private static String truncar(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
