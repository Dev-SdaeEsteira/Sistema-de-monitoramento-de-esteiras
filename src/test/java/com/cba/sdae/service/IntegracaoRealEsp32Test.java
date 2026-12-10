package com.cba.sdae.service;

import com.cba.sdae.BaseIntegrationTest;
import com.cba.sdae.model.*;
import com.cba.sdae.repository.AlertaRepository;
import com.cba.sdae.repository.EsteiraRepository;
import com.cba.sdae.repository.EventoEsteiraRepository;
import com.cba.sdae.repository.LeituraHistoricoRepository;
import com.cba.sdae.repository.SensorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Testes de Integração Real ESP32 + Laser + LDR")
class IntegracaoRealEsp32Test extends BaseIntegrationTest {

    @Autowired
    private SensorService sensorService;

    @Autowired
    private EsteiraService esteiraService;

    @Autowired
    private EsteiraMonitorService esteiraMonitorService;

    @Autowired
    private SensorRepository sensorRepository;

    @Autowired
    private EsteiraRepository esteiraRepository;

    @Autowired
    private AlertaRepository alertaRepository;

    @Autowired
    private EventoEsteiraRepository eventoRepository;

    @Autowired
    private LeituraHistoricoRepository leituraRepo;

    private Esteira esteira;
    private Sensor sensor;

    @BeforeEach
    void setup() {
        leituraRepo.deleteAll();
        eventoRepository.deleteAll();
        alertaRepository.deleteAll();
        sensorRepository.deleteAll();
        esteiraRepository.deleteAll();

        esteira = new Esteira("Esteira 01", "Linha de Produção Principal", true);
        esteira.setStopTimeoutSeconds(2);      // 2 segundos para o teste
        esteira.setOfflineTimeoutSeconds(2);   // 2 segundos para o teste
        esteira.setLdrThreshold(1800);
        esteira.setEstado(EstadoEsteira.STOPPED);
        esteira = esteiraRepository.save(esteira);

        sensor = new Sensor();
        sensor.setModelo("LDR-001");
        sensor.setEsteira(esteira);
        sensor.setApiKey("CHAVE-TESTE-12345");
        sensor = sensorRepository.save(sensor);
    }

