package com.cba.sdae.controller;

import com.cba.sdae.BaseIntegrationTest;
import com.cba.sdae.model.Esteira;
import com.cba.sdae.model.EstadoEsteira;
import com.cba.sdae.model.Sensor;
import com.cba.sdae.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@DisplayName("Testes de API REST para Sensores e Simulação")
class SensorApiIntegrationTest extends BaseIntegrationTest {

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

    private Esteira esteira;
    private Sensor sensor;
    private final String API_KEY = "CHAVE-API-SECRETA-123";

    @BeforeEach
    void setUp() {
        leituraRepo.deleteAll();
        eventoRepository.deleteAll();
        alertaRepository.deleteAll();
        sensorRepository.deleteAll();
        esteiraRepository.deleteAll();

        esteira = new Esteira("Esteira Teste API", "Setor Teste", true);
        esteira.setEstado(EstadoEsteira.STOPPED);
        esteira = esteiraRepository.save(esteira);

        sensor = new Sensor();
        sensor.setModelo("ESP32-LASER-LDR");
        sensor.setEsteira(esteira);
        sensor.setApiKey(API_KEY);
        sensor = sensorRepository.save(sensor);
    }

    @Test
    @DisplayName("POST /api/sensores/{id}/leitura com API Key correta deve retornar 200 e JSON de resposta")
    void registrarLeitura_apiKeyCorreta_deveRetornar200() throws Exception {
        String payload = """
            {
                "valorLdr": 1820,
                "laserDetectado": true,
                "pulsoDetectado": true
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensor.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", API_KEY)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.valorLdr").value(1820))
                .andExpect(jsonPath("$.laserDetectado").value(true))
                .andExpect(jsonPath("$.pulsoDetectado").value(true))
                .andExpect(jsonPath("$.estadoEsteira").value("RUNNING"));
    }

    @Test
    @DisplayName("POST /api/sensores/{id}/leitura com API Key incorreta deve retornar 401")
    void registrarLeitura_apiKeyIncorreta_deveRetornar401() throws Exception {
        String payload = """
            {
                "valorLdr": 1820,
                "laserDetectado": true,
                "pulsoDetectado": true
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensor.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", "CHAVE-ERRADA")
                        .content(payload))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("POST /api/test/sensores/{id}/leitura sem API key deve ser permitido para simulação")
    void simularLeitura_semApiKey_deveRetornar200() throws Exception {
        String payload = """
            {
                "valorLdr": 1950,
                "laserDetectado": true,
                "pulsoDetectado": true
            }
        """;

        mockMvc.perform(post("/api/test/sensores/" + sensor.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.estadoEsteira").value("RUNNING"));
    }

    @Test
    @DisplayName("POST /api/test/sensores/{id}/comando/STOP deve alterar estado para STOPPED")
    void simularComando_stop_deveAlterarParaStopped() throws Exception {
        mockMvc.perform(post("/api/test/sensores/" + sensor.getId() + "/comando/STOP"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sucesso").value(true))
                .andExpect(jsonPath("$.novoEstado").value("STOPPED"));
    }

    @Test
    @WithMockUser(username = "operador", roles = "OPERADOR")
    @DisplayName("GET /api/dashboard deve retornar contadores e dados reais")
    void getDashboard_deveRetornarKpis() throws Exception {
        mockMvc.perform(get("/api/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.esteirasFuncionando").exists())
                .andExpect(jsonPath("$.esteirasParadas").exists())
                .andExpect(jsonPath("$.esteirasOffline").exists())
                .andExpect(jsonPath("$.esteiras").isArray());
    }

    @Test
    @WithMockUser(username = "operador", roles = "OPERADOR")
    @DisplayName("GET /api/dashboard/grafico-ldr deve respeitar o período informado")
    void getGraficoLdr_deveRespeitarPeriodo() throws Exception {
        // Insere uma leitura antiga (2h atrás) e uma recente (agora)
        leituraRepo.save(new com.cba.sdae.model.LeituraHistorico(
                sensor, esteira, 1100, true, true, EstadoEsteira.RUNNING, 10.0,
                com.cba.sdae.model.NivelRisco.NORMAL, java.time.LocalDateTime.now().minusHours(2)));
        leituraRepo.save(new com.cba.sdae.model.LeituraHistorico(
                sensor, esteira, 2300, true, true, EstadoEsteira.RUNNING, 10.0,
                com.cba.sdae.model.NivelRisco.NORMAL, java.time.LocalDateTime.now()));

        // Período 5m deve retornar apenas a leitura recente
        mockMvc.perform(get("/api/dashboard/grafico-ldr").param("periodo", "5m"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].valorLdr").value(2300));

        // Período 24h deve retornar ambas as leituras em ordem cronológica
        mockMvc.perform(get("/api/dashboard/grafico-ldr").param("periodo", "24h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].valorLdr").value(1100))
                .andExpect(jsonPath("$[1].valorLdr").value(2300));
    }

    @Test
    @WithMockUser(username = "operador", roles = "OPERADOR")
    @DisplayName("Telas MVC para OPERADOR devem renderizar 200 e ocultar botões restritos")
    void telasOperador_devemOcultarBotoesRestritos() throws Exception {
        mockMvc.perform(get("/dashboard"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/esteiras"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/esteiras/nova"))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/esteiras/deletar/"))));

        mockMvc.perform(get("/sensores"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/sensores/novo"))));

        mockMvc.perform(get("/sensores/detalhe/" + sensor.getId()))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("CHAVE-AP"))));

        mockMvc.perform(get("/relatorios"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/alertas/deletar/"))));
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMINISTRADOR")
    @DisplayName("Requisição com JSON inválido deve retornar 400 (não 500)")
    void jsonInvalido_deveRetornar400() throws Exception {
        mockMvc.perform(post("/api/esteiras")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{json-quebrado"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("POST /api/sensores/{id}/leitura com booleano malformado deve retornar 400")
    void registrarLeitura_booleanoInvalido_deveRetornar400() throws Exception {
        String payload = """
            {
                "objetoDetectado": "invalido",
                "pulsoDetectado": true
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensor.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", API_KEY)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /api/sensores/{id}/leitura com pulsosNaJanela fora da faixa deve retornar 400")
    void registrarLeitura_pulsosForaDaFaixa_deveRetornar400() throws Exception {
        String payload = """
            {
                "objetoDetectado": true,
                "pulsoDetectado": true,
                "pulsosNaJanela": 99999
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensor.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", API_KEY)
                        .content(payload))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /api/sensores/{id}/leitura com pulsosNaJanela > 0 deve inferir pulso e somar peças corretamente")
    void registrarLeitura_pulsosNaJanelaPositivo_deveInferirPulso() throws Exception {
        String payload = """
            {
                "objetoDetectado": false,
                "pulsoDetectado": false,
                "pulsosNaJanela": 4
            }
        """;

        mockMvc.perform(post("/api/sensores/" + sensor.getId() + "/leitura")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-Key", API_KEY)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pulsoDetectado").value(true))
                .andExpect(jsonPath("$.quantidadePulsos").value(4))
                .andExpect(jsonPath("$.estadoEsteira").value("RUNNING"));
    }
}
