/* =========================================================================
   SDAE — Firmware para Sensor de Obstáculo Infravermelho HW-201
   Compatível com: Arduino Uno/Nano (USB Serial) e ESP32 (USB Serial ou Wi-Fi)
   =========================================================================
   Objetivo do Hardware:
     Módulo HW-201 (Emissor + Receptor IR com comparador LM393).
     Detecta a passagem de peças ou obstruções na esteira transportadora.

     Quando um objeto passa na frente do sensor:
       - O LED indicador verde do módulo ACENDE.
       - A saída OUT vai para nível lógico LOW (0V).
     Quando o caminho está desobstruído:
       - O LED indicador verde do módulo APAGA.
       - A saída OUT fica em nível lógico HIGH.

   Segurança Elétrica e Ligações Físicas:
     No Arduino Uno / Nano (USB Serial — padrão recomendado para demonstração):
       HW-201:
         VCC -----> 5V (adicione capacitores de desacoplamento 100uF + 100nF em VCC-GND)
         GND -----> GND
         OUT -----> Pino D2 (Digital 2)
       Buzzer (Alarme Sonoro):
         ⚠️ NÃO ligue buzzer magnético diretamente ao pino digital!
         Use um transistor NPN (BC547/2N2222) com resistor de base 1 kΩ no Pino D8
         e diodo de roda livre 1N4148 em antiparalelo na bobina (ou resistor série
         de 150–220 Ω se for buzzer piezoelétrico puramente passivo).

     No ESP32:
       HW-201:
         VCC -----> 3V3 (ou 5V com divisor resistivo 10 kΩ / 20 kΩ no pino OUT;
                    ⚠️ NUNCA injete 5V diretamente no GPIO 18!)
         GND -----> GND
         OUT -----> GPIO 18
       Buzzer:
         GPIO 19 -> Driver com transistor NPN (BC547) + 1 kΩ + diodo 1N4148.

     Proteção Óptica (Bancada / Ambiente Iluminado):
       Instale um pequeno tubo/carenagem preta fosca ao redor do emissor e
       receptor IR do HW-201 para evitar saturação por refletores ou luz solar.
       Ajuste o trimpot azul para detectar objetos a ~5–15 cm sem falso disparo.
   ========================================================================= */

// ── MODO DE TRANSPORTE EXCLUSIVO (evita contagem duplicada USB + Wi-Fi) ─
// 0 = Cabo USB Serial via sdae_usb_bridge.py (Padrão: Arduino Uno/Nano)
// 1 = Envio direto via Wi-Fi HTTP POST (Somente ESP32; requer arquivo secrets.h)
#define MODO_TRANSPORTE_WIFI 0

// ── TIPO DE BUZZER NA BANCADA (Pino D8 no Arduino Uno) ──────────────────
// 1 = Buzzer PASSIVO (usa tone() em 2 kHz)
// 0 = Buzzer ATIVO 5V (usa pulso digital HIGH/LOW não-bloqueante de 180 ms)
#define BUZZER_PASSIVO 1

#if defined(ESP32)
  #include <esp_task_wdt.h>
  #define PLACA_NOME "ESP32"
  #define SDAE_IRAM_ATTR IRAM_ATTR
  const uint8_t PINO_HW201  = 18;
  const uint8_t PINO_BUZZER = 19;
  #if MODO_TRANSPORTE_WIFI
    #include <WiFi.h>
    #include <HTTPClient.h>
    // Copie secrets.example.h para secrets.h e preencha suas credenciais locais
    #include "secrets.h"
  #endif
#elif defined(ESP8266)
  #define PLACA_NOME "ESP8266"
  #define SDAE_IRAM_ATTR IRAM_ATTR
  const uint8_t PINO_HW201  = 4;
  const uint8_t PINO_BUZZER = 5;
  #if MODO_TRANSPORTE_WIFI
    #include <ESP8266WiFi.h>
    #include <ESP8266HTTPClient.h>
    #include "secrets.h"
  #endif
#else
  // Arduino Uno / Nano (ATmega328P — alvo principal do SDAE; D2 = INT0)
  #include <avr/wdt.h>
  #define PLACA_NOME "Arduino Uno (USB Serial)"
  #define SDAE_IRAM_ATTR
  const uint8_t PINO_HW201  = 2;
  const uint8_t PINO_BUZZER = 8;
#endif

