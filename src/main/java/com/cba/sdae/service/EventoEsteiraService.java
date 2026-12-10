package com.cba.sdae.service;

import com.cba.sdae.model.Esteira;
import com.cba.sdae.model.EstadoEsteira;
import com.cba.sdae.model.EventoEsteira;
import com.cba.sdae.model.TipoEventoEsteira;
import com.cba.sdae.repository.EventoEsteiraRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class EventoEsteiraService {

    private final EventoEsteiraRepository eventoRepository;

    public EventoEsteiraService(EventoEsteiraRepository eventoRepository) {
        this.eventoRepository = eventoRepository;
    }

    @Transactional
    public EventoEsteira registrarTransicao(Esteira esteira, TipoEventoEsteira tipoEvento,
                                             EstadoEsteira estadoAnterior, EstadoEsteira novoEstado,
                                             String observacao) {
        if (ehEventoPontual(tipoEvento)) {
            return registrarEventoPontual(esteira, tipoEvento, estadoAnterior, novoEstado, observacao);
        }

        LocalDateTime agora = LocalDateTime.now();

        // 1. Encerra todos os eventos de estado anteriores ainda abertos com a duração real antes de abrir o novo
        List<EventoEsteira> eventosAbertos = eventoRepository
                .findByEsteira_IdAndDataHoraFimIsNullOrderByDataHoraInicioDesc(esteira.getId());
        for (EventoEsteira aberto : eventosAbertos) {
            aberto.setDataHoraFim(agora);
            long segs = Duration.between(aberto.getDataHoraInicio(), agora).getSeconds();
            aberto.setDuracaoSegundos(Math.max(0, segs));
            eventoRepository.saveAndFlush(aberto);
        }

        // 2. Abre o novo evento de estado somente após encerrar e persistir o anterior
        EventoEsteira novo = new EventoEsteira(esteira, tipoEvento, estadoAnterior, novoEstado, agora, observacao);
        return eventoRepository.save(novo);
    }

    /**
     * Registra evento diagnóstico ou marco pontual (já fechado com duração 0s),
     * sem encerrar o evento de estado atualmente em andamento (ex.: START/STOP).
     */
    @Transactional
    public EventoEsteira registrarEventoPontual(Esteira esteira, TipoEventoEsteira tipoEvento,
                                                EstadoEsteira estadoAnterior, EstadoEsteira novoEstado,
                                                String observacao) {
        LocalDateTime agora = LocalDateTime.now();
        EventoEsteira pontual = new EventoEsteira(esteira, tipoEvento, estadoAnterior, novoEstado, agora, observacao);
        pontual.setDataHoraFim(agora);
        pontual.setDuracaoSegundos(0L);
        return eventoRepository.save(pontual);
    }

    private boolean ehEventoPontual(TipoEventoEsteira tipoEvento) {
        return tipoEvento == TipoEventoEsteira.LASER_LOST
                || tipoEvento == TipoEventoEsteira.LASER_DETECTED
                || tipoEvento == TipoEventoEsteira.MPU_FAULT
                || tipoEvento == TipoEventoEsteira.HIGH_VIBRATION
                || tipoEvento == TipoEventoEsteira.IR_OBSTRUCTION;
    }

    public List<EventoEsteira> listarPorEsteira(Long esteiraId, int qtd) {
        return listarPorEsteira(esteiraId, 0, qtd);
    }

    public List<EventoEsteira> listarPorEsteira(Long esteiraId, int pagina, int qtd) {
        return eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteiraId, PageRequest.of(Math.max(0, pagina), Math.clamp(qtd, 1, 100)));
    }

    public List<EventoEsteira> listarMaisRecentes(int qtd) {
        return listarMaisRecentes(0, qtd);
    }

    public List<EventoEsteira> listarMaisRecentes(int pagina, int qtd) {
        return eventoRepository.findAllByOrderByDataHoraInicioDesc(
                PageRequest.of(Math.max(0, pagina), Math.clamp(qtd, 1, 100)));
    }
}
