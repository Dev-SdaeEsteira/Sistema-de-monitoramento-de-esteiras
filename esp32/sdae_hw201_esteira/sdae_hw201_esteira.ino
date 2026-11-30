/* =========================================================================
   SDAE — Firmware ESP32 para Sensor de Obstáculo Infravermelho HW-201
   =========================================================================
   Objetivo do Hardware:
     Módulo HW-201 (Emissor + Receptor IR com comparador LM393).
     Detecta a passagem de peças ou marcas na esteira transportadora.
     
     Quando um objeto passa na frente do sensor:
       - O LED indicador verde do módulo ACENDE.
       - A saída OUT vai para nível lógico LOW (0V).
     Quando o caminho está desobstruído:
       - O LED indicador verde do módulo APAGA.
       - A saída OUT fica em nível lógico HIGH (3.3V).

   Estados da Esteira (SDAE):
     - ESTEIRA EM FUNCIONAMENTO (RUNNING): Peças/pulsos passando periodicamente.
     - ESTEIRA PARADA (STOPPED): Sem pulsos pelo tempo configurado (ex: 15s).

   Ligações Físicas (ESP32):
     HW-201           ESP32
     ----------------------------------------
     VCC       -----> 3V3 (3.3V) ⚠️ NÃO LIGUE NO 5V!
     GND       -----> GND
     OUT       -----> GPIO 18 (ou outro pino digital livre)

   Ajuste do Trimpot (Potenciômetro azul no módulo):
     Gire com uma chave de fenda pequena até o LED verde acender quando o
     objeto estiver a ~5 a 15 cm e apagar quando não houver nada na frente.
   ========================================================================= */

#include <WiFi.h>
#include <HTTPClient.h>

// ── 1. CONFIGURAÇÃO DA REDE WI-FI ───────────────────────────────────────
const char* WIFI_SSID     = "NOME_DA_SUA_REDE";
const char* WIFI_PASSWORD = "SENHA_DA_SUA_REDE";

// ── 2. CONFIGURAÇÃO DO SERVIDOR (Spring Boot) ───────────────────────────
// Use o IP da máquina onde o Spring Boot está rodando (ex: 192.168.0.105)
// No Windows, descubra o seu IP abrindo o CMD e digitando: ipconfig
const char* SERVER_HOST = "192.168.0.105";
const int   SERVER_PORT = 8080;

// ── 3. IDENTIFICAÇÃO DO SENSOR ──────────────────────────────────────────
// SENSOR_ID: ID exibido na tela de Sensores do sistema web
// API_KEY: Chave copiada na tela "Editar Sensor" do sistema web
const long  SENSOR_ID = 1;
const char* API_KEY   = "COLE_AQUI_A_CHAVE_DO_SENSOR";

// ── 4. PINO E PARÂMETROS DO HW-201 ──────────────────────────────────────
const int PINO_HW201 = 18; // Pino digital conectado ao OUT do sensor

// No HW-201 com LM393:
// LOW  (0) = Objeto detectado (LED verde aceso)
// HIGH (1) = Desobstruído
const int ESTADO_DETECCAO = LOW;

// Intervalo mínimo entre detecções (filtro contra ruídos e trepidações da esteira)
const unsigned long DEBOUNCE_MS = 120; // 120ms

// ── 5. TEMPOS E AMOSTRAGEM ──────────────────────────────────────────────
const unsigned long INTERVALO_LEITURA_MS = 10;   // Lê o pino a cada 10ms (100Hz)
const unsigned long INTERVALO_ENVIO_MS   = 2500; // Envia telemetria ao backend a cada 2.5s
const unsigned long STOP_TIMEOUT_MS     = 15000; // 15s sem pulsos = Esteira Parada

// ── VARIÁVEIS DE ESTADO ─────────────────────────────────────────────────
unsigned long ultimoTempoLeitura = 0;
unsigned long ultimoTempoEnvio   = 0;
unsigned long tempoUltimoPulso   = 0;
unsigned long tempoUltimaTrans   = 0;

int estadoAnteriorPino = HIGH;
bool objetoPresenteAgora = false;
bool pulsoDetectadoNestaJanela = false;
unsigned int pulsosNaJanela = 0;
unsigned long totalPulsos = 0;