// ── 1. PARÂMETROS DO SENSOR HW-201 E FILTRAGEM ANTI-RUÍDO ───────────────
// No HW-201 com LM393: LOW (0) = Objeto detectado | HIGH (1) = Livre
const uint8_t ESTADO_DETECCAO = LOW;

// Interrupção de hardware (FALLING) no Pino D2 + debounce temporal não-bloqueante via millis()
// Captura peças rápidas sem delay() bloqueante nem perda durante transmissões seriais/HTTP
const unsigned long DEBOUNCE_PULSO_MS       = 40;
// Amostragem secundária (100 Hz / 30 ms estáveis) só para detectar obstrução IR contínua
const unsigned long INTERVALO_PRESENCA_MS   = 10;
const uint8_t AMOSTRAS_PRESENCA_CONFIRMACAO = 3;

// ── 2. TEMPOS DE TELEMETRIA E SINCRONIZAÇÃO ─────────────────────────────
const unsigned long INTERVALO_ENVIO_MS   = 1000;  // Heartbeat a cada 1s
const unsigned long ENVIO_MIN_MS         = 100;   // Envio rápido após passagem/mudança
const unsigned long SYNC_HOST_TIMEOUT_MS = 10000; // 10s sem retorno da ponte -> fallback autônomo
const unsigned long DURACAO_BIPE_MS      = 180;   // Duração de cada bipe de parada
unsigned long stopTimeoutMs              = 15000; // Padrão 15s (atualizado via SDAE_TIMEOUT)

// ── 3. VARIÁVEIS DE ESTADO (ZERO ALOCAÇÃO DINÂMICA NA SRAM) ─────────────
volatile uint16_t pulsosIsrPendentes    = 0;
volatile unsigned long ultimaBordaIsrMs = 0;
volatile bool primeiraBordaIsr          = true;

unsigned long ultimoTempoLeitura = 0;
unsigned long ultimoTempoEnvio   = 0;
unsigned long tempoUltimoPulso   = 0;
unsigned long ultimoSyncHostMs   = 0;
unsigned long fimBipeBuzzerMs    = 0;
bool buzzerAtivoLigado           = false;

bool recebeuPrimeiroPulso   = false;
uint8_t estadoEstavelPino   = HIGH;
uint8_t ultimoBrutoPino     = HIGH;
uint8_t contadorEstavel     = 0;

bool objetoPresenteAgora    = false;
bool estadoMudouNestaJanela = false;
uint16_t pulsosPendentes    = 0;     // Preservado até confirmação de envio (zero perda)
unsigned long totalPulsos   = 0;
unsigned long seqEnvio      = 1;     // ID monotônico do pacote (idempotência no back-end)

// Sincronização com o back-end via Ponte USB
bool sincronizadoComSistema = false;
bool modoManutencao         = false;
bool backendEmParada        = false;

// Buffers estáticos (evitam fragmentação de heap em Arduino Uno com 2 KB SRAM)
char payloadBuf[176];
char bufferCmdSerial[48];
uint8_t indiceCmdSerial = 0;

// ── 4. WATCHDOG TIMER (AUTORRECUPERAÇÃO CONTRA TRAVAMENTOS) ─────────────
void inicializarWatchdog() {
#if defined(ESP32)
  #if defined(ESP_ARDUINO_VERSION_MAJOR) && ESP_ARDUINO_VERSION_MAJOR >= 3
    esp_task_wdt_config_t wdtCfg = {
        .timeout_ms = 5000,
        .idle_core_mask = 0,
        .trigger_panic = true
    };
    esp_task_wdt_reconfigure(&wdtCfg);
    esp_task_wdt_add(NULL);
  #else
    esp_task_wdt_init(5, true);
    esp_task_wdt_add(NULL);
  #endif
#elif defined(ESP8266)
    ESP.wdtEnable(5000);
#else
    wdt_enable(WDTO_4S);
#endif
}

inline void alimentarWatchdog() {
#if defined(ESP32)
    esp_task_wdt_reset();
#elif defined(ESP8266)
    ESP.wdtFeed();
#else
    wdt_reset();
#endif
}

// ── 5. RECONEXÃO WI-FI NÃO-BLOQUEANTE (SOMENTE SE MODO_TRANSPORTE_WIFI=1)
#if (defined(ESP32) || defined(ESP8266)) && MODO_TRANSPORTE_WIFI
unsigned long ultimaTentativaWifiMs = 0;
const unsigned long RETRY_WIFI_MS   = 5000;

