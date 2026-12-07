/* =========================================================================
   SDAE — Firmware para Sensor de Obstáculo Infravermelho HW-201
   Compatível com: ESP32 (Wi-Fi + USB Serial) e Arduino Uno/Nano (USB Serial)
   =========================================================================
   Objetivo do Hardware:
     Módulo HW-201 (Emissor + Receptor IR com comparador LM393).
     Detecta a passagem de peças ou marcas na esteira transportadora.
     
     Quando um objeto passa na frente do sensor:
       - O LED indicador verde do módulo ACENDE.
       - A saída OUT vai para nível lógico LOW (0V).
     Quando o caminho está desobstruído:
       - O LED indicador verde do módulo APAGA.
       - A saída OUT fica em nível lógico HIGH.

   Estados da Esteira (SDAE):
     - ESTEIRA EM FUNCIONAMENTO (RUNNING): Peças/pulsos passando periodicamente.
     - ESTEIRA PARADA (STOPPED): Sem pulsos pelo tempo configurado (ex: 15s).

   Ligações Físicas:
     No ESP32:
       VCC -----> 3V3 (⚠️ NÃO ligue no 5V para proteger as portas do ESP32)
       GND -----> GND
       OUT -----> GPIO 18 (ou 19, 23)

     No Arduino Uno / Nano:
       VCC -----> 5V ou 3.3V
       GND -----> GND
       OUT -----> Pino D2 (Digital 2)

   Ajuste do Trimpot (Potenciômetro azul no módulo):
     Gire com uma chave de fenda pequena até o LED verde acender quando o
     objeto estiver a ~5 a 15 cm e apagar quando não houver nada na frente.
   ========================================================================= */

#if defined(ESP32)
  #include <WiFi.h>
  #include <HTTPClient.h>
  #define PLACA_NOME "ESP32"
  #define TEM_WIFI 1
  const int PINO_HW201  = 18;
  const int PINO_BUZZER = 19;
#elif defined(ESP8266)
  #include <ESP8266WiFi.h>
  #include <ESP8266HTTPClient.h>
  #define PLACA_NOME "ESP8266"
  #define TEM_WIFI 1
  const int PINO_HW201  = 4;
  const int PINO_BUZZER = 5;
#else
  // Arduino Uno, Nano, Mega, Leonardo
  #define PLACA_NOME "Arduino (USB Serial)"
  #define TEM_WIFI 0
  const int PINO_HW201  = 2;
  const int PINO_BUZZER = 8;
#endif

// ── 1. CONFIGURAÇÃO DA REDE WI-FI (Apenas ESP32/ESP8266) ────────────────
const char* WIFI_SSID     = "NOME_DA_SUA_REDE";
const char* WIFI_PASSWORD = "SENHA_DA_SUA_REDE";

// ── 2. CONFIGURAÇÃO DO SERVIDOR (Spring Boot) ───────────────────────────
const char* SERVER_HOST = "10.86.198.62";
const int   SERVER_PORT = 8080;

// ── 3. IDENTIFICAÇÃO DO SENSOR ──────────────────────────────────────────
const long  SENSOR_ID = 8;
const char* API_KEY   = "c90fd7a9-9a5c-4e78-a8a7-b6b9889443c1";

// ── 4. PARÂMETROS DO HW-201 ─────────────────────────────────────────────
// No HW-201 com LM393:
// LOW  (0) = Objeto detectado (LED verde aceso)
// HIGH (1) = Desobstruído
const int ESTADO_DETECCAO = LOW;

// Intervalo mínimo entre detecções (filtro contra trepidações da esteira)
const unsigned long DEBOUNCE_MS = 150; // 150ms (evita contagem dupla na mesma peça)

// ── 5. TEMPOS E AMOSTRAGEM ──────────────────────────────────────────────
const unsigned long INTERVALO_LEITURA_MS = 2;    // Lê o pino a cada 2ms (500Hz)
const unsigned long INTERVALO_ENVIO_MS   = 1000; // Envia telemetria de heartbeat a cada 1s
const unsigned long ENVIO_MIN_MS         = 80;   // Envio imediato ao detectar/liberar peça (mín. 80ms)
unsigned long stopTimeoutMs              = 15000; // Padrão 15s sem pulsos = Esteira Parada (atualizado pelo sistema)

// ── VARIÁVEIS DE ESTADO ─────────────────────────────────────────────────
unsigned long ultimoTempoLeitura = 0;
unsigned long ultimoTempoEnvio   = 0;
unsigned long tempoUltimoPulso   = 0;
unsigned long tempoUltimaTrans   = 0;

int estadoAnteriorPino = HIGH;
bool objetoPresenteAgora = false;
bool pulsoDetectadoNestaJanela = false;
bool estadoMudouNestaJanela = false;
unsigned int pulsosNaJanela = 0;
unsigned long totalPulsos = 0;

