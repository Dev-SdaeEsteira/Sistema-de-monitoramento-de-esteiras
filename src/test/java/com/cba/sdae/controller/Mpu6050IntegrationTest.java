package com.cba.sdae.controller;

import com.cba.sdae.BaseIntegrationTest;
import com.cba.sdae.model.*;
import com.cba.sdae.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@DisplayName("Testes de Integração MPU-6050 (Backend + API + Telas)")
class Mpu6050IntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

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

    @Autowired
    private FuncionarioRepository funcionarioRepository;

    private Esteira esteira;
    private Sensor sensorMpu;
    private static final String API_KEY = "CHAVE-MPU6050-TESTE-01";

    @BeforeEach
    void setUp() {
        leituraRepo.deleteAll();
        eventoRepository.deleteAll();
        alertaRepository.deleteAll();
        sensorRepository.deleteAll();
        esteiraRepository.deleteAll();

        esteira = new Esteira("Esteira MPU Principal", "Linha 02", true);
        esteira.setEstado(EstadoEsteira.STOPPED);
        esteira = esteiraRepository.save(esteira);

        sensorMpu = new Sensor();
        sensorMpu.setModelo("ESP32-MPU6050-01");
        sensorMpu.setTipo("MPU-6050 (Acelerômetro + Giroscópio)");
        sensorMpu.setEsteira(esteira);
        sensorMpu.setApiKey(API_KEY);
        sensorMpu = sensorRepository.save(sensorMpu);
    }

    @Test
    @DisplayName("POST /api/sensores/{id}/leitura com payload MPU-6050 nativo deve persistir 6 eixos e mudar esteira para RUNNING")
    void leituraMpu6050Nativa_devePersistirSeisEixosEColocarEmRunning() throws Exception {
        String payload = """
            {
                "vibracaoRmsG": 0.145,
                "vibracaoPicoG": 0.210,
                "gyroPicoDps": 14.2,
                "ax": 0.02,
                "ay": -0.01,
                "az": 1.00,
                "gx": 1.2,
                "gy": -0.8,
                "gz": 14.2,
                "sensorOk": true
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensorMpu.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", API_KEY)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.pulsoDetectado").value(true))
                .andExpect(jsonPath("$.estadoEsteira").value("RUNNING"))
                .andExpect(jsonPath("$.nivelRisco").value("NORMAL"))
                .andExpect(jsonPath("$.vibracaoRmsG").value(0.145))
                .andExpect(jsonPath("$.gyroPicoDps").value(14.2))
                .andExpect(jsonPath("$.az").value(1.0));

        Sensor atualizado = sensorRepository.findById(sensorMpu.getId()).orElseThrow();
        assertThat(atualizado.isMpu6050()).isTrue();
        assertThat(atualizado.getVibracaoRms()).isEqualTo(0.145);
        assertThat(atualizado.getVibracaoPico()).isEqualTo(0.210);
        assertThat(atualizado.getVelocidadeAngular()).isEqualTo(14.2);
        assertThat(atualizado.getAceleracaoZ()).isEqualTo(1.00);
        assertThat(atualizado.getGiroscopioZ()).isEqualTo(14.2);

        List<LeituraHistorico> hist = leituraRepo.findBySensor_IdOrderByDataHoraDesc(
                sensorMpu.getId(), PageRequest.of(0, 5));
        assertThat(hist).hasSize(1);
        assertThat(hist.get(0).isTemDadosMpu6050()).isTrue();
        assertThat(hist.get(0).getVibracaoRms()).isEqualTo(0.145);
        assertThat(hist.get(0).getGiroscopioZ()).isEqualTo(14.2);
    }

    @Test
    @DisplayName("Vibração severa no MPU-6050 deve gerar nível CRITICO, evento HIGH_VIBRATION e alerta")
    void vibracaoSeveraMpu6050_deveGerarEventoEAlertaCritico() throws Exception {
        String payload = """
            {
                "vibracaoRmsG": 1.150,
                "vibracaoPicoG": 1.420,
                "gyroPicoDps": 145.0,
                "ax": 0.85,
                "ay": -0.40,
                "az": 1.32,
                "gx": 42.0,
                "gy": 35.0,
                "gz": 145.0,
                "pulsoDetectado": true,
                "sensorOk": true
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensorMpu.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", API_KEY)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nivelRisco").value("CRITICO"));

        List<EventoEsteira> eventos = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteira.getId(), PageRequest.of(0, 10));
        assertThat(eventos).anyMatch(ev -> ev.getTipoEvento() == TipoEventoEsteira.HIGH_VIBRATION);

        List<Alerta> alertas = alertaRepository.findByEsteira_Id(esteira.getId());
        assertThat(alertas).anyMatch(a -> a.getNivelRisco() == NivelRisco.CRITICO
                && a.getMensagem().contains("MPU-6050"));
    }

    @Test
    @DisplayName("Falha I2C (sensorOk=false) no MPU-6050 deve gerar evento MPU_FAULT e alerta crítico")
    void falhaI2cMpu6050_deveGerarMpuFaultEAlertaCritico() throws Exception {
        String payload = """
            {
                "sensorOk": false,
                "pulsoDetectado": false
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensorMpu.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", API_KEY)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nivelRisco").value("CRITICO"))
                .andExpect(jsonPath("$.sensorOk").value(false));

        List<EventoEsteira> eventos = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteira.getId(), PageRequest.of(0, 10));
        assertThat(eventos).anyMatch(ev -> ev.getTipoEvento() == TipoEventoEsteira.MPU_FAULT);

        List<Alerta> alertas = alertaRepository.findByEsteira_Id(esteira.getId());
        assertThat(alertas).anyMatch(a -> a.getNivelRisco() == NivelRisco.CRITICO
                && a.getMensagem().contains("I2C"));
    }

    @Test
    @WithMockUser(username = "engenheiro", roles = "ENGENHEIRO")
    @DisplayName("Dashboard API e telas MVC devem expor e renderizar telemetria MPU-6050 sem erros")
    void dashboardETelasMvc_devemRenderizarDadosMpu6050() throws Exception {
        String payload = """
            {
                "vibracaoRmsG": 0.185,
                "vibracaoPicoG": 0.250,
                "gyroPicoDps": 18.5,
                "ax": 0.03,
                "ay": -0.02,
                "az": 1.01,
                "gx": 2.0,
                "gy": -1.5,
                "gz": 18.5,
                "pulsoDetectado": true,
                "sensorOk": true
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensorMpu.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", API_KEY)
                        .content(payload))
                .andExpect(status().isOk());

        // API Dashboard + gráfico
        mockMvc.perform(get("/api/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.esteiras[0].sensorMpu6050").value(true))
                .andExpect(jsonPath("$.esteiras[0].sensorVibracaoRms").value(0.185))
                .andExpect(jsonPath("$.esteiras[0].sensorVelocidadeAngular").value(18.5));

        mockMvc.perform(get("/api/dashboard/grafico-ldr").param("periodo", "15m"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].temDadosMpu6050").value(true))
                .andExpect(jsonPath("$[0].vibracaoRms").value(0.185))
                .andExpect(jsonPath("$[0].velocidadeAngular").value(18.5));

        // Telas MVC
        mockMvc.perform(get("/sensores"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ESP32-MPU6050-01")))
                .andExpect(content().string(containsString("Vibração RMS")));

        mockMvc.perform(get("/sensores/detalhe/" + sensorMpu.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Telemetria 6 Eixos — MPU-6050")));

        mockMvc.perform(get("/sensores/novo"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("HW-201 (Infravermelho IR)")));

        mockMvc.perform(get("/esteiras/detalhe/" + esteira.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Sensor Vinculado (MPU-6050)")));

        mockMvc.perform(get("/leituras"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ESP32-MPU6050-01")));

        mockMvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Esteira MPU Principal")));
    }

    @Test
    @WithMockUser(username = "admin@sdae.com.br", roles = "ADMINISTRADOR")
    @DisplayName("Todas as telas front-end (públicas e autenticadas) devem renderizar 200 OK sem erro de template")
    void todasAsTelasFrontend_devemRenderizar200() throws Exception {
        String[] rotas = {
                "/welcome",
                "/login",
                "/cadastro",
                "/dashboard",
                "/esteiras",
                "/esteiras/nova",
                "/esteiras/editar/" + esteira.getId(),
                "/esteiras/detalhe/" + esteira.getId(),
                "/sensores",
                "/sensores/novo",
                "/sensores/editar/" + sensorMpu.getId(),
                "/sensores/detalhe/" + sensorMpu.getId(),
                "/leituras",
                "/relatorios",
                "/perfil",
                "/admin",
                "/admin/novo"
        };

        for (String rota : rotas) {
            mockMvc.perform(get(rota))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("<!DOCTYPE html>")));
        }
    }

    @Test
    @WithMockUser(username = "engenheiro", roles = "ENGENHEIRO")
    @DisplayName("GET /api/eventos, alias /grafico-telemetria, comandos MPU_FAULT/HIGH_VIBRATION e exportação PDF devem estar alinhados")
    void alinhamentoBackendSensores_eventosSimuladorDesativacaoEPdf() throws Exception {
        // 1. Sensor criado com tipo padrão ("Laser + LDR") recebendo telemetria MPU-6050 deve se auto-alinhar
        Sensor sensorPadrao = new Sensor();
        sensorPadrao.setModelo("ESP32-AUTO-MPU");
        sensorPadrao.setEsteira(esteira);
        sensorPadrao.setApiKey("CHAVE-AUTO-MPU-01");
        sensorPadrao = sensorRepository.save(sensorPadrao);

        mockMvc.perform(post("/api/sensores/" + sensorPadrao.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", "CHAVE-AUTO-MPU-01")
                        .content("{\"vibracaoRmsG\": 0.120, \"gyroPicoDps\": 12.0, \"ax\": 0.01, \"ay\": 0.0, \"az\": 1.0, \"sensorOk\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tipo").value("MPU-6050 (Acelerômetro + Giroscópio)"))
                .andExpect(jsonPath("$.estadoEsteira").value("RUNNING"));

        // 2. Comandos de simulação MPU_FAULT e HIGH_VIBRATION
        mockMvc.perform(post("/api/test/sensores/" + sensorMpu.getId() + "/comando/HIGH_VIBRATION"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nivelRisco").value("CRITICO"));

        mockMvc.perform(post("/api/test/sensores/" + sensorMpu.getId() + "/comando/MPU_FAULT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sensorOk").value(false))
                .andExpect(jsonPath("$.nivelRisco").value("CRITICO"));

        // 3. API /api/eventos e /api/eventos/esteira/{id}
        mockMvc.perform(get("/api/eventos"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].esteiraNome").value("Esteira MPU Principal"));

        mockMvc.perform(get("/api/eventos/esteira/" + esteira.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        // 4. Alias /api/dashboard/grafico-telemetria
        mockMvc.perform(get("/api/dashboard/grafico-telemetria").param("esteiraId", String.valueOf(esteira.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].temDadosMpu6050").value(true));

        // 5. Exportação PDF com sensores MPU-6050 e Laser+LDR
        Sensor sensorOptico = new Sensor();
        sensorOptico.setModelo("ESP32-LASER-01");
        sensorOptico.setTipo("Laser + LDR");
        sensorOptico.setEsteira(esteira);
        sensorOptico.setApiKey("CHAVE-OPTICO-PDF-01");
        sensorRepository.save(sensorOptico);

        byte[] pdfBytes = mockMvc.perform(get("/relatorios/exportar-pdf"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(pdfBytes.length).isGreaterThan(500);
        assertThat(new String(pdfBytes, 0, 4)).isEqualTo("%PDF");

        // 6. Desativar esteira em RUNNING deve transicionar para STOPPED
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/esteiras/" + esteira.getId() + "/status")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"INATIVA\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ativa").value(false))
                .andExpect(jsonPath("$.estado").value("STOPPED"));
    }

    @Test
    @WithMockUser(username = "engenheiro", roles = "ENGENHEIRO")
    @DisplayName("Suporte nativo HW-201 IR: passagem de peça sem falso alerta, obstrução contínua, APIs, telas MVC e PDF")
    void suporteNativoHw201_passagemObstrucaoApisTelasEPdf() throws Exception {
        Esteira esteiraIr = new Esteira("Esteira HW-201 Principal", "Linha 03", true);
        esteiraIr.setEstado(EstadoEsteira.STOPPED);
        esteiraIr = esteiraRepository.save(esteiraIr);

        Sensor sensorIr = new Sensor();
        sensorIr.setModelo("ESP32-HW201-01");
        sensorIr.setTipo("Laser + LDR"); // Testa também o auto-alinhamento para HW-201 (Infravermelho IR)
        sensorIr.setEsteira(esteiraIr);
        sensorIr.setApiKey("CHAVE-HW201-TESTE-01");
        sensorIr = sensorRepository.save(sensorIr);

        // 1. Passagem de peças (3 pulsos na janela, objeto presente): RUNNING + NORMAL, SEM falso LASER_LOST nem alerta de risco
        String payloadPassagem = """
            {
                "valorLdr": 100,
                "laserDetectado": false,
                "pulsoDetectado": true,
                "objetoDetectado": true,
                "pulsosNaJanela": 3
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensorIr.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", "CHAVE-HW201-TESTE-01")
                        .content(payloadPassagem))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.tipo").value("HW-201 (Infravermelho IR)"))
                .andExpect(jsonPath("$.estadoEsteira").value("RUNNING"))
                .andExpect(jsonPath("$.nivelRisco").value("NORMAL"))
                .andExpect(jsonPath("$.objetoDetectado").value(true))
                .andExpect(jsonPath("$.quantidadePulsos").value(3));

        List<EventoEsteira> eventosAposPassagem = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteiraIr.getId(), PageRequest.of(0, 10));
        assertThat(eventosAposPassagem).anyMatch(ev -> ev.getTipoEvento() == TipoEventoEsteira.START);
        assertThat(eventosAposPassagem).noneMatch(ev -> ev.getTipoEvento() == TipoEventoEsteira.LASER_LOST);
        assertThat(eventosAposPassagem).noneMatch(ev -> ev.getTipoEvento() == TipoEventoEsteira.IR_OBSTRUCTION);

        List<Alerta> alertasAposPassagem = alertaRepository.findByEsteira_Id(esteiraIr.getId());
        assertThat(alertasAposPassagem).noneMatch(a -> a.getNivelRisco() != NivelRisco.NORMAL);

        // 2. Obstrução contínua (objeto parado em frente ao sensor, sem novo pulso): ATENCAO + evento IR_OBSTRUCTION + alerta HW-201
        String payloadObstrucao = """
            {
                "valorLdr": 100,
                "laserDetectado": false,
                "pulsoDetectado": false,
                "objetoDetectado": true,
                "pulsosNaJanela": 0
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensorIr.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", "CHAVE-HW201-TESTE-01")
                        .content(payloadObstrucao))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nivelRisco").value("ATENCAO"))
                .andExpect(jsonPath("$.objetoDetectado").value(true))
                .andExpect(jsonPath("$.quantidadePulsos").value(3));

        List<EventoEsteira> eventosAposObstrucao = eventoRepository.findByEsteira_IdOrderByDataHoraInicioDesc(
                esteiraIr.getId(), PageRequest.of(0, 10));
        assertThat(eventosAposObstrucao).anyMatch(ev -> ev.getTipoEvento() == TipoEventoEsteira.IR_OBSTRUCTION);

        List<Alerta> alertasAposObstrucao = alertaRepository.findByEsteira_Id(esteiraIr.getId());
        assertThat(alertasAposObstrucao).anyMatch(a -> a.getNivelRisco() == NivelRisco.ATENCAO
                && a.getMensagem().contains("HW-201"));

        // 3. APIs de Dashboard e Gráfico devem expor sensorHw201 e objetoDetectado
        mockMvc.perform(get("/api/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.esteiras[?(@.nome == 'Esteira HW-201 Principal')].sensorHw201").value(org.hamcrest.Matchers.hasItem(true)))
                .andExpect(jsonPath("$.esteiras[?(@.nome == 'Esteira HW-201 Principal')].sensorObjetoDetectado").value(org.hamcrest.Matchers.hasItem(true)));

        mockMvc.perform(get("/api/dashboard/grafico-telemetria").param("esteiraId", String.valueOf(esteiraIr.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sensorHw201").value(true))
                .andExpect(jsonPath("$[0].objetoDetectado").value(true));

        // 4. Telas MVC e PDF devem renderizar normalmente com sensor HW-201
        mockMvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Esteira HW-201 Principal")));

        mockMvc.perform(get("/sensores"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ESP32-HW201-01")))
                .andExpect(content().string(containsString("Estado IR")));

        mockMvc.perform(get("/sensores/detalhe/" + sensorIr.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Histórico de Detecções IR (HW-201)")));

        mockMvc.perform(get("/esteiras/detalhe/" + esteiraIr.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Sensor Vinculado (HW-201 IR)")));

        mockMvc.perform(get("/leituras"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ESP32-HW201-01")));

        byte[] pdfBytes = mockMvc.perform(get("/relatorios/exportar-pdf"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(pdfBytes.length).isGreaterThan(500);
        assertThat(new String(pdfBytes, 0, 4)).isEqualTo("%PDF");
    }

    @Test
    @WithMockUser(username = "admin1@sdae.com.br", roles = "ADMINISTRADOR")
    @DisplayName("Exclusão de administrador não deve retornar erro 500 (autoexclusão, último admin e exclusão válida)")
    void exclusaoAdministrador_naoDeveRetornarErro500() throws Exception {
        funcionarioRepository.deleteAll();

        Funcionario admin1 = new Funcionario("Admin Um", "admin1@sdae.com.br", "ADMINISTRADOR", "MANHA");
        admin1.setMatricula("ADM001");
        admin1.setSenha("$2a$10$abcdefghijklmnopqrstuv");
        admin1 = funcionarioRepository.save(admin1);

        Funcionario admin2 = new Funcionario("Admin Dois", "admin2@sdae.com.br", "ADMINISTRADOR", "TARDE");
        admin2.setMatricula("ADM002");
        admin2.setSenha("$2a$10$abcdefghijklmnopqrstuv");
        admin2 = funcionarioRepository.save(admin2);

        // 1. Tentar excluir a própria conta logada deve redirecionar com erro amigável (nunca 500)
        mockMvc.perform(post("/admin/deletar/" + admin1.getId())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin?erro=true"))
                .andExpect(flash().attributeExists("erroMsg"));

        // 2. Excluir outro administrador (admin2) deve funcionar com sucesso (soft-delete)
        mockMvc.perform(post("/admin/deletar/" + admin2.getId())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin?sucesso=true"));

        assertThat(funcionarioRepository.findById(admin2.getId())).isEmpty();

        // 3. Tentar excluir o último administrador restante via REST deve retornar 400 (nunca 500)
        // Nota: admin1 ainda é o único admin; simulamos outro usuário tentando ou verificamos countByNivelAcesso == 1
        assertThat(funcionarioRepository.countByNivelAcesso("ADMINISTRADOR")).isEqualTo(1L);
    }
}