void manterWifiNaoBloqueante(unsigned long agora) {
    if (WiFi.status() == WL_CONNECTED) return;
    if (ultimaTentativaWifiMs == 0 || (agora - ultimaTentativaWifiMs) >= RETRY_WIFI_MS) {
        ultimaTentativaWifiMs = agora;
        WiFi.mode(WIFI_STA);
        WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
        Serial.println(F("[WiFi] Tentando conectar em segundo plano..."));
    }
}
#endif

// ── 6. INTERRUPÇÃO POR BORDA (FALLING) + DEBOUNCE TEMPORAL + PRESENÇA ──
void SDAE_IRAM_ATTR isrPulsoHw201() {
    unsigned long agora = millis();
    if (primeiraBordaIsr || (agora - ultimaBordaIsrMs) >= DEBOUNCE_PULSO_MS) {
        primeiraBordaIsr = false;
        ultimaBordaIsrMs = agora;
        if (pulsosIsrPendentes < 65000) {
            pulsosIsrPendentes++;
        }
    }
}

void coletarPulsosIsr(unsigned long agora) {
    noInterrupts();
    uint16_t novos = pulsosIsrPendentes;
    pulsosIsrPendentes = 0;
    interrupts();

    if (novos > 0) {
        recebeuPrimeiroPulso = true;
        tempoUltimoPulso     = agora;
        uint32_t soma        = (uint32_t)pulsosPendentes + novos;
        pulsosPendentes      = (soma > 65000UL) ? 65000 : (uint16_t)soma;
        totalPulsos         += novos;

        Serial.print(F(">>> [PECA DETECTADA] +"));
        Serial.print(novos);
        Serial.print(F(" | Total: "));
        Serial.println(totalPulsos);
    }
}

void verificarPresencaObjeto(unsigned long agora) {
    (void)agora;
    uint8_t leituraBruta = (uint8_t)digitalRead(PINO_HW201);

    if (leituraBruta == ultimoBrutoPino) {
        if (contadorEstavel < AMOSTRAS_PRESENCA_CONFIRMACAO) {
            contadorEstavel++;
        }
    } else {
        ultimoBrutoPino = leituraBruta;
        contadorEstavel = 1;
    }

    // Atualiza estado contínuo de obstrução/caminho livre sem bloquear pulsos da ISR
    if (contadorEstavel >= AMOSTRAS_PRESENCA_CONFIRMACAO && leituraBruta != estadoEstavelPino) {
        estadoEstavelPino      = leituraBruta;
        objetoPresenteAgora    = (estadoEstavelPino == ESTADO_DETECCAO);
        estadoMudouNestaJanela = true;
    }
}

// ── 7. CONTROLE DO BUZZER (PASSIVO OU ATIVO, 100% NÃO-BLOQUEANTE) ───────
void desligarBuzzer() {
#if BUZZER_PASSIVO
    noTone(PINO_BUZZER);
#endif
    digitalWrite(PINO_BUZZER, LOW);
    buzzerAtivoLigado = false;
}

void dispararBipeBuzzer(unsigned long agora) {
#if BUZZER_PASSIVO
    tone(PINO_BUZZER, 2000, DURACAO_BIPE_MS);
#else
    digitalWrite(PINO_BUZZER, HIGH);
    buzzerAtivoLigado = true;
    fimBipeBuzzerMs   = agora + DURACAO_BIPE_MS;
#endif
}

void atualizarBuzzer(bool esteiraParada, unsigned long agora) {
    if (!modoManutencao && esteiraParada) {
        dispararBipeBuzzer(agora);
    } else {
        desligarBuzzer();
    }
}

void manterBuzzerNaoBloqueante(unsigned long agora) {
#if !BUZZER_PASSIVO
    if (buzzerAtivoLigado && (long)(agora - fimBipeBuzzerMs) >= 0) {
        digitalWrite(PINO_BUZZER, LOW);
        buzzerAtivoLigado = false;
    }
#else
    (void)agora;
#endif
}

