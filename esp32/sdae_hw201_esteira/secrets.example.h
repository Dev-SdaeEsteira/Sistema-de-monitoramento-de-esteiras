// =========================================================================
// SDAE — Modelo de credenciais locais para modo Wi-Fi (ESP32 / ESP8266)
// Copie este arquivo para "secrets.h" na mesma pasta e preencha seus dados.
// O arquivo "secrets.h" está no .gitignore e NUNCA deve ser enviado ao Git.
// =========================================================================
#pragma once

const char* WIFI_SSID     = "NOME_DA_SUA_REDE";
const char* WIFI_PASSWORD = "SENHA_DA_SUA_REDE";

// IP local da máquina rodando o Spring Boot (use ipconfig / hostname -I)
const char* SERVER_HOST   = "192.168.0.100";
const int   SERVER_PORT   = 8080;

// ID e X-API-Key do sensor (visíveis em /sensores/editar/{id})
const long  SENSOR_ID     = 1;
const char* API_KEY       = "COLE_AQUI_SUA_API_KEY";
