# SDAE — Sistema de Detecção e Automação de Esteiras

<div align="center">

![Java 21](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5.16-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring_Security-6.5-6DB33F?style=for-the-badge&logo=springsecurity&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?style=for-the-badge&logo=mysql&logoColor=white)
![ESP32](https://img.shields.io/badge/ESP32-WROOM--32-E7352C?style=for-the-badge&logo=espressif&logoColor=white)
![Thymeleaf](https://img.shields.io/badge/Thymeleaf-3.1-005F0F?style=for-the-badge&logo=thymeleaf&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Ready-2496ED?style=for-the-badge&logo=docker&logoColor=white)
![Status](https://img.shields.io/badge/Build-48%2F48_Passando-10B981?style=for-the-badge)

<p align="center">
  <strong>Solução ciberfísica integrada para monitoramento contínuo, telemetria multissensorial em tempo real (HW-201 IR, MPU-6050 e Laser + LDR) e detecção automática de paradas em esteiras transportadoras industriais.</strong>
</p>

</div>

---

## 📋 Sumário
1. [Visão Geral & Contexto Industrial](#-visão-geral--contexto-industrial)
2. [Arquitetura da Solução](#-arquitetura-da-solução)
3. [Especificação do Hardware & IoT](#-especificação-do-hardware--iot)
4. [Pilares de Engenharia de Software](#-pilares-de-engenharia-de-software)
5. [Modelagem de Dados (ERD)](#-modelagem-de-dados-erd)
6. [Catálogo de Endpoints REST & Rotas](#-catálogo-de-endpoints-rest--rotas)
7. [Como Executar o Projeto](#-como-executar-o-projeto)
8. [Perfis de Acesso & Credencial Inicial](#-perfis-de-acesso--credencial-inicial)
9. [Roteiro de Demonstração para Banca](#-roteiro-de-demonstração-para-banca)
10. [Testes Automatizados](#-testes-automatizados)

---

## 🏭 Visão Geral & Contexto Industrial

No setor de mineração e metalurgia (em especial no transporte contínuo de **bauxita**), as esteiras transportadoras são ativos críticos. Paradas não planejadas, obstrução de fluxo, rompimento de correia, vibração excessiva ou perda de movimento geram custos elevados de manutenção e riscos operacionais.

O **SDAE** resolve esse problema unindo:
* **Chão de Fábrica (IoT Multissensorial):** Suporte nativo e unificado a 3 arquiteturas de sensores via Wi-Fi ou Ponte USB Serial:
  * **HW-201 (Infravermelho IR — Obstáculo/Peças):** Contagem de passagem de peças com envio de baixa latência (`1 s` / imediato em `300 ms` ao detectar peça) e detecção de obstrução contínua (`IR_OBSTRUCTION`) sem falsos alertas durante a passagem normal.
  * **MPU-6050 (Acelerômetro + Giroscópio 6 eixos I2C):** Amostragem a **50 Hz** para medição de vibração RMS/pico ($g$) e velocidade angular (°/s), com alertas automáticos de alta vibração (`HIGH_VIBRATION`) e falha de barramento (`MPU_FAULT`).
  * **Laser KY-008 + LDR KY-018 (Óptico):** Amostragem a **40 Hz** com histerese, debounce e detecção de interrupção de feixe (`LASER_LOST` / `LASER_DETECTED`).
* **Autenticação e Transporte Seguro:** Envio de telemetria via HTTP/HTTPS `POST` autenticado por chave exclusiva por sensor (`X-API-Key` UUID com validação em tempo constante `MessageDigest.isEqual`) e opção de rotação de chave pela interface.
* **Servidor Central (Back-end):** Aplicação em **Spring Boot 3.5 (Java 21)** com arquitetura em camadas, watchdog automático (`@Scheduled` a cada 2 s), controle de acesso por papéis (**RBAC**) e trilha de auditoria persistida em MySQL.
* **Supervisório Operacional (Front-end):** Dashboard em tempo real atualizado via polling a cada **1 segundo**, mapa dinâmico de esteiras, gráficos históricos adaptativos por tipo de sensor (HW-201 em degrau, MPU-6050 RMS + Giroscópio e Laser + LDR com **Chart.js** embarcado localmente para operar offline) e exportação de relatórios em **PDF**.

---

## 🏗 Arquitetura da Solução

O sistema adota uma arquitetura em camadas orientada a serviços (MVC + REST), desacoplando a ingestão de telemetria dos nós IoT das interfaces de visualização corporativa:

```mermaid
flowchart TD
    subgraph IoT_Hardware ["Chão de Fábrica / Nós IoT"]
        ESP32["Microcontrolador ESP32 / Arduino"]
        HW201["Sensor IR HW-201 (GPIO 18 / D2)"]
        MPU["Sensor Inercial MPU-6050 (I2C GPIO 21/22)"]
        LaserLDR["Laser KY-008 + LDR KY-018 (ADC GPIO 34)"]
        UsbBridge["Ponte USB Serial (sdae_usb_bridge.py)"]

        HW201 -->|"Passagem / Obstrução IR"| ESP32
        MPU -->|"6 Eixos I2C (50 Hz)"| ESP32
        LaserLDR -->|"ADC 12 bits 0-4095 (40 Hz)"| ESP32
        ESP32 -.->|"Modo USB (SDAE_JSON)"| UsbBridge
    end

    subgraph Network_Protocol ["Camada de Transporte"]
        HTTP_POST["HTTP/HTTPS POST /api/sensores/{id}/leitura\nHeader: X-API-Key (UUID / Constant-Time)"]
    end

    subgraph Backend_App ["Servidor Central - Spring Boot 3.5 / Java 21"]
        Security["Spring Security 6.5 (RBAC + BCrypt + Anti-BruteForce + CSRF)"]
        RestControllers["Controladores REST (/api/*)"]
        WebControllers["Controladores Web Thymeleaf (HTML5 / CSS3)"]

        SensorService["SensorService\n(HW-201, MPU-6050, Laser+LDR, Eventos e Alertas)"]
        EsteiraMonitor["EsteiraMonitorService\n(Watchdog @Scheduled 2000ms)"]
        AuditoriaService["AuditoriaService\n(Trilha de Auditoria no MySQL)"]
        PdfService["PdfService\n(Geração de Relatórios OpenPDF)"]

        Repositories["Spring Data JPA Repositories"]
    end

    subgraph Database ["Persistência Relacional"]
        MySQL[("MySQL 8.0\n(Soft-Delete em Cascata e Histórico)")]
    end

    subgraph Frontend_App ["Interface do Usuário / Supervisório"]
        Dashboard["Dashboard Live (Canvas 2D / Polling 1s)"]
        TelemetryCharts["Gráficos Adaptativos (Chart.js Local)"]
        AdminPanel["Gestão de Funcionários (/admin)"]
    end

    ESP32 -->|"Modo Wi-Fi"| HTTP_POST
    UsbBridge --> HTTP_POST
    HTTP_POST --> Security
    Security --> RestControllers
    Security --> WebControllers

    RestControllers --> SensorService
    WebControllers --> SensorService
    WebControllers --> PdfService
    EsteiraMonitor --> Repositories
    SensorService --> AuditoriaService
    SensorService --> Repositories
    Repositories --> MySQL

    Dashboard <--> RestControllers
    TelemetryCharts <--> RestControllers
    WebControllers --> Dashboard
    WebControllers --> AdminPanel
```

---

## 🔌 Especificação do Hardware & IoT

O nó de sensoriamento é baseado em eletrônica embarcada de baixo custo com suporte a múltiplos sensores (ver [`esp32/README-ESP32.md`](esp32/README-ESP32.md), [`esp32/README-MPU6050.md`](esp32/README-MPU6050.md) e os firmwares em [`esp32/`](esp32/)):

| Componente | Função no Sistema | Ligação no ESP32 | Firmware / Ferramenta |
|---|---|---|---|
| **ESP32-WROOM-32** | Amostragem de alta taxa, processamento e envio Wi-Fi ou USB | — | Dual Core 240 MHz, Wi-Fi 802.11 b/g/n, ADC 12 bits |
| **HW-201 (Infravermelho IR)** | Detecção de passagem de peças e obstrução contínua | `VCC → 3V3`, `GND → GND`, `OUT → GPIO 18` | [`esp32/sdae_hw201_esteira/sdae_hw201_esteira.ino`](esp32/sdae_hw201_esteira/sdae_hw201_esteira.ino) |
| **MPU-6050 (GY-521)** | Acelerômetro 3 eixos + Giroscópio (vibração e velocidade angular) | `VCC → 3V3`, `GND → GND`, `SDA → GPIO 21`, `SCL → GPIO 22` | [`esp32/sdae_mpu6050_esteira/sdae_mpu6050_esteira.ino`](esp32/sdae_mpu6050_esteira/sdae_mpu6050_esteira.ino) |
| **Laser KY-008 + LDR KY-018** | Emissor de feixe 650 nm e receptor óptico analógico (`0–4095`) | `VCC → 3V3`, `GND → GND`, `AO → GPIO 34 (ADC1)` | [`esp32/sdae_sensor_esteira/sdae_sensor_esteira.ino`](esp32/sdae_sensor_esteira/sdae_sensor_esteira.ino) |
| **Ponte USB Serial** | Encaminhamento de telemetria USB (`SDAE_JSON:`) sem Wi-Fi | Conexão USB Serial PC | [`esp32/ponte_usb/sdae_usb_bridge.py`](esp32/ponte_usb/sdae_usb_bridge.py) |

### Algoritmo de Borda dos Sensores
1. **Sensor Infravermelho (HW-201):** Monitora a saída digital (`LOW` = peça/obstáculo presente) com debounce de `100 ms`. Envia `objetoDetectado`, `pulsoDetectado` e `pulsosNaJanela` a cada `1 s` (ou imediatamente após `300 ms` ao detectar passagem de peça). A passagem normal mantém risco **NORMAL**; apenas obstrução contínua sem novos pulsos dispara **ATENÇÃO** e evento `IR_OBSTRUCTION`.
2. **Sensor Inercial (MPU-6050):** Amostra a **50 Hz** via I2C, compensa bias inicial e calcula em tempo real a vibração RMS em $g$, pico em $g$ e velocidade angular em °/s. Vibração ou giro elevados geram `HIGH_VIBRATION` e falha I2C (`sensorOk: false`) gera `MPU_FAULT`.
3. **Sensor Óptico (Laser + LDR):** O LDR é amostrado a **40 Hz (25 ms)** com **histerese** (`LDR_THRESHOLD ± 100`) e **debounce de pulso de 150 ms**. Suporta envio direto via HTTP/HTTPS ou via USB Serial (`SDAE_JSON:`). Se o feixe for interrompido sem pulsos, o risco sobe para **CRÍTICO** com registro de `LASER_LOST`.
4. **Watchdog de Parada:** Para qualquer um dos 3 sensores, se os pulsos/movimentos cessarem pelo tempo configurado (`stopTimeoutSeconds`, padrão **15 segundos**), a esteira transita automaticamente para **PARADA (`STOPPED`)** com alerta crítico.

---

## 🛡 Pilares de Engenharia de Software

### 1. Máquina de Estados Finita da Esteira (*Watchdog de Timeout*)
O serviço agendado [`EsteiraMonitorService`](src/main/java/com/cba/sdae/service/EsteiraMonitorService.java) roda a cada **2 segundos** no servidor:
* **RUNNING (🟢 Funcionando):** Recebendo pulsos/movimentos dentro do `stopTimeoutSeconds` (padrão: **15 segundos**).
* **STOPPED (🔴 Parada):** Pulsos cessaram por `>= stopTimeoutSeconds` ou esteira desativada. Registra evento `STOP` com duração e gera alerta crítico.
* **OFFLINE (⚫ Sem Comunicação):** Sem heartbeat do nó IoT por `> offlineTimeoutSeconds` (padrão: **15 segundos**). Registra evento `OFFLINE` e alerta crítico.
* **MAINTENANCE (🟡 Manutenção):** Modo manual acionado por **Engenheiro** ou **Administrador**, pausando alarmes automáticos durante intervenções físicas.

### 2. Segurança em Profundidade (OWASP & Spring Security 6.5)
* **RBAC:** 4 perfis (`ADMINISTRADOR`, `ENGENHEIRO`, `TECNICO`, `OPERADOR`), com proteção nos endpoints/controllers e nos botões das telas via `sec:authorize`.
* **Criptografia de Senhas:** Hash **BCrypt** em todas as senhas (com migração automática de senhas legadas em texto puro no `DataSeeder`).
* **Proteção contra Timing Attacks:** Validação da `X-API-Key` dos sensores com `MessageDigest.isEqual(...)` em tempo constante.
* **Filtro Anti-Força Bruta:** [`BruteForceProtectionFilter`](src/main/java/com/cba/sdae/filter/BruteForceProtectionFilter.java) bloqueia após 5 tentativas consecutivas inválidas de login (`HTTP 429`).
* **Cabeçalhos HTTP e CSRF:** `X-Frame-Options: SAMEORIGIN`, CSP, anti-MIME sniffing e proteção CSRF via cookie `XSRF-TOKEN` (`SameSite=Lax`).
* **Páginas de Erro Customizadas:** Template [`error.html`](src/main/resources/templates/error.html) dedicado para `403`, `404` e `500`, evitando exposição da Whitelabel Error Page.

### 3. Integridade e Soft-Delete em Cascata
As entidades principais (`Esteira`, `Sensor`, `Funcionario`) utilizam exclusão lógica (`excluido_em`, `excluido_por`) com `@Where(clause = "excluido_em IS NULL")`. Ao excluir uma esteira, o [`EsteiraService`](src/main/java/com/cba/sdae/service/EsteiraService.java) aplica soft-delete em cascata nos sensores vinculados e registra auditoria. Os históricos (`LeituraHistorico`, `Alerta`, `EventoEsteira`) utilizam `@NotFound(action = NotFoundAction.IGNORE)` e `@EntityGraph` para consultas eficientes sem erro 500.

---

## 🗄 Modelagem de Dados (ERD)

```mermaid
erDiagram
    FUNCIONARIOS {
        bigint id PK
        varchar nome
        varchar email UK
        varchar matricula UK
        varchar cpf UK
        varchar senha
        varchar nivel_acesso
        varchar cargo
        varchar departamento
        varchar turno
        datetime excluido_em
        varchar excluido_por
    }

    ESTEIRAS {
        bigint id PK
        varchar nome
        varchar localizacao
        varchar estado
        int stop_timeout_seconds
        int offline_timeout_seconds
        int ldr_threshold
        int minimum_pulses
        int sample_interval_ms
        datetime tempo_funcionamento_inicio
        datetime tempo_parada_inicio
        datetime ultimo_contato
        datetime ultimo_pulso
        boolean ativa
        datetime excluido_em
        varchar excluido_por
    }

    SENSORES {
        bigint id PK
        varchar modelo
        varchar tipo
        varchar descricao
        varchar status
        varchar api_key UK
        double leitura_atual
        int ultimo_valor_ldr
        boolean laser_detectado
        double vibracao_rms
        double vibracao_pico
        double velocidade_angular
        double aceleracao_x
        double aceleracao_y
        double aceleracao_z
        double giroscopio_x
        double giroscopio_y
        double giroscopio_z
        varchar nivel_risco
        bigint quantidade_pulsos
        bigint esteira_id FK
        datetime ultima_leitura
        datetime ultimo_contato
        datetime ultimo_pulso
        datetime excluido_em
        varchar excluido_por
    }

    LEITURAS_HISTORICO {
        bigint id PK
        bigint sensor_id FK
        bigint esteira_id FK
        int valor_ldr
        boolean laser_detectado
        boolean pulso_detectado
        double vibracao_rms
        double vibracao_pico
        double velocidade_angular
        varchar estado_esteira
        double valor
        varchar nivel_risco
        datetime data_hora
    }

    ALERTAS {
        bigint id PK
        varchar mensagem
        varchar nivel_risco
        datetime data_hora
        bigint esteira_id FK
    }

    EVENTOS_ESTEIRA {
        bigint id PK
        bigint esteira_id FK
        varchar tipo_evento
        varchar estado_anterior
        varchar novo_estado
        datetime data_hora_inicio
        datetime data_hora_fim
        bigint duracao_segundos
        varchar observacao
    }

    AUDITORIAS {
        bigint id PK
        varchar acao
        varchar entidade
        bigint entidade_id
        varchar usuario
        varchar detalhes
        datetime data_hora
    }

    ESTEIRAS ||--o{ SENSORES : "possui"
    ESTEIRAS ||--o{ EVENTOS_ESTEIRA : "registra"
    ESTEIRAS ||--o{ ALERTAS : "gera"
    ESTEIRAS ||--o{ LEITURAS_HISTORICO : "contem"
    SENSORES ||--o{ LEITURAS_HISTORICO : "emite"
```

---

## 🌐 Catálogo de Endpoints REST & Rotas

### Ingestão IoT & Telemetria
| Método | Endpoint | Acesso | Descrição |
|---|---|---|---|
| `POST` | `/api/sensores/{id}/leitura` | `X-API-Key` | Envio de telemetria multissensorial (**HW-201 IR**, **MPU-6050** ou **Laser + LDR**) |
| `GET` | `/api/sensores/{id}/historico` | Autenticado | Últimas leituras do sensor com limite configurável |
| `GET` | `/api/sensores/leituras` | Autenticado | Listagem paginada de leituras com filtros |
| `POST` | `/api/sensores/{id}/rotacionar-api-key` | `ENGENHEIRO`, `ADMIN` | Gera nova chave UUID para o sensor |
| `POST` | `/api/test/sensores/{id}/comando/{cmd}` | Perfis `dev` / `test` | Simulação sem hardware (`START`, `STOP`, `OFFLINE`, `ONLINE`, `LASER_LOST`, `MPU_FAULT`, `HIGH_VIBRATION`, `IR_OBSTRUCTION`) |

### Monitoramento & Operação
| Método | Endpoint | Acesso | Descrição |
|---|---|---|---|
| `GET` | `/dashboard` | Autenticado | Interface supervisória em tempo real (polling **1 s**) |
| `GET` | `/api/dashboard` | Autenticado | JSON consolidado com KPIs, esteiras, sensores, eventos e alertas |
| `GET` | `/api/dashboard/grafico-telemetria` | Autenticado | Série histórica de telemetria (HW-201 / MPU-6050 / LDR) por período (`5m`, `15m`, `1h`, `24h`); também acessível via alias `/api/dashboard/grafico-ldr` |
| `GET` | `/api/eventos` | Autenticado | Histórico recente de eventos de todas as esteiras |
| `GET` | `/api/eventos/esteira/{id}` | Autenticado | Histórico de eventos de uma esteira específica |
| `POST` | `/esteiras/{id}/manutencao` | `ENGENHEIRO`, `ADMIN` | Alterna modo de manutenção física da esteira |
| `GET` | `/relatorios/exportar-pdf` | Autenticado | Download do relatório operacional consolidado em PDF (OpenPDF) |

### Gestão & Administração
| Método | Endpoint | Acesso | Descrição |
|---|---|---|---|
| `GET` | `/admin` | `ADMINISTRADOR` | Painel de gestão de funcionários |
| `POST` | `/admin/salvar` | `ADMINISTRADOR` | Cadastro/edição de colaboradores e papéis |
| `POST` | `/admin/deletar/{id}` | `ADMINISTRADOR` | Soft-delete de usuário com proteção ao último admin |

---

## 🚀 Como Executar o Projeto

### Pré-requisitos
* **Java Development Kit (JDK) 21** ou superior
* **MySQL Server 8.0+**
* Git instalado *(Python 3 + `pyserial` + `requests` opcionalmente, caso utilize a Ponte USB Serial)*

### 1. Clonar o Repositório
```bash
git clone https://github.com/Dev-SdaeEsteira/Sistema-de-monitoramento-de-esteiras.git
cd Sistema-de-monitoramento-de-esteiras
```

### 2. Configurar o Banco de Dados MySQL
Copie o arquivo `.env.example` para `.env` na raiz do projeto (o arquivo `.env` já está no `.gitignore` para proteção das suas credenciais):
```bash
cp .env.example .env
```
Ou exporte as variáveis no terminal (ver detalhes em [`README-SETUP.md`](README-SETUP.md)):
```bash
export SPRING_DATASOURCE_URL="jdbc:mysql://localhost:3306/sdae?createDatabaseIfNotExist=true&useSSL=false&serverTimezone=America/Sao_Paulo"
export SPRING_DATASOURCE_USERNAME="root"
export SPRING_DATASOURCE_PASSWORD="sua_senha_mysql"
```

### 3. Compilar e Iniciar a Aplicação

#### Opção A — Execução Direta (Maven Wrapper 3.9.9)
Utilize o Maven Wrapper incluso no projeto (não necessita Maven instalado globalmente):

**No Windows (PowerShell / Prompt de Comando):**
```cmd
.\mvnw.cmd spring-boot:run
```

**No Linux ou macOS:**
```bash
./mvnw spring-boot:run
```

#### Opção B — Container Docker ou Nuvem
O projeto inclui suporte a containerização multi-stage e deploy em nuvem (ver [`DEPLOY.md`](DEPLOY.md)):
```bash
docker build -t sdae-app .
docker run -p 8080:8080 -e SPRING_DATASOURCE_URL="jdbc:mysql://host.docker.internal:3306/sdae" sdae-app
```

#### Opção C — Conectar ESP32 / Arduino via Cabo USB (sem Wi-Fi)
```bash
python3 esp32/ponte_usb/sdae_usb_bridge.py --port COM3 --sensor-id 8 --api-key SUA_API_KEY
```
*(Por padrão a ponte envia para `http://127.0.0.1:8080`, podendo ser alterado com `--url`.)*

O servidor inicializará na porta **`8080`**:
* **Landing Page:** [http://localhost:8080/welcome](http://localhost:8080/welcome)
* **Login do Sistema:** [http://localhost:8080/login](http://localhost:8080/login)

---

## 👥 Perfis de Acesso & Credencial Inicial

O [`DataSeeder`](src/main/java/com/cba/sdae/config/DataSeeder.java) **não popula dados fictícios** de esteiras, sensores nem alertas. Quando a tabela de funcionários está completamente vazia, ele cria apenas o **administrador inicial** para permitir o primeiro acesso (também personalizável pelas variáveis de ambiente `ADMIN_INITIAL_EMAIL` e `ADMIN_INITIAL_PASSWORD`):

| Perfil | E-mail / Login (ou Matrícula) | Senha inicial | Observação |
|---|---|---|---|
| **Administrador** | `admin@sdae.com.br` (ou `ADMIN001`) | `admin123` | Criado automaticamente apenas se não houver nenhum funcionário no banco |

A partir do painel `/admin` (logado como Administrador), cadastre os demais usuários nos perfis **Engenheiro**, **Técnico** ou **Operador** conforme a necessidade da operação/banca.

---

## 🎯 Roteiro de Demonstração para Banca

Para apresentar o projeto em menos de 10 minutos com dados reais no MySQL:

1. **Apresentação Geral (Landing Page):**
   * Abra [http://localhost:8080/welcome](http://localhost:8080/welcome) e apresente o contexto industrial e a arquitetura IoT + Spring Boot.
2. **Acesso Inicial & Cadastro Real (Administrador):**
   * Entre com `admin@sdae.com.br` / `admin123`.
   * Em `/esteiras/nova`, cadastre uma esteira (ex.: `Esteira Principal 01` — `Setor A`) e ajuste os timeouts de parada/offline.
   * Em `/sensores/novo`, cadastre um sensor (**HW-201 IR**, **MPU-6050** ou **Laser + LDR**) vinculado a essa esteira e copie o **ID** e a **`X-API-Key`** exibidos na tela de edição.
   * Em `/admin`, crie (se ainda não tiver criado) um usuário com perfil **Operador** para demonstrar o RBAC.
3. **Demonstração de Controle de Acesso (RBAC):**
   * Faça logout e entre com o usuário **Operador** cadastrado: mostre que o menu "Administração" e os botões `+ Nova Esteira`, `Editar`, `Excluir` e `Manutenção` ficam ocultos.
   * Retorne para o **Administrador** (ou **Engenheiro**) para o restante da demonstração.
4. **Telemetria em Tempo Real (ESP32 físico ou cURL):**
   * Abra `/dashboard` (atualização automática a cada **1 s**).
   * Com o ESP32 ligado — ou simulando via `curl` com o ID e a `X-API-Key` do sensor cadastrado:
     ```bash
     # 1) Passagem de peça no sensor infravermelho HW-201 (coloca em RUNNING com risco NORMAL)
     curl -X POST http://localhost:8080/api/sensores/1/leitura \
       -H "Content-Type: application/json" \
       -H "X-API-Key: SUA_API_KEY_AQUI" \
       -d '{"objetoDetectado": true, "pulsoDetectado": true, "pulsosNaJanela": 2}'

     # 2) Obstrução contínua no HW-201 (peça parada sem novo pulso -> ATENÇÃO + evento IR_OBSTRUCTION)
     curl -X POST http://localhost:8080/api/sensores/1/leitura \
       -H "Content-Type: application/json" \
       -H "X-API-Key: SUA_API_KEY_AQUI" \
       -d '{"objetoDetectado": true, "pulsoDetectado": false, "pulsosNaJanela": 0}'

     # 3) Telemetria com sensor inercial MPU-6050 (vibração RMS/pico e velocidade angular)
     curl -X POST http://localhost:8080/api/sensores/1/leitura \
       -H "Content-Type: application/json" \
       -H "X-API-Key: SUA_API_KEY_AQUI" \
       -d '{"vibracaoRmsG": 0.145, "vibracaoPicoG": 0.210, "gyroPicoDps": 14.2, "ax": 0.02, "ay": -0.01, "az": 1.00, "sensorOk": true, "pulsoDetectado": true}'

     # 4) Movimento normal com sensor óptico Laser + LDR
     curl -X POST http://localhost:8080/api/sensores/1/leitura \
       -H "Content-Type: application/json" \
       -H "X-API-Key: SUA_API_KEY_AQUI" \
       -d '{"valorLdr": 2200, "laserDetectado": true, "pulsoDetectado": true}'
     ```
   * Mostre os KPIs, a faixa de alerta, o gráfico de telemetria por período (`5m`, `15m`, `1h`, `24h`) e o histórico de eventos atualizando em tempo real.
5. **Emissão de Relatório Técnico em PDF:**
   * Navegue até `/relatorios` e clique em **"Exportar PDF Completo"** para baixar o relatório gerado pelo OpenPDF com a telemetria detalhada dos sensores.

---

## 🧪 Testes Automatizados

O projeto conta com **48 testes automatizados** (usando banco H2 em memória restrito ao escopo `test`) abrangendo controladores REST, integração multissensorial (**HW-201 IR**, **MPU-6050** e **Laser + LDR**), disparo de alertas e eventos (`/api/eventos`), preservação de telemetria em edição, filtro de período do gráfico (`/api/dashboard/grafico-telemetria`), exportação de PDF, autenticação/RBAC e soft-delete em cascata.

Para rodar todos os testes:
```bash
./mvnw test
```
*(No Windows: `.\mvnw.cmd test`)*

Resultado esperado:
```text
[INFO] Results:
[INFO] Tests run: 48, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

---

## 🎓 Ficha Técnica Acadêmica
* **Instituição:** SENAI
* **Projeto:** TCC / Projeto Integrador — Sistema de Detecção e Automação de Esteiras (SDAE)
* **Público-Alvo:** Indústria 4.0, Mineração de Bauxita e Automação Industrial
* **Licença:** MIT / Acadêmica