// ── 8. ENVIO DE TELEMETRIA (USB SERIAL OU WI-FI EXCLUSIVO) ──────────────
void enviarTelemetria(unsigned long agora) {
    // Se a ponte USB desconectar por >10s, retoma controle autônomo local do buzzer
    if (sincronizadoComSistema && (agora - ultimoSyncHostMs) > SYNC_HOST_TIMEOUT_MS) {
        sincronizadoComSistema = false;
        Serial.println(F("[SISTEMA] Timeout de sincronizacao USB — fallback local ativo."));
    }

    unsigned long tempoSemPulsos = recebeuPrimeiroPulso ? (agora - tempoUltimoPulso) : agora;
    bool esteiraParadaLocal = (tempoSemPulsos >= stopTimeoutMs);
    bool esteiraParada = sincronizadoComSistema ? backendEmParada : esteiraParadaLocal;

    atualizarBuzzer(esteiraParada, agora);

    bool houvePulso = (pulsosPendentes > 0);
    snprintf(
        payloadBuf, sizeof(payloadBuf),
        "{\"seq\":%lu,\"pulsoDetectado\":%s,\"pulsosNaJanela\":%u,\"objetoDetectado\":%s,\"laserDetectado\":%s,\"valorLdr\":%d}",
        seqEnvio,
        houvePulso ? "true" : "false",
        pulsosPendentes,
        objetoPresenteAgora ? "true" : "false",
        objetoPresenteAgora ? "false" : "true",
        objetoPresenteAgora ? 100 : 900
    );

#if (defined(ESP32) || defined(ESP8266)) && MODO_TRANSPORTE_WIFI
    // Modo Wi-Fi exclusivo (não emite SDAE_JSON para evitar contagem duplicada com a ponte USB)
    if (WiFi.status() != WL_CONNECTED) {
        Serial.println(F("[HTTP] Wi-Fi desconectado — pulsos preservados para reenvio."));
        return;
    }

    HTTPClient http;
    char urlBuf[128];
    snprintf(urlBuf, sizeof(urlBuf), "http://%s:%d/api/sensores/%ld/leitura",
             SERVER_HOST, SERVER_PORT, SENSOR_ID);

  #if defined(ESP8266)
    WiFiClient wifiClient;
    http.begin(wifiClient, urlBuf);
  #else
    http.begin(urlBuf);
  #endif
    http.setTimeout(1500);
    http.addHeader("Content-Type", "application/json");
    http.addHeader("X-API-Key", API_KEY);

    int httpCode = http.POST((uint8_t*)payloadBuf, strlen(payloadBuf));
    http.end();

    if (httpCode >= 200 && httpCode < 300) {
        // Só zera os pulsos acumulados e avança seq quando o servidor confirma recebimento (HTTP 2xx)
        pulsosPendentes        = 0;
        estadoMudouNestaJanela = false;
        if (++seqEnvio == 0) seqEnvio = 1;
    } else {
        Serial.print(F("[HTTP] Falha (codigo "));
        Serial.print(httpCode);
        Serial.println(F(") — pulsos e seq mantidos para proxima tentativa."));
    }
#else
    // Modo Ponte USB Serial (sdae_usb_bridge.py)
    Serial.print(F("SDAE_JSON:"));
    Serial.println(payloadBuf);

    pulsosPendentes        = 0;
    estadoMudouNestaJanela = false;
    if (++seqEnvio == 0) seqEnvio = 1;
#endif
}

// ── 9. COMANDOS RECEBIDOS PELA SERIAL (SINCRONIZAÇÃO COM O BACK-END) ────
void verificarComandosSerial(unsigned long agora) {
    while (Serial.available() > 0) {
        char c = (char)Serial.read();
        if (c == '\n' || c == '\r') {
            if (indiceCmdSerial > 0) {
                bufferCmdSerial[indiceCmdSerial] = '\0';
                if (strncmp(bufferCmdSerial, "SDAE_TIMEOUT:", 13) == 0) {
                    long segs = atol(bufferCmdSerial + 13);
                    if (segs >= 3 && segs <= 3600) {
                        stopTimeoutMs    = (unsigned long)segs * 1000UL;
                        ultimoSyncHostMs = agora;
                        Serial.print(F("[CONFIG] Timeout de parada: "));
                        Serial.print(segs);
                        Serial.println(F("s"));
                    }
                } else if (strncmp(bufferCmdSerial, "SDAE_ESTADO:", 12) == 0) {
                    const char* estado     = bufferCmdSerial + 12;
                    sincronizadoComSistema = true;
                    ultimoSyncHostMs       = agora;
                    modoManutencao         = (strcmp(estado, "MAINTENANCE") == 0);
                    backendEmParada        = (strcmp(estado, "STOPPED") == 0 || strcmp(estado, "ERROR") == 0);
                    if (modoManutencao || !backendEmParada) {
                        desligarBuzzer();
                    }
                    Serial.print(F("[SISTEMA] Estado sincronizado: "));
                    Serial.println(estado);
                } else if (strcmp(bufferCmdSerial, "SDAE_PING") == 0) {
                    ultimoSyncHostMs = agora;
                }
                indiceCmdSerial = 0;
            }
        } else if (indiceCmdSerial < sizeof(bufferCmdSerial) - 1) {
            bufferCmdSerial[indiceCmdSerial++] = c;
        } else {
            // Descarta linha malformada/longa demais para evitar corrupção do próximo comando
            indiceCmdSerial = 0;
        }
    }
}