// ── CONEXÃO WI-FI ───────────────────────────────────────────────────────
void conectarWifi() {
#if TEM_WIFI
    if (WiFi.status() == WL_CONNECTED) return;

    Serial.print("[WiFi] Conectando a ");
    Serial.print(WIFI_SSID);

    WiFi.disconnect();
    WiFi.mode(WIFI_STA);
    WiFi.begin(WIFI_SSID, WIFI_PASSWORD);

    int tentativas = 0;
    while (WiFi.status() != WL_CONNECTED && tentativas < 20) {
        delay(300);
        Serial.print(".");
        tentativas++;
    }
    Serial.println();

    if (WiFi.status() == WL_CONNECTED) {
        Serial.print("[WiFi] Conectado! IP da placa: ");
        Serial.println(WiFi.localIP());
    } else {
        Serial.println("[WiFi] Falha na conexao. Tentando novamente na proxima janela...");
    }
#endif
}

// ── LEITURA DO HW-201 E DETECÇÃO DE PEÇAS ──────────────────────────────
void verificarSensor() {
    int leituraAtual = digitalRead(PINO_HW201);
    objetoPresenteAgora = (leituraAtual == ESTADO_DETECCAO);

    unsigned long agora = millis();

    // Detecta transição de SEM OBJETO (HIGH) <-> COM OBJETO (LOW)
    if (leituraAtual != estadoAnteriorPino) {
        if ((agora - tempoUltimaTrans) >= DEBOUNCE_MS) {
            tempoUltimaTrans = agora;
            estadoAnteriorPino = leituraAtual;
            estadoMudouNestaJanela = true;

            if (objetoPresenteAgora) {
                // Peça acabou de entrar na frente do sensor!
                pulsoDetectadoNestaJanela = true;
                pulsosNaJanela++;
                totalPulsos++;
                tempoUltimoPulso = agora;

                Serial.print(">>> [PECA DETECTADA] Total: ");
                Serial.println(totalPulsos);
            }
        }
    }
}

// ── SINCRONIZAÇÃO DE ESTADO COM O BACKEND (Ponte USB) ──────────────────
bool sincronizadoComSistema = false;
bool modoManutencao         = false;
bool backendEmParada        = false;

// ── ENVIO DE TELEMETRIA AO SERVIDOR SPRING BOOT ────────────────────────
void enviarTelemetria() {
    unsigned long agora = millis();
    unsigned long tempoSemPulsos = (tempoUltimoPulso > 0) ? (agora - tempoUltimoPulso) : agora;
    bool esteiraParadaLocal = (tempoSemPulsos >= stopTimeoutMs);
    bool esteiraParada = sincronizadoComSistema ? backendEmParada : esteiraParadaLocal;

    // Relatório amigável no Monitor Serial
    Serial.println("----------------------------------------------");
    Serial.print("Status: ");
    if (modoManutencao) {
        Serial.print("[MANUTENCAO]");
    } else {
        Serial.print(esteiraParada ? "[PARADA]" : "[EM FUNCIONAMENTO]");
    }
    Serial.print(" | Objeto presente: ");
    Serial.print(objetoPresenteAgora ? "SIM" : "NAO");
    Serial.print(" | Pulsos janela: ");
    Serial.print(pulsosNaJanela);
    Serial.print(" | Total pecas: ");
    Serial.println(totalPulsos);

    // Alerta sonoro no buzzer: silenciado em MANUTENCAO; sincronizado com o backend quando conectado
    if (!modoManutencao && esteiraParada) {
        tone(PINO_BUZZER, 2000, 200); // Bipe de 200ms a cada envio
    } else {
        noTone(PINO_BUZZER);
    }

    // Monta payload nativo HW-201 + compatível com o backend SDAE
    // pulsoDetectado: se houve peças passando nesta janela
    // pulsosNaJanela: quantidade exata de peças detectadas nesta janela
    // objetoDetectado: true se há peça/obstáculo na frente do sensor IR neste instante
    // laserDetectado: true se o caminho está livre (compatibilidade com sensores ópticos)
    String payload = "{";
    payload += "\"pulsoDetectado\":";
    payload += (pulsoDetectadoNestaJanela ? "true," : "false,");
    payload += "\"pulsosNaJanela\":";
    payload += String(pulsosNaJanela) + ",";
    payload += "\"objetoDetectado\":";
    payload += (objetoPresenteAgora ? "true," : "false,");
    payload += "\"laserDetectado\":";
    payload += (objetoPresenteAgora ? "false," : "true,");
    payload += "\"valorLdr\":";
    payload += String(objetoPresenteAgora ? 100 : 900);
    payload += "}";

    // Linha especial para leitura via cabo USB (sdae_usb_bridge.py)
    Serial.print("SDAE_JSON:");
    Serial.println(payload);

#if TEM_WIFI
    // Se a placa tiver Wi-Fi (ESP32), envia direto via HTTP POST
    if (WiFi.status() != WL_CONNECTED) {
        conectarWifi();
        if (WiFi.status() != WL_CONNECTED) {
            Serial.println("[HTTP] Wi-Fi desconectado. Telemetria pendente.");
            pulsoDetectadoNestaJanela = false;
            pulsosNaJanela = 0;
            return;
        }
    }

    HTTPClient http;
    String url = String("http://") + SERVER_HOST + ":" + SERVER_PORT
                 + "/api/sensores/" + String(SENSOR_ID) + "/leitura";

    http.begin(url);
    http.setTimeout(2500);
    http.addHeader("Content-Type", "application/json");
    http.addHeader("X-API-Key", API_KEY);

    int httpCode = http.POST(payload);

    if (httpCode > 0) {
        Serial.print("[HTTP] Enviado com sucesso (Codigo ");
        Serial.print(httpCode);
        Serial.println(")");
    } else {
        Serial.print("[HTTP] Erro ao enviar: ");
        Serial.println(http.errorToString(httpCode).c_str());
    }

    http.end();
#endif

    // Reseta janela para a próxima rodada
    pulsoDetectadoNestaJanela = false;
    estadoMudouNestaJanela = false;
    pulsosNaJanela = 0;
}