    @Test
    @DisplayName("TESTE 1: ESP32 envia laserDetectado=true e pulsoDetectado=true -> Esteira = RUNNING")
    void teste1_movimentoDetectado_deveMudarParaRunning() {
        // Act: ESP32 envia telemetria com pulso
        Map<String, Object> resp = sensorService.processarTelemetria(
                sensor.getId(), 1850, true, true, LocalDateTime.now(), null);

        // Assert
        assertThat(resp.get("success")).isEqualTo(true);
        assertThat(resp.get("estadoEsteira")).isEqualTo("RUNNING");

        Esteira eAtual = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(eAtual.getEstado()).isEqualTo(EstadoEsteira.RUNNING);
        assertThat(eAtual.getUltimoPulso()).isNotNull();

        // Verifica que persistiu leitura no banco
        List<LeituraHistorico> leituras = leituraRepo.findByEsteira_IdOrderByDataHoraDesc(
                esteira.getId(), org.springframework.data.domain.PageRequest.of(0, 10));
        assertThat(leituras).isNotEmpty();
        assertThat(leituras.get(0).getValorLdr()).isEqualTo(1850);
        assertThat(leituras.get(0).getPulsoDetectado()).isTrue();
        assertThat(leituras.get(0).getEstadoEsteira()).isEqualTo(EstadoEsteira.RUNNING);

        // Verifica evento START
        List<EventoEsteira> eventos = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteira.getId(), org.springframework.data.domain.PageRequest.of(0, 10));
        assertThat(eventos).isNotEmpty();
        assertThat(eventos.get(0).getTipoEvento()).isEqualTo(TipoEventoEsteira.START);
    }

    @Test
    @DisplayName("TESTE 2: ESP32 para de enviar pulsos -> Após STOP_TIMEOUT -> Esteira = STOPPED com Evento e Alerta")
    void teste2_paradaDePulsos_deveMudarParaStopped() {
        // Coloca esteira em RUNNING inicialmente
        sensorService.processarTelemetria(sensor.getId(), 1850, true, true, LocalDateTime.now(), null);

        Esteira eRodando = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(eRodando.getEstado()).isEqualTo(EstadoEsteira.RUNNING);

        // Simula passagem do tempo sem novos pulsos (ultimoPulso há mais de 3 segundos)
        eRodando.setUltimoPulso(LocalDateTime.now().minusSeconds(5));
        esteiraRepository.save(eRodando);

        // Executa verificação do monitor de timeouts
        esteiraMonitorService.verificarTimeouts();

        // Assert
        Esteira eParada = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(eParada.getEstado()).isEqualTo(EstadoEsteira.STOPPED);
        assertThat(eParada.getTempoParadaInicio()).isNotNull();

        // Verifica criação do evento STOP
        List<EventoEsteira> eventos = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteira.getId(), org.springframework.data.domain.PageRequest.of(0, 10));
        assertThat(eventos).anyMatch(ev -> ev.getTipoEvento() == TipoEventoEsteira.STOP);

        // Verifica criação do Alerta Crítico no banco MySQL
        List<Alerta> alertas = alertaRepository.findByEsteira_Id(esteira.getId());
        assertThat(alertas).anyMatch(a -> a.getNivelRisco() == NivelRisco.CRITICO && a.getMensagem().contains("parada"));
    }

    @Test
    @DisplayName("TESTE 3: ESP32 volta a enviar pulsos -> Esteira = RUNNING, encerra evento anterior e registra retorno")
    void teste3_retornoDePulsos_deveRetornarParaRunning() {
        // 1. Inicia
        sensorService.processarTelemetria(sensor.getId(), 1850, true, true, LocalDateTime.now(), null);
        // 2. Para
        Esteira e = esteiraRepository.findById(esteira.getId()).orElseThrow();
        e.setUltimoPulso(LocalDateTime.now().minusSeconds(5));
        esteiraRepository.save(e);
        esteiraMonitorService.verificarTimeouts();

        assertThat(esteiraRepository.findById(esteira.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoEsteira.STOPPED);

        // 3. Volta a enviar pulsos
        sensorService.processarTelemetria(sensor.getId(), 1900, true, true, LocalDateTime.now(), null);

        // Assert: Esteira voltou para RUNNING
        Esteira eRetorno = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(eRetorno.getEstado()).isEqualTo(EstadoEsteira.RUNNING);

        // Alerta informando que a esteira voltou a funcionar
        List<Alerta> alertas = alertaRepository.findByEsteira_Id(esteira.getId());
        assertThat(alertas).anyMatch(a -> a.getMensagem().contains("voltou a funcionar"));
    }

    @Test
    @DisplayName("TESTE 4: ESP32 deixa de enviar comunicação -> Após OFFLINE_TIMEOUT -> Esteira = OFFLINE e Alerta")
    void teste4_perdaDeComunicacao_deveMudarParaOffline() {
        // Estabelece contato inicial
        sensorService.processarTelemetria(sensor.getId(), 1850, true, false, LocalDateTime.now(), null);

        Esteira e = esteiraRepository.findById(esteira.getId()).orElseThrow();
        // Simula que último contato foi há 10 segundos
        e.setUltimoContato(LocalDateTime.now().minusSeconds(10));
        esteiraRepository.save(e);

        // Executa monitor
        esteiraMonitorService.verificarTimeouts();

        // Assert
        Esteira eOffline = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(eOffline.getEstado()).isEqualTo(EstadoEsteira.OFFLINE);

        List<Alerta> alertas = alertaRepository.findByEsteira_Id(esteira.getId());
        assertThat(alertas).anyMatch(a -> a.getMensagem().contains("OFFLINE") || a.getMensagem().contains("comunicação"));
    }

    @Test
    @DisplayName("TESTE 5: Interrupção do laser na telemetria deve gerar Alerta Crítico e Evento LASER_LOST")
    void teste5_interrupcaoLaser_deveGerarAlertaEEvento() {
        // Primeiro estabelece feixe normal
        sensorService.processarTelemetria(sensor.getId(), 2200, true, true, LocalDateTime.now(), null);

        // Depois interrompe o feixe sem pulso -> nível CRITICO (85%)
        Map<String, Object> resp = sensorService.processarTelemetria(
                sensor.getId(), 120, false, false, LocalDateTime.now(), null);

        assertThat(resp.get("nivelRisco")).isEqualTo("CRITICO");

        List<Alerta> alertas = alertaRepository.findByEsteira_Id(esteira.getId());
        assertThat(alertas).anyMatch(a -> a.getNivelRisco() == NivelRisco.CRITICO && a.getMensagem().contains("laser"));

        List<EventoEsteira> eventos = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteira.getId(), org.springframework.data.domain.PageRequest.of(0, 10));
        assertThat(eventos).anyMatch(ev -> ev.getTipoEvento() == TipoEventoEsteira.LASER_LOST);
    }

    @Test
    @DisplayName("TESTE 6: Editar esteira e sensor via objeto parcial não deve zerar estado nem telemetria")
    void teste6_editarParcial_devePreservarTelemetriaEEstado() {
        // Coloca esteira em RUNNING e grava telemetria no sensor
        sensorService.processarTelemetria(sensor.getId(), 2400, true, true, LocalDateTime.now(), null);

        // Simula formulário MVC enviando apenas id, nome, localizacao, ativa
        Esteira edicaoEsteira = new Esteira("Esteira 01 Renomeada", "Setor B", true);
        edicaoEsteira.setId(esteira.getId());
        esteiraService.salvar(edicaoEsteira);

        Esteira esteiraAtualizada = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(esteiraAtualizada.getNome()).isEqualTo("Esteira 01 Renomeada");
        assertThat(esteiraAtualizada.getEstado()).isEqualTo(EstadoEsteira.RUNNING);
        assertThat(esteiraAtualizada.getUltimoPulso()).isNotNull();
        assertThat(esteiraAtualizada.getStopTimeoutSeconds()).isEqualTo(2);

        // Simula formulário MVC de edição do sensor enviando apenas id, modelo, esteira
        Sensor edicaoSensor = new Sensor();
        edicaoSensor.setId(sensor.getId());
        edicaoSensor.setModelo("LDR-001-V2");
        edicaoSensor.setEsteira(esteiraAtualizada);
        sensorService.salvar(edicaoSensor);

        Sensor sensorAtualizado = sensorRepository.findById(sensor.getId()).orElseThrow();
        assertThat(sensorAtualizado.getModelo()).isEqualTo("LDR-001-V2");
        assertThat(sensorAtualizado.getApiKey()).isEqualTo("CHAVE-TESTE-12345");
        assertThat(sensorAtualizado.getUltimoValorLdr()).isEqualTo(2400);
        assertThat(sensorAtualizado.getLaserDetectado()).isTrue();
        assertThat(sensorAtualizado.getQuantidadePulsos()).isEqualTo(1L);
    }

    @Test
    @DisplayName("TESTE 7: Deve permitir restaurar stopTimeoutSeconds de volta para o padrão 15s")
    void teste7_restaurarTimeoutPadrao15s_deveAtualizarCorretamente() {
        Esteira edicao = new Esteira("Esteira 01", "Linha de Produção Principal", true);
        edicao.setId(esteira.getId());
        edicao.setStopTimeoutSeconds(15);
        edicao.setOfflineTimeoutSeconds(15);
        esteiraService.salvar(edicao);

        Esteira atualizada = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(atualizada.getStopTimeoutSeconds()).isEqualTo(15);
        assertThat(atualizada.getOfflineTimeoutSeconds()).isEqualTo(15);
    }

    @Test
    @DisplayName("TESTE 8 (C6): Watchdog deve executar RUNNING -> STOPPED -> OFFLINE com duração real e evento final aberto")
    void teste8_watchdog_cicloRunningStoppedOffline_devePreservarStoppedEDuracoesReais() {
        esteira.setStopTimeoutSeconds(15);
        esteira.setOfflineTimeoutSeconds(30);
        esteiraRepository.save(esteira);

        // 1. Pulso inicial -> RUNNING com evento START aberto
        sensorService.processarTelemetria(sensor.getId(), 1950, true, true, LocalDateTime.now(), null);

        EventoEsteira startAberto = eventoRepository
                .findTopByEsteira_IdAndDataHoraFimIsNullOrderByDataHoraInicioDesc(esteira.getId())
                .orElseThrow();
        assertThat(startAberto.getTipoEvento()).isEqualTo(TipoEventoEsteira.START);
        assertThat(startAberto.getDataHoraFim()).isNull();

        // 2. Simula 20s em RUNNING sem novos pulsos (mesmo que ultimoContato também > 30s, STOP deve vir antes)
        LocalDateTime ha20s = LocalDateTime.now().minusSeconds(20);
        startAberto.setDataHoraInicio(ha20s);
        eventoRepository.save(startAberto);

        Esteira e = esteiraRepository.findById(esteira.getId()).orElseThrow();
        e.setUltimoPulso(ha20s);
        e.setUltimoContato(LocalDateTime.now().minusSeconds(35));
        esteiraRepository.save(e);

        esteiraMonitorService.verificarTimeouts();

        Esteira aposStop = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(aposStop.getEstado()).isEqualTo(EstadoEsteira.STOPPED);

        // 3. Simula 15s em STOPPED antes do próximo ciclo de watchdog para OFFLINE
        EventoEsteira stopAberto = eventoRepository
                .findTopByEsteira_IdAndDataHoraFimIsNullOrderByDataHoraInicioDesc(esteira.getId())
                .orElseThrow();
        assertThat(stopAberto.getTipoEvento()).isEqualTo(TipoEventoEsteira.STOP);
        stopAberto.setDataHoraInicio(LocalDateTime.now().minusSeconds(15));
        eventoRepository.save(stopAberto);

        esteiraMonitorService.verificarTimeouts();

        Esteira aposOffline = esteiraRepository.findById(esteira.getId()).orElseThrow();
        assertThat(aposOffline.getEstado()).isEqualTo(EstadoEsteira.OFFLINE);

        List<EventoEsteira> eventos = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteira.getId(), org.springframework.data.domain.PageRequest.of(0, 10));
        EventoEsteira evStart = eventos.stream()
                .filter(ev -> ev.getTipoEvento() == TipoEventoEsteira.START)
                .findFirst().orElseThrow();
        EventoEsteira evStop = eventos.stream()
                .filter(ev -> ev.getTipoEvento() == TipoEventoEsteira.STOP)
                .findFirst().orElseThrow();
        EventoEsteira evOffline = eventos.stream()
                .filter(ev -> ev.getTipoEvento() == TipoEventoEsteira.OFFLINE)
                .findFirst().orElseThrow();

        assertThat(evStart.getDataHoraFim()).isNotNull();
        assertThat(evStart.getDuracaoSegundos()).isGreaterThanOrEqualTo(19L);
        assertThat(evStop.getDataHoraFim()).isNotNull();
        assertThat(evStop.getDuracaoSegundos()).isGreaterThanOrEqualTo(14L);
        assertThat(evOffline.getDataHoraFim()).isNull();
        assertThat(evOffline.getDuracaoSegundos()).isNull();
    }

    @Test
    @DisplayName("TESTE 9 (C6): Evento diagnóstico pontual (LASER_LOST) não deve fechar START aberto")
    void teste9_eventoPontual_naoDeveEncerrarEventoDeOperacaoEmAndamento() {
        sensorService.processarTelemetria(sensor.getId(), 2200, true, true, LocalDateTime.now(), null);
        sensorService.processarTelemetria(sensor.getId(), 120, false, false, LocalDateTime.now(), null);

        List<EventoEsteira> eventos = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteira.getId(), org.springframework.data.domain.PageRequest.of(0, 10));
        EventoEsteira evStart = eventos.stream()
                .filter(ev -> ev.getTipoEvento() == TipoEventoEsteira.START)
                .findFirst().orElseThrow();
        EventoEsteira evLaserLost = eventos.stream()
                .filter(ev -> ev.getTipoEvento() == TipoEventoEsteira.LASER_LOST)
                .findFirst().orElseThrow();

        assertThat(evStart.getDataHoraFim()).isNull();
        assertThat(evLaserLost.getDataHoraFim()).isNotNull();
        assertThat(evLaserLost.getDuracaoSegundos()).isEqualTo(0L);
    }

    @Test
    @DisplayName("TESTE 10 (C6): Nova esteira deve iniciar com timeouts padrão 15s (STOP) e 30s (OFFLINE)")
    void teste10_esteiraNova_deveTerTimeoutsPadrao15sE30s() {
        Esteira nova = new Esteira("Esteira Padrão C6", "Linha de Teste", true);
        assertThat(nova.getStopTimeoutSeconds()).isEqualTo(15);
        assertThat(nova.getOfflineTimeoutSeconds()).isEqualTo(30);
    }
}