// ── CONEXÃO WI-FI ───────────────────────────────────────────────────────
void conectarWifi() {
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
        Serial.print("[WiFi] Conectado! IP do ESP32: ");
        Serial.println(WiFi.localIP());
    } else {
        Serial.println("[WiFi] Falha na conexao. Tentando novamente na proxima janela...");
    }
}

// ── LEITURA DO HW-201 E DETECÇÃO DE PEÇAS ──────────────────────────────
void verificarSensor() {
    int leituraAtual = digitalRead(PINO_HW201);
    objetoPresenteAgora = (leituraAtual == ESTADO_DETECCAO);

    unsigned long agora = millis();

    // Detecta transição de SEM OBJETO (HIGH) -> COM OBJETO (LOW)
    if (leituraAtual != estadoAnteriorPino) {
        if ((agora - tempoUltimaTrans) >= DEBOUNCE_MS) {
            tempoUltimaTrans = agora;
            estadoAnteriorPino = leituraAtual;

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

// ── ENVIO DE TELEMETRIA AO SERVIDOR SPRING BOOT ────────────────────────
void enviarTelemetria() {
    unsigned long agora = millis();
    unsigned long tempoSemPulsos = (tempoUltimoPulso > 0) ? (agora - tempoUltimoPulso) : STOP_TIMEOUT_MS;
    bool esteiraParada = (tempoUltimoPulso == 0 || tempoSemPulsos >= STOP_TIMEOUT_MS);

    // Relatório local no Monitor Serial
    Serial.println("----------------------------------------------");
    Serial.print("Status: ");
    Serial.print(esteiraParada ? "[PARADA]" : "[EM FUNCIONAMENTO]");
    Serial.print(" | Objeto presente agora: ");
    Serial.print(objetoPresenteAgora ? "SIM" : "NAO");
    Serial.print(" | Pulsos na janela: ");
    Serial.print(pulsosNaJanela);
    Serial.print(" | Total acumulado: ");
    Serial.println(totalPulsos);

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

    // Monta payload compatível com o backend SDAE
    // pulsoDetectado: se houve peças passando nesta janela
    // laserDetectado: true se sensor está ativo e operante
    String payload = "{";
    payload += "\"pulsoDetectado\":";
    payload += (pulsoDetectadoNestaJanela ? "true," : "false,");
    payload += "\"laserDetectado\":";
    payload += (objetoPresenteAgora ? "false," : "true,");
    payload += "\"valorLdr\":";
    payload += String(objetoPresenteAgora ? 100 : 900);
    payload += "}";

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

    // Reseta janela para a próxima rodada
    pulsoDetectadoNestaJanela = false;
    pulsosNaJanela = 0;
}

// ── SETUP ───────────────────────────────────────────────────────────────
void setup() {
    Serial.begin(115200);
    delay(1000);

    Serial.println("\n==============================================");
    Serial.println("  SDAE — Monitoramento de Esteira (ESP32)");
    Serial.println("  Sensor de Obstaculo IR: HW-201");
    Serial.println("==============================================");
    Serial.print("Pino HW-201: GPIO "); Serial.println(PINO_HW201);
    Serial.print("Sensor ID: "); Serial.println(SENSOR_ID);
    Serial.print("Servidor: http://"); Serial.print(SERVER_HOST); Serial.print(":"); Serial.println(SERVER_PORT);
    Serial.println("==============================================\n");

    // Configura pino do HW-201 como entrada com resistor de pull-up interno
    pinMode(PINO_HW201, INPUT_PULLUP);

    estadoAnteriorPino = digitalRead(PINO_HW201);
    objetoPresenteAgora = (estadoAnteriorPino == ESTADO_DETECCAO);

    conectarWifi();
}

// ── LOOP PRINCIPAL ──────────────────────────────────────────────────────
void loop() {
    unsigned long agora = millis();

    // 1. Amostragem do pino do sensor (100 vezes por segundo)
    if (agora - ultimoTempoLeitura >= INTERVALO_LEITURA_MS) {
        ultimoTempoLeitura = agora;
        verificarSensor();
    }

    // 2. Envio de telemetria a cada 2.5s
    if (agora - ultimoTempoEnvio >= INTERVALO_ENVIO_MS) {
        ultimoTempoEnvio = agora;
        enviarTelemetria();
    }

    delay(1);
}
