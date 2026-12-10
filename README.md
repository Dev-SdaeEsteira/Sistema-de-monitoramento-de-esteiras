# SDAE — Sistema de Detecção e Automação de Esteiras

<div align="center">

![Java 21](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5.16-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring_Security-6.5-6DB33F?style=for-the-badge&logo=springsecurity&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?style=for-the-badge&logo=mysql&logoColor=white)
![Arduino Uno](https://img.shields.io/badge/Arduino_Uno-00979D?style=for-the-badge&logo=arduino&logoColor=white)
![HW-201](https://img.shields.io/badge/Sensor-HW--201_IR-059669?style=for-the-badge)
![Thymeleaf](https://img.shields.io/badge/Thymeleaf-3.1-005F0F?style=for-the-badge&logo=thymeleaf&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Ready-2496ED?style=for-the-badge&logo=docker&logoColor=white)
![Status](https://img.shields.io/badge/Build-77%2F77_Passando-10B981?style=for-the-badge)

<p align="center">
  <strong>Solução ciberfísica integrada para monitoramento contínuo, contagem de peças em tempo real com sensor infravermelho HW-201 no Arduino Uno e detecção automática de paradas e obstruções em esteiras transportadoras industriais.</strong>
</p>

</div>

---

## 📋 Sumário
1. [Visão Geral & Contexto Industrial](#-visão-geral--contexto-industrial)
2. [Arquitetura da Solução](#-arquitetura-da-solução)
3. [Especificação do Hardware & IoT (Arduino Uno + HW-201)](#-especificação-do-hardware--iot-arduino-uno--hw-201)
4. [Pilares de Engenharia de Software](#-pilares-de-engenharia-de-software)
5. [Modelagem de Dados (ERD)](#-modelagem-de-dados-erd)
6. [Catálogo de Endpoints REST & Rotas](#-catálogo-de-endpoints-rest--rotas)
7. [Como Executar o Projeto](#-como-executar-o-projeto)
8. [Perfis de Acesso & Credencial Inicial](#-perfis-de-acesso--credencial-inicial)
9. [Roteiro de Demonstração para Banca](#-roteiro-de-demonstração-para-banca)
10. [Testes Automatizados](#-testes-automatizados)

---

## 🏭 Visão Geral & Contexto Industrial

No setor de mineração e metalurgia (em especial no transporte contínuo de **bauxita**), as esteiras transportadoras são ativos críticos. Paradas não planejadas, obstrução do fluxo de material ou perda de comunicação geram custos elevados de manutenção e riscos operacionais.

O **SDAE** resolve esse problema unindo:
* **Chão de Fábrica (Arduino Uno + Sensor Infravermelho HW-201 + Buzzer):** Monitora a passagem contínua de peças pela esteira com envio de baixa latência (`1 s` de heartbeat ou disparo imediato em `300 ms` ao detectar passagem), contabilizando peças em tempo real, distinguindo passagem normal de obstrução contínua (`IR_OBSTRUCTION`) e acionando um **buzzer (alarme sonoro no Pino D8)** quando ocorre parada após o tempo configurado na esteira ou obstrução.
* **Autenticação e Transporte Seguro:** Envio de telemetria via **Ponte USB Serial** (`sdae_usb_bridge.py`) autenticada por chave exclusiva por sensor (`X-API-Key` UUID com validação em tempo constante `MessageDigest.isEqual`) e opção de rotação de chave pela interface.
* **Servidor Central (Back-end):** Aplicação em **Spring Boot 3.5 (Java 21)** com arquitetura em camadas, watchdog automático (`@Scheduled` a cada 2 s), controle de acesso por papéis (**RBAC**) e trilha de auditoria persistida em MySQL.
* **Supervisório Operacional (Front-end):** Dashboard em tempo real atualizado via polling a cada **1 segundo**, animação da esteira, contador de peças, gráfico histórico em degrau de detecções IR (com **Chart.js** embarcado localmente para operar offline) e exportação de relatórios em **PDF**.

---

## 🏗 Arquitetura da Solução

O sistema adota uma arquitetura em camadas orientada a serviços (MVC + REST), desacoplando a ingestão de telemetria do nó IoT (Arduino Uno + HW-201 + Buzzer) das interfaces de visualização corporativa:

```mermaid
flowchart TD
    subgraph IoT_Hardware ["Chão de Fábrica / Nó IoT"]
        Arduino["Microcontrolador Arduino Uno"]
        HW201["Sensor Infravermelho HW-201\n(Obstáculo / Passagem de Peças)"]
        Buzzer["Buzzer (Alarme Sonoro)\nPino D8 (Alerta de Parada/Obstrução)"]
        UsbBridge["Ponte USB Serial\n(sdae_usb_bridge.py)"]

        HW201 -->|"Sinal Digital OUT → Pino D2 (LOW = Peça)"| Arduino
        Arduino -->|"Disparo sonoro protegido (D8 + driver NPN)"| Buzzer
        Arduino <-->|"USB Serial (SDAE_JSON / SDAE_ESTADO / SDAE_TIMEOUT / SDAE_PING)"| UsbBridge
    end

    subgraph Network_Protocol ["Camada de Transporte"]
        HTTP_POST["HTTP POST /api/sensores/{id}/leitura\nHeader: X-API-Key (UUID / Constant-Time)"]
    end

    subgraph Backend_App ["Servidor Central - Spring Boot 3.5 / Java 21"]
        Security["Spring Security 6.5 (RBAC + BCrypt + Anti-BruteForce + CSRF)"]
        RestControllers["Controladores REST (/api/*)"]
        WebControllers["Controladores Web Thymeleaf (HTML5 / CSS3)"]

        SensorService["SensorService\n(Telemetria HW-201, Contagem, Eventos e Alertas)"]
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
        TelemetryCharts["Gráfico de Detecções IR (Chart.js Local)"]
        AdminPanel["Gestão de Funcionários (/admin)"]
    end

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

## 🔌 Especificação do Hardware & IoT (Arduino Uno + HW-201)

O nó de sensoriamento utiliza um **Arduino Uno** conectado ao módulo **HW-201** (sensor infravermelho refletivo de obstáculos/peças), com firmware pronto em [`esp32/sdae_hw201_esteira/sdae_hw201_esteira.ino`](esp32/sdae_hw201_esteira/sdae_hw201_esteira.ino):

| Componente | Função no Sistema | Ligação no Arduino Uno | Especificação Técnica |
|---|---|---|---|
| **Arduino Uno** | Leitura do HW-201, filtro anti-ruído, WDT, alarme no buzzer e envio via USB Serial | Cabo USB no PC | ATmega328P 16 MHz, 115200 bps Serial, Hardware Watchdog (4 s) |
| **Sensor Infravermelho HW-201** | Detecção de passagem de peças e obstrução na esteira | `VCC → 5V` (com desacoplamento `100 µF + 100 nF`), `GND → GND`, `OUT → Pino D2` | Saída digital ativa em `LOW` (alcance ajustável via trimpot: `2–30 cm`; usar túnel opaco contra luz ambiente) |
| **Buzzer (Alarme Sonoro)** | Emissão de alerta sonoro local a cada parada ou obstrução | `Pino D8 → driver NPN (BC547) + 1 kΩ + diodo 1N4148` (ou resistor `150–220 Ω` em piezo passivo) | Acionado automaticamente em alertas de parada com fallback autônomo local |
| **Ponte USB Serial** | Encaminhamento HTTP Keep-Alive com preservação de pulsos e resync periódico | Executa no PC | [`esp32/ponte_usb/sdae_usb_bridge.py`](esp32/ponte_usb/sdae_usb_bridge.py) |

### Algoritmo de Borda do HW-201 no Arduino Uno
1. **Amostragem, Glitch Filter e Cooldown por Borda:** Monitora o `Pino D2` a **500 Hz (`2 ms`)** com filtro de estabilidade de **5 amostras consecutivas (`10 ms`)** para rejeitar ruídos EMI do motor, aplicando cooldown de **`80 ms`** apenas na borda de entrada de peça (sem mascarar a liberação). Utiliza buffers estáticos (`snprintf` + `F()`) sem fragmentação de heap e **Watchdog Timer de hardware (`4 s`)**.
2. **Envio de Baixa Latência com Zero Perda:** Envia telemetria (`objetoDetectado`, `pulsoDetectado`, `pulsosNaJanela`) a cada **`1 segundo`** — ou imediatamente após **`100 ms`** assim que uma peça passa ou o estado muda. Na ponte USB, `EstadoTelemetriaAcumulada` preserva os pulsos pendentes em caso de indisponibilidade temporária do servidor e reconecta automaticamente a porta USB.
3. **Passagem Normal vs. Obstrução:**
   * **Passagem de peça (`pulsoDetectado = true`):** coloca a esteira em **`RUNNING`**, mantém o risco **`NORMAL`** (sem falsos alertas) e soma `pulsosNaJanela` ao contador total de peças.
   * **Obstrução contínua (`objetoDetectado = true` e `pulsoDetectado = false`):** indica objeto parado bloqueando o sensor IR → eleva o nível para **`ATENÇÃO`**, registra evento **`IR_OBSTRUCTION`** e dispara alerta dedicado.
4. **Watchdog de Parada, Offline e Alarme Sonoro:** O tempo de tolerância de parada (`stopTimeoutSeconds`, padrão **`15 segundos`**) é **configurável no cadastro/edição de cada esteira** e sincronizado em tempo real via `SDAE_TIMEOUT` / `SDAE_ESTADO` / `SDAE_PING`. Se a ponte USB desconectar por mais de **`10 s`**, o firmware retorna automaticamente ao modo autônomo local do buzzer. Se o Arduino parar de enviar heartbeats por **`>= offlineTimeoutSeconds`** (padrão **`15 s`**), a esteira vai para **`OFFLINE`**.

---

## 🛡 Pilares de Engenharia de Software

### 1. Máquina de Estados Finita da Esteira (*Watchdog de Timeout*)
O serviço agendado [`EsteiraMonitorService`](src/main/java/com/cba/sdae/service/EsteiraMonitorService.java) roda a cada **2 segundos** no servidor:
* **RUNNING (🟢 Funcionando):** Recebendo detecções de peças do HW-201 dentro do `stopTimeoutSeconds` (padrão: **15 segundos**).
* **STOPPED (🔴 Parada):** Sem novas detecções por `>= stopTimeoutSeconds` ou esteira desativada. Registra evento `STOP` com duração e gera alerta crítico.
* **OFFLINE (⚫ Sem Comunicação):** Sem heartbeat HTTP do Arduino Uno por `> offlineTimeoutSeconds` (padrão: **15 segundos**). Registra evento `OFFLINE` e alerta crítico.
* **MAINTENANCE (🟡 Manutenção):** Modo manual acionado por **Engenheiro** ou **Administrador**, pausando alarmes automáticos durante intervenções físicas.

### 2. Segurança em Profundidade (OWASP & Spring Security 6.5)
* **RBAC:** 4 perfis (`ADMINISTRADOR`, `ENGENHEIRO`, `TECNICO`, `OPERADOR`), com proteção nos endpoints/controllers e nos botões das telas via `sec:authorize`.
* **Criptografia de Senhas:** Hash **BCrypt** em todas as senhas (com migração automática de senhas legadas em texto puro no `DataSeeder`).
* **Proteção contra Timing Attacks:** Validação da `X-API-Key` do sensor com `MessageDigest.isEqual(...)` em tempo constante.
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
        boolean laser_detectado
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
        boolean laser_detectado
        boolean pulso_detectado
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

### Ingestão IoT & Telemetria (HW-201)
| Método | Endpoint | Acesso | Descrição |
|---|---|---|---|
| `POST` | `/api/sensores/{id}/leitura` | `X-API-Key` | Recebe telemetria do **HW-201** (`objetoDetectado`, `pulsoDetectado`, `pulsosNaJanela`) |
| `GET` | `/api/sensores/{id}/historico` | Autenticado | Últimas leituras do sensor com limite configurável |
| `GET` | `/api/sensores/leituras` | Autenticado | Listagem paginada de leituras com filtros por esteira e sensor |
| `POST` | `/api/sensores/{id}/rotacionar-api-key` | `ENGENHEIRO`, `ADMIN` | Gera nova chave UUID para o sensor |
| `POST` | `/api/test/sensores/{id}/comando/{cmd}` | Perfil `test` (`ENGENHEIRO`, `ADMIN`) | Simulação sem hardware (`START`, `STOP`, `OFFLINE`, `ONLINE`, `IR_OBSTRUCTION`) |

### Monitoramento & Operação
| Método | Endpoint | Acesso | Descrição |
|---|---|---|---|
| `GET` | `/dashboard` | Autenticado | Interface supervisória em tempo real (polling **1 s**) |
| `GET` | `/api/dashboard` | Autenticado | JSON consolidado com KPIs, esteiras, sensor HW-201, eventos e alertas |
| `GET` | `/api/dashboard/grafico-telemetria` | Autenticado | Série histórica de detecções IR por período (`5m`, `15m`, `1h`, `24h`) |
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

#### Opção C — Conectar o Arduino Uno + HW-201 via Cabo USB (sem Wi-Fi)
```bash
# Opção rápida: usando variável de ambiente
SDAE_API_KEY="SUA_API_KEY" python3 esp32/ponte_usb/sdae_usb_bridge.py --port COM3 --sensor-id 8

# Ou crie um arquivo local ".env.usb" (ignorado pelo Git, baseado em esp32/ponte_usb/.env.usb.example)
# com SDAE_SENSOR_ID e SDAE_API_KEY específicos de cada PC (ex.: Casa=7, Escola=8) e rode apenas:
python3 esp32/ponte_usb/sdae_usb_bridge.py
```
*(Também suporta `--api-key-file caminho/chave.txt` com permissão `600` ou prompt interativo via `getpass`. Por padrão a ponte envia para `http://127.0.0.1:8080`, podendo ser alterado com `--url` ou `SDAE_URL`.)*

O servidor inicializará na porta **`8080`**:
* **Landing Page:** [http://localhost:8080/welcome](http://localhost:8080/welcome)
* **Login do Sistema:** [http://localhost:8080/login](http://localhost:8080/login)

---

## 👥 Perfis de Acesso & Credencial Inicial

O [`DataSeeder`](src/main/java/com/cba/sdae/config/DataSeeder.java) **não popula dados fictícios** de esteiras, sensores nem alertas. Quando a tabela de funcionários está completamente vazia, ele cria apenas o **administrador inicial** para permitir o primeiro acesso, configurável pelas variáveis de ambiente `ADMIN_INITIAL_EMAIL` e `ADMIN_INITIAL_PASSWORD`:

| Perfil | E-mail / Login (ou Matrícula) | Senha inicial | Observação |
|---|---|---|---|
| **Administrador** | `admin@sdae.com.br` (ou `ADMIN001`) | Definida via `ADMIN_INITIAL_PASSWORD` | **Obrigatória em `prod`** (mínimo 8 caracteres; aplicação falha no boot se ausente/fraca). Em `dev`, se omitida, uma senha aleatória temporária é gerada e exibida uma única vez no log |

A partir do painel `/admin` (logado como Administrador), cadastre os demais usuários nos perfis **Engenheiro**, **Técnico** ou **Operador** conforme a necessidade da operação/banca.

---

## 🎯 Roteiro de Demonstração para Banca

Para apresentar o projeto em menos de 10 minutos com dados reais no MySQL:

1. **Apresentação Geral (Landing Page):**
   * Abra [http://localhost:8080/welcome](http://localhost:8080/welcome) e apresente o contexto industrial e a arquitetura **Arduino Uno + HW-201 + Spring Boot**.
2. **Acesso Inicial & Cadastro Real (Administrador):**
   * Defina `ADMIN_INITIAL_PASSWORD` antes de subir o sistema (ou use a senha temporária impressa no log em modo `dev`) e entre com `admin@sdae.com.br`.
   * Em `/esteiras/nova`, cadastre a esteira (ex.: `Esteira Principal 01` — `Setor A`) e ajuste os timeouts de parada/offline.
   * Em `/sensores/novo`, cadastre o sensor **HW-201 (Infravermelho IR)** vinculado à esteira e copie o **ID** e a **`X-API-Key`** exibidos na tela de edição.
   * Em `/admin`, crie um usuário com perfil **Operador** para demonstrar o controle de acesso (RBAC).
3. **Demonstração de Controle de Acesso (RBAC):**
   * Faça logout e entre com o usuário **Operador**: mostre que o menu "Administração" e os botões `+ Nova Esteira`, `Editar`, `Excluir` e `Manutenção` ficam ocultos.
   * Retorne para o **Administrador** (ou **Engenheiro**) para o restante da demonstração.
4. **Telemetria em Tempo Real (Arduino Uno + HW-201 físico ou cURL):**
   * Abra `/dashboard` (atualização automática a cada **1 s**).
   * Passe peças em frente ao sensor **HW-201** — ou simule via `curl` com o ID e a `X-API-Key` do sensor cadastrado:
     ```bash
     # 1) Passagem de peça no HW-201 (coloca a esteira em RUNNING com risco NORMAL e soma peças)
     curl -X POST http://localhost:8080/api/sensores/1/leitura \
       -H "Content-Type: application/json" \
       -H "X-API-Key: SUA_API_KEY_AQUI" \
       -d '{"objetoDetectado": true, "pulsoDetectado": true, "pulsosNaJanela": 1}'

     # 2) Obstrução contínua no HW-201 (objeto parado sem novo pulso -> ATENÇÃO + evento IR_OBSTRUCTION)
     curl -X POST http://localhost:8080/api/sensores/1/leitura \
       -H "Content-Type: application/json" \
       -H "X-API-Key: SUA_API_KEY_AQUI" \
       -d '{"objetoDetectado": true, "pulsoDetectado": false, "pulsosNaJanela": 0}'

     # 3) Caminho livre sem nova passagem (heartbeat normal aguardando próxima peça)
     curl -X POST http://localhost:8080/api/sensores/1/leitura \
       -H "Content-Type: application/json" \
       -H "X-API-Key: SUA_API_KEY_AQUI" \
       -d '{"objetoDetectado": false, "pulsoDetectado": false, "pulsosNaJanela": 0}'
     ```
   * Mostre os KPIs, o contador de peças, a animação da esteira, o gráfico em degrau de detecções IR (`5m`, `15m`, `1h`, `24h`) e o histórico de eventos atualizando em tempo real.
5. **Emissão de Relatório Técnico em PDF:**
   * Navegue até `/relatorios` e clique em **"Exportar PDF Completo"** para baixar o relatório gerado pelo OpenPDF.

---

## 🧪 Testes Automatizados

O projeto conta com **77 testes automatizados** (usando banco H2 em memória restrito ao escopo `test`) abrangendo controladores REST, validação rigorosa de payload, telemetria do sensor **HW-201 IR** (passagem de peças, obstrução contínua, contagem com idempotência por `seq`/borda e watchdog), restauração de timeouts padrão, disparo de alertas e eventos (`/api/eventos`), paginação de histórico, filtro de período do gráfico (`/api/dashboard/grafico-telemetria`), exportação de PDF, autenticação/RBAC, proteção anti-mass-assignment, política fail-fast do `DataSeeder` em produção e soft-delete com liberação de identificadores únicos.

Para rodar todos os testes:
```bash
./mvnw test
```
*(No Windows: `.\mvnw.cmd test`)*

Resultado esperado:
```text
[INFO] Results:
[INFO] Tests run: 77, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

---

## 🎓 Ficha Técnica Acadêmica
* **Instituição:** SENAI
* **Projeto:** TCC / Projeto Integrador — Sistema de Detecção e Automação de Esteiras (SDAE)
* **Público-Alvo:** Indústria 4.0, Mineração de Bauxita e Automação Industrial
* **Licença:** MIT / Acadêmica
