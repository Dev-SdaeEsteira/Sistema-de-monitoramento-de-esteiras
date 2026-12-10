package com.cba.sdae.controller.rest;

import com.cba.sdae.dto.SensorRequestDTO;
import com.cba.sdae.model.EstadoEsteira;
import com.cba.sdae.model.LeituraHistorico;
import com.cba.sdae.model.Sensor;
import com.cba.sdae.model.TipoEventoEsteira;
import com.cba.sdae.repository.LeituraHistoricoRepository;
import com.cba.sdae.service.EsteiraService;
import com.cba.sdae.service.EventoEsteiraService;
import com.cba.sdae.service.SensorService;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/sensores")
public class SensorRestController {

    private static final int MAX_PULSOS_POR_JANELA = 500;
    private static final int MAX_REQS_POR_SEGUNDO  = 30;

    private final ConcurrentHashMap<Long, long[]> rateLimitPorSensor = new ConcurrentHashMap<>();

    private final SensorService              sensorService;
    private final EsteiraService             esteiraService;
    private final LeituraHistoricoRepository leituraRepo;
    private final EventoEsteiraService       eventoService;

    public SensorRestController(SensorService sensorService,
                                EsteiraService esteiraService,
                                LeituraHistoricoRepository leituraRepo,
                                EventoEsteiraService eventoService) {
        this.sensorService  = sensorService;
        this.esteiraService = esteiraService;
        this.leituraRepo    = leituraRepo;
        this.eventoService  = eventoService;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<Sensor> listar() { return sensorService.listarTodos(); }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Sensor> buscarPorId(@PathVariable Long id) {
        return sensorService.buscarPorId(id).map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/leitura")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Double> leitura(@PathVariable Long id) {
        return sensorService.buscarPorId(id)
                .map(s -> ResponseEntity.ok(s.getLeituraAtual()))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/historico")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<LeituraHistorico>> historico(@PathVariable Long id,
                                                            @RequestParam(defaultValue = "0") int pagina,
                                                            @RequestParam(defaultValue = "30") int qtd) {
        if (sensorService.buscarPorId(id).isEmpty()) return ResponseEntity.notFound().build();
        int page = Math.max(0, pagina);
        int limit = Math.clamp(qtd, 1, 100);
        return ResponseEntity.ok(leituraRepo.findBySensor_IdOrderByDataHoraDesc(id, PageRequest.of(page, limit)));
    }

    @GetMapping("/leituras")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<LeituraHistorico>> listarLeituras(
            @RequestParam(required = false) Long esteiraId,
            @RequestParam(required = false) Long sensorId,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "50") int tamanho) {
        int limit = Math.clamp(tamanho, 1, 200);
        int page = Math.max(0, pagina);
        return ResponseEntity.ok(leituraRepo.filtrarLeituras(esteiraId, sensorId, PageRequest.of(page, limit)));
    }