// ── SETUP ───────────────────────────────────────────────────────────────
void setup() {
    Serial.begin(115200);
    delay(1000);

    Serial.println("\n==============================================");
    Serial.println("  SDAE — Monitoramento de Esteira");
    Serial.print("  Placa: "); Serial.println(PLACA_NOME);
    Serial.println("  Sensor de Obstaculo IR: HW-201");
    Serial.println("==============================================");
    Serial.print("Pino HW-201: "); Serial.println(PINO_HW201);
    Serial.print("Sensor ID: "); Serial.println(SENSOR_ID);
#if TEM_WIFI
    Serial.print("Servidor: http://"); Serial.print(SERVER_HOST); Serial.print(":"); Serial.println(SERVER_PORT);
#else
    Serial.println("Modo: Cabo USB Serial (use a ponte Python ou Wi-Fi)");
#endif
    Serial.println("==============================================\n");

    // Configura pino do HW-201 como entrada com resistor de pull-up interno
    pinMode(PINO_HW201, INPUT_PULLUP);
    pinMode(PINO_BUZZER, OUTPUT);
    digitalWrite(PINO_BUZZER, LOW);

    estadoAnteriorPino = digitalRead(PINO_HW201);
    objetoPresenteAgora = (estadoAnteriorPino == ESTADO_DETECCAO);

#if TEM_WIFI
    conectarWifi();
#endif
}

// ── COMANDOS RECEBIDOS PELA SERIAL (SINCRONIZAÇÃO COM O SISTEMA) ────────
char bufferCmdSerial[40];
byte indiceCmdSerial = 0;

void verificarComandosSerial() {
    while (Serial.available() > 0) {
        char c = (char)Serial.read();
        if (c == '\n' || c == '\r') {
            if (indiceCmdSerial > 0) {
                bufferCmdSerial[indiceCmdSerial] = '\0';
                if (strncmp(bufferCmdSerial, "SDAE_TIMEOUT:", 13) == 0) {
                    long segs = atol(bufferCmdSerial + 13);
                    if (segs >= 1 && segs <= 3600) {
                        stopTimeoutMs = (unsigned long)segs * 1000UL;
                        Serial.print("[CONFIG] Tempo de parada atualizado para ");
                        Serial.print(segs);
                        Serial.println("s");
                    }
                } else if (strncmp(bufferCmdSerial, "SDAE_ESTADO:", 12) == 0) {
                    const char* estado = bufferCmdSerial + 12;
                    sincronizadoComSistema = true;
                    if (strcmp(estado, "MAINTENANCE") == 0) {
                        modoManutencao = true;
                        backendEmParada = false;
                        noTone(PINO_BUZZER);
                    } else if (strcmp(estado, "STOPPED") == 0 || strcmp(estado, "ERROR") == 0) {
                        modoManutencao = false;
                        backendEmParada = true;
                    } else {
                        modoManutencao = false;
                        backendEmParada = false;
                        noTone(PINO_BUZZER);
                    }
                    Serial.print("[SISTEMA] Estado sincronizado: ");
                    Serial.println(estado);
                }
                indiceCmdSerial = 0;
            }
        } else if (indiceCmdSerial < sizeof(bufferCmdSerial) - 1) {
            bufferCmdSerial[indiceCmdSerial++] = c;
        }
    }
}

// ── LOOP PRINCIPAL ──────────────────────────────────────────────────────
void loop() {
    verificarComandosSerial();
    unsigned long agora = millis();

    // 1. Amostragem rápida do pino do sensor (500 vezes por segundo)
    if (agora - ultimoTempoLeitura >= INTERVALO_LEITURA_MS) {
        ultimoTempoLeitura = agora;
        verificarSensor();
    }

    // 2. Envio de telemetria: a cada 1s, ou imediatamente quando há detecção/liberação de peça
    unsigned long desdeUltimoEnvio = agora - ultimoTempoEnvio;
    if (desdeUltimoEnvio >= INTERVALO_ENVIO_MS ||
        ((pulsoDetectadoNestaJanela || estadoMudouNestaJanela) && desdeUltimoEnvio >= ENVIO_MIN_MS)) {
        ultimoTempoEnvio = agora;
        enviarTelemetria();
    }
}