// ── 10. SETUP ───────────────────────────────────────────────────────────
void setup() {
#if !defined(ESP32) && !defined(ESP8266)
    // Boa prática no AVR/Arduino Uno: desativa WDT imediatamente após reset antes de inicializar
    wdt_disable();
#endif

    Serial.begin(115200);
    delay(300);

    pinMode(PINO_HW201, INPUT_PULLUP);
    pinMode(PINO_BUZZER, OUTPUT);
    digitalWrite(PINO_BUZZER, LOW);

    estadoEstavelPino   = (uint8_t)digitalRead(PINO_HW201);
    ultimoBrutoPino     = estadoEstavelPino;
    objetoPresenteAgora = (estadoEstavelPino == ESTADO_DETECCAO);

    attachInterrupt(digitalPinToInterrupt(PINO_HW201), isrPulsoHw201, FALLING);

    Serial.println(F("\n=============================================="));
    Serial.println(F("  SDAE — Monitoramento de Esteira (HW-201 IR)"));
    Serial.print(F("  Placa: ")); Serial.println(F(PLACA_NOME));
    Serial.print(F("  Pino HW-201: D")); Serial.println(PINO_HW201);
    Serial.print(F("  Pino Buzzer: D")); Serial.println(PINO_BUZZER);
#if BUZZER_PASSIVO
    Serial.println(F("  Buzzer: Passivo (tone 2kHz)"));
#else
    Serial.println(F("  Buzzer: Ativo 5V (pulso HIGH/LOW)"));
#endif
#if (defined(ESP32) || defined(ESP8266)) && MODO_TRANSPORTE_WIFI
    Serial.println(F("  Transporte: Wi-Fi HTTP Direto (sem ponte USB)"));
    manterWifiNaoBloqueante(millis());
#else
    Serial.println(F("  Transporte: Cabo USB Serial (sdae_usb_bridge.py)"));
#endif
    Serial.println(F("  Interrupcao HW-201: FALLING + debounce 40ms"));
    Serial.println(F("  Watchdog Hardware: ATIVO"));
    Serial.println(F("==============================================\n"));

    inicializarWatchdog();
}

// ── 11. LOOP PRINCIPAL (100% NÃO-BLOQUEANTE) ────────────────────────────
void loop() {
    alimentarWatchdog();

    unsigned long agora = millis();
    manterBuzzerNaoBloqueante(agora);
    verificarComandosSerial(agora);

#if (defined(ESP32) || defined(ESP8266)) && MODO_TRANSPORTE_WIFI
    manterWifiNaoBloqueante(agora);
#endif

    // 1. Coleta pulsos acumulados pela interrupção de hardware (FALLING)
    coletarPulsosIsr(agora);

    // 2. Amostragem secundária não-bloqueante para detectar obstrução IR contínua
    if ((agora - ultimoTempoLeitura) >= INTERVALO_PRESENCA_MS) {
        ultimoTempoLeitura = agora;
        verificarPresencaObjeto(agora);
    }

    // 3. Envio de telemetria: heartbeat 1s ou disparo imediato (>=100ms) em passagem/mudança
    unsigned long desdeUltimoEnvio = agora - ultimoTempoEnvio;
    if (desdeUltimoEnvio >= INTERVALO_ENVIO_MS ||
        ((pulsosPendentes > 0 || estadoMudouNestaJanela) && desdeUltimoEnvio >= ENVIO_MIN_MS)) {
        ultimoTempoEnvio = agora;
        enviarTelemetria(agora);
    }
}