    @GetMapping("/esteira/{esteiraId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Sensor>> porEsteira(@PathVariable Long esteiraId) {
        if (esteiraService.buscarPorId(esteiraId).isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(sensorService.listarPorEsteira(esteiraId));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<?> criar(@Valid @RequestBody SensorRequestDTO dto,
                                   @RequestParam(required = false) Long esteiraId) {
        Long targetEsteiraId = esteiraId != null ? esteiraId : dto.getEsteiraId();
        if (targetEsteiraId == null) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Informe a esteira vinculada ao sensor."));
        }
        var esteira = esteiraService.buscarPorId(targetEsteiraId);
        if (esteira.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Esteira não encontrada: " + targetEsteiraId));
        }

        Sensor sensor = new Sensor();
        sensor.setModelo(dto.getModelo());
        sensor.setDescricao(dto.getDescricao());
        if (dto.getTipo() != null && !dto.getTipo().isBlank()) {
            sensor.setTipo(dto.getTipo());
        }
        sensor.setLeituraAtual(dto.getLeituraAtual() != null ? dto.getLeituraAtual() : 0.0);
        sensor.setEsteira(esteira.get());
        return ResponseEntity.status(HttpStatus.CREATED).body(sensorService.salvar(sensor));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<?> atualizar(@PathVariable Long id,
                                       @Valid @RequestBody SensorRequestDTO dto,
                                       @RequestParam(required = false) Long esteiraId) {
        Long targetEsteiraId = esteiraId != null ? esteiraId : dto.getEsteiraId();
        return sensorService.buscarPorId(id).map(s -> {
            if (dto.getModelo()       != null) s.setModelo(dto.getModelo());
            if (dto.getLeituraAtual() != null) s.setLeituraAtual(dto.getLeituraAtual());
            if (dto.getDescricao()    != null) s.setDescricao(dto.getDescricao());
            if (dto.getTipo()         != null && !dto.getTipo().isBlank()) s.setTipo(dto.getTipo());
            if (targetEsteiraId != null) {
                var esteira = esteiraService.buscarPorId(targetEsteiraId);
                if (esteira.isEmpty()) {
                    return ResponseEntity.badRequest()
                            .body(Map.of("erro", "Esteira não encontrada: " + targetEsteiraId));
                }
                s.setEsteira(esteira.get());
            }
            return ResponseEntity.ok(sensorService.salvar(s));
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/rotacionar-api-key")
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<?> rotacionarApiKey(@PathVariable Long id) {
        try {
            Sensor sensor = sensorService.rotacionarApiKey(id);
            return ResponseEntity.ok(Map.of(
                "mensagem", "Chave de API rotacionada com sucesso",
                "apiKey", sensor.getApiKey()
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    /**
     * Endpoint oficial usado pelo ESP32 com autenticação via X-API-Key.
     * Suporta novo payload (valorLdr, laserDetectado, pulsoDetectado) e formato legado (valor).
     */
    @PostMapping("/{id}/leitura")
    public ResponseEntity<?> registrarLeitura(@PathVariable Long id,
                                              @RequestHeader(value = "X-API-Key", required = false) String apiKey,
                                              @RequestBody(required = false) Map<String, Object> body) {
        var optSensor = sensorService.buscarPorId(id);
        if (optSensor.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        Sensor s = optSensor.get();

        // Validação da API Key
        if (s.getApiKey() == null || apiKey == null ||
            !java.security.MessageDigest.isEqual(
                s.getApiKey().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                apiKey.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("erro", "Chave de API inválida ou ausente para este sensor."));
        }

        // Proteção contra flood/loop de dispositivo (evita saturação do MySQL)
        if (!permitirRequisicao(id)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("erro", "Limite de taxa excedido para este sensor. Aguarde antes de reenviar."));
        }

        return processarPayloadLeitura(s, body);
    }

    private boolean permitirRequisicao(Long sensorId) {
        long agoraSeg = System.currentTimeMillis() / 1000L;
        long[] janela = rateLimitPorSensor.computeIfAbsent(sensorId, k -> new long[]{agoraSeg, 0L});
        synchronized (janela) {
            if (janela[0] != agoraSeg) {
                janela[0] = agoraSeg;
                janela[1] = 0L;
            }
            return ++janela[1] <= MAX_REQS_POR_SEGUNDO;
        }
    }

    private ResponseEntity<?> processarPayloadLeitura(Sensor s, Map<String, Object> body) {
        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Payload de leitura não fornecido."));
        }

        Integer valorLdr = parseInteger(body.get("valorLdr"));
        Boolean laserDetectado = parseBooleanEstrito(body.get("laserDetectado"), "laserDetectado");
        Boolean pulsoDetectado = parseBooleanEstrito(
                body.containsKey("pulsoDetectado") ? body.get("pulsoDetectado") : body.get("movimentoDetectado"),
                "pulsoDetectado");
        Double valorLegado = parseDouble(body.get("valor"));

        // Campos nativos do módulo MPU-6050 (acelerômetro 3 eixos em g + giroscópio 3 eixos em °/s)
        Double ax = firstDouble(body, "ax", "aceleracaoX");
        Double ay = firstDouble(body, "ay", "aceleracaoY");
        Double az = firstDouble(body, "az", "aceleracaoZ");
        Double gx = firstDouble(body, "gx", "giroscopioX");
        Double gy = firstDouble(body, "gy", "giroscopioY");
        Double gz = firstDouble(body, "gz", "giroscopioZ");
        Double vibracaoRmsG  = firstDouble(body, "vibracaoRmsG", "vibracaoRms");
        Double vibracaoPicoG = firstDouble(body, "vibracaoPicoG", "vibracaoPico");
        Double gyroPicoDps   = firstDouble(body, "gyroPicoDps", "velocidadeAngular");
        Boolean sensorOk     = parseBooleanEstrito(
                body.containsKey("sensorOk") ? body.get("sensorOk") : body.get("mpuConectado"),
                "sensorOk");

        // Identificador sequencial monotônico opcional (idempotência contra retries)
        Long seq = null;
        if (body.containsKey("seq") || body.containsKey("sequencia")) {
            Object rawSeq = body.containsKey("seq") ? body.get("seq") : body.get("sequencia");
            if (rawSeq != null) {
                seq = parseLong(rawSeq);
                if (seq == null || seq <= 0) {
                    return ResponseEntity.badRequest().body(Map.of(
                            "erro", "Campo 'seq' inválido. Informe um inteiro positivo (> 0)."));
                }
            }
        }

        // Campos nativos do módulo HW-201 (Sensor de Obstáculo Infravermelho IR)
        Boolean objetoDetectado = parseBooleanEstrito(
                body.containsKey("objetoDetectado") ? body.get("objetoDetectado") : body.get("obstaculoDetectado"),
                "objetoDetectado");
        Integer pulsosNaJanela = parseInteger(body.get("pulsosNaJanela"));
        if (pulsosNaJanela != null && (pulsosNaJanela < 0 || pulsosNaJanela > MAX_PULSOS_POR_JANELA)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "erro", "Campo 'pulsosNaJanela' fora da faixa permitida (0 a " + MAX_PULSOS_POR_JANELA + ")."));
        }
        if (pulsosNaJanela != null && pulsosNaJanela > 0) {
            pulsoDetectado = Boolean.TRUE;
        }

        com.cba.sdae.model.Mpu6050Telemetria mpu = new com.cba.sdae.model.Mpu6050Telemetria(
                ax, ay, az, gx, gy, gz, vibracaoRmsG, vibracaoPicoG, gyroPicoDps, sensorOk);

        // Validação mínima: precisa ter ao menos telemetria MPU-6050, HW-201, valorLdr, pulsoDetectado ou valor
        if (valorLdr == null && valorLegado == null && pulsoDetectado == null && objetoDetectado == null && !mpu.temDados()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "erro", "Informe telemetria MPU-6050, HW-201 ('objetoDetectado'/'pulsoDetectado'), 'valorLdr' ou 'valor'."));
        }

        Map<String, Object> resultado = sensorService.processarTelemetria(
                s.getId(), valorLdr, laserDetectado, pulsoDetectado, null, valorLegado,
                mpu.temDados() ? mpu : null, objetoDetectado, pulsosNaJanela, seq);

        Map<String, Object> resposta = new java.util.LinkedHashMap<>(resultado);
        int stopTimeout = (s.getEsteira() != null && s.getEsteira().getStopTimeoutSeconds() != null)
                ? s.getEsteira().getStopTimeoutSeconds() : 15;
        resposta.put("stopTimeoutSeconds", stopTimeout);
        return ResponseEntity.ok(resposta);
    }

    private Long parseLong(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number n) return n.longValue();
        try { return Long.parseLong(raw.toString().trim()); } catch (NumberFormatException ignored) { return null; }
    }

    private Integer parseInteger(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number n) return n.intValue();
        try { return Integer.parseInt(raw.toString().trim()); } catch (NumberFormatException ignored) { return null; }
    }

    private Double parseDouble(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(raw.toString().trim()); } catch (NumberFormatException ignored) { return null; }
    }

    private Boolean parseBooleanEstrito(Object raw, String campo) {
        if (raw == null) return null;
        if (raw instanceof Boolean b) return b;
        String texto = raw.toString().trim().toLowerCase();
        if ("true".equals(texto))  return Boolean.TRUE;
        if ("false".equals(texto)) return Boolean.FALSE;
        throw new IllegalArgumentException("Campo booleano inválido: '" + campo + "'. Informe true ou false.");
    }

    private Double firstDouble(Map<String, Object> body, String... keys) {
        for (String key : keys) {
            if (body.containsKey(key) && body.get(key) != null) {
                Double v = parseDouble(body.get(key));
                if (v != null) return v;
            }
        }
        return null;
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ENGENHEIRO', 'ADMINISTRADOR')")
    public ResponseEntity<Void> deletar(@PathVariable Long id) {
        if (sensorService.buscarPorId(id).isEmpty()) return ResponseEntity.notFound().build();
        sensorService.deletar(id);
        return ResponseEntity.noContent().build();
    }
}