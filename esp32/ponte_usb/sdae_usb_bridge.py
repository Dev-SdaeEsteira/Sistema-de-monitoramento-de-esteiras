#!/usr/bin/env python3
"""
Ponte USB (Serial) -> HTTP resiliente para o sistema SDAE.

Lê as linhas "SDAE_JSON:{...}" enviadas pelo Arduino Uno/Nano ou ESP32
(sensor HW-201 IR / MPU-6050) pelo cabo USB e encaminha via HTTP POST
(com Keep-Alive, fila FIFO em memória e backoff exponencial) para a API Spring Boot:
    POST http://<host>:<port>/api/sensores/<sensor_id>/leitura
    Header: X-API-Key: <api_key>

Dependência única:
    pip install pyserial

Autenticação (nunca passe a chave via argumento CLI para evitar exposição em `ps aux`):
    1) Variável de ambiente: SDAE_API_KEY="<sua_chave>" python3 sdae_usb_bridge.py --sensor-id 1
    2) Arquivo protegido:    python3 sdae_usb_bridge.py --sensor-id 1 --api-key-file ~/.sdae_api_key
    3) Prompt interativo:    omita os dois acima em terminal interativo (leitura oculta via getpass)
"""

from __future__ import annotations

import argparse
from collections import deque
from datetime import datetime
import getpass
import http.client
import json
import logging
import os
import stat
import sys
import threading
import time
from typing import Any, Optional
from urllib.parse import urlparse

PREFIXO_JSON = "SDAE_JSON:"
TERMOS_PLACAS_USB = (
    "cp210",
    "ch340",
    "ch910",
    "ftdi",
    "usb serial",
    "usb-serial",
    "usb2.0-serial",
    "arduino",
    "esp32",
    "silicon labs",
    "wch",
)
INTERVALO_RESYNC_SEG = 4.0
MAX_ITENS_FILA_LOCAL = 256
MAX_PULSOS_POR_ENVIO = 500
ENV_VAR_API_KEY = "SDAE_API_KEY"

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    datefmt="%Y-%m-%d %H:%M:%S",
)
log = logging.getLogger("sdae_usb_bridge")


def importar_pyserial():
    try:
        import serial  # type: ignore
        from serial.tools import list_ports  # type: ignore
        return serial, list_ports
    except ImportError:
        log.error(
            "Biblioteca 'pyserial' não encontrada. Instale com: pip install pyserial"
        )
        sys.exit(1)


def listar_portas() -> None:
    _, list_ports = importar_pyserial()
    portas = list(list_ports.comports())
    if not portas:
        print("Nenhuma porta serial (USB) encontrada.")
        return

    print("Portas seriais disponíveis:")
    for p in portas:
        desc = p.description or "Sem descrição"
        hwid = p.hwid or ""
        print(f"  - {p.device:15s} | {desc} ({hwid})")


def detectar_porta_automatica() -> Optional[str]:
    _, list_ports = importar_pyserial()
    portas = list(list_ports.comports())
    for p in portas:
        texto = f"{p.device} {p.description or ''} {p.manufacturer or ''}".lower()
        if any(termo in texto for termo in TERMOS_PLACAS_USB):
            return p.device
    if len(portas) == 1:
        return portas[0].device
    return None


def carregar_env_usb(env_file: Optional[str] = None) -> Optional[str]:
    """
    Carrega variáveis locais de `.env.usb` (ignorado pelo Git) usando setdefault,
    preservando variáveis já exportadas no ambiente e argumentos explícitos da CLI.
    """
    candidatos = (
        [os.path.expanduser(env_file)]
        if env_file
        else [
            os.path.join(os.getcwd(), ".env.usb"),
            os.path.join(os.path.dirname(os.path.abspath(__file__)), ".env.usb"),
        ]
    )

    alvo: Optional[str] = None
    for caminho in candidatos:
        if os.path.isfile(caminho):
            alvo = caminho
            break

    if alvo is None:
        if env_file:
            raise FileNotFoundError(f"Arquivo de configuração USB não encontrado: {candidatos[0]}")
        return None

    if os.name == "posix":
        modo = stat.S_IMODE(os.stat(alvo).st_mode)
        if modo & 0o077:
            log.warning(
                "Permissões amplas (%o) no arquivo '%s'. Recomenda-se restringir com: chmod 600 %s",
                modo,
                alvo,
                alvo,
            )

    with open(alvo, "r", encoding="utf-8") as arq:
        for linha in arq:
            texto = linha.strip()
            if not texto or texto.startswith("#") or "=" not in texto:
                continue
            chave, valor = texto.split("=", 1)
            chave = chave.strip()
            valor = valor.strip()
            if len(valor) >= 2 and ((valor[0] == valor[-1] == '"') or (valor[0] == valor[-1] == "'")):
                valor = valor[1:-1]
            if chave:
                os.environ.setdefault(chave, valor)

    return alvo


def ler_api_key_arquivo(caminho: str) -> str:
    caminho_expandido = os.path.expanduser(caminho)
    if not os.path.isfile(caminho_expandido):
        raise FileNotFoundError(f"Arquivo de chave não encontrado: {caminho_expandido}")

    if os.name == "posix":
        modo = stat.S_IMODE(os.stat(caminho_expandido).st_mode)
        if modo & 0o077:
            log.warning(
                "Permissões amplas (%o) no arquivo '%s'. Recomenda-se restringir com: chmod 600 %s",
                modo,
                caminho_expandido,
                caminho_expandido,
            )

    with open(caminho_expandido, "r", encoding="utf-8") as arq:
        for linha in arq:
            chave = linha.strip()
            if chave:
                return chave

    raise ValueError(f"Arquivo de chave vazio: {caminho_expandido}")


def obter_api_key(api_key_file: Optional[str]) -> str:
    chave_env = os.environ.get(ENV_VAR_API_KEY, "").strip()
    if chave_env:
        return chave_env

    if api_key_file:
        return ler_api_key_arquivo(api_key_file)

    if sys.stdin is not None and sys.stdin.isatty():
        chave_prompt = getpass.getpass("Informe a X-API-Key do sensor: ").strip()
        if chave_prompt:
            return chave_prompt

    raise ValueError(
        f"API key ausente. Defina {ENV_VAR_API_KEY} (ou crie .env.usb local) "
        "ou informe --api-key-file <caminho> (nunca passe a chave na linha de comando)."
    )


def extrair_payload_serial(linha: str) -> Optional[dict[str, Any]]:
    """Extrai o dicionário JSON de uma linha começando com 'SDAE_JSON:'."""
    texto = linha.strip()
    if not texto.startswith(PREFIXO_JSON):
        return None
    bruto = texto[len(PREFIXO_JSON):].strip()
    try:
        dados = json.loads(bruto)
    except json.JSONDecodeError as err:
        log.warning("json_serial_invalido erro=%s trecho=%r", err, bruto[:120])
        return None
    if not isinstance(dados, dict):
        log.warning("json_serial_nao_objeto tipo=%s", type(dados).__name__)
        return None
    return dados


def montar_payload_api(dados_serial: dict[str, Any]) -> dict[str, Any]:
    """Monta o corpo JSON completo aceito por POST /api/sensores/{id}/leitura."""
    chaves_aceitas = (
        "seq",
        "valor",
        "valorLdr",
        "laserDetectado",
        "pulsoDetectado",
        "objetoDetectado",
        "pulsosNaJanela",
        "sensorOk",
        "vibracaoRmsG",
        "vibracaoPicoG",
        "gyroPicoDps",
        "ax",
        "ay",
        "az",
        "gx",
        "gy",
        "gz",
    )
    payload: dict[str, Any] = {}
    for chave in chaves_aceitas:
        if chave in dados_serial and dados_serial[chave] is not None:
            payload[chave] = dados_serial[chave]
    return payload


def _extrair_pulsos_item(payload: dict[str, Any]) -> int:
    pulsos_raw = payload.get("pulsosNaJanela")
    if pulsos_raw is not None:
        try:
            return max(0, int(pulsos_raw))
        except (TypeError, ValueError):
            pass
    return 1 if payload.get("pulsoDetectado") else 0


class FilaTelemetriaLocal:
    """
    Fila FIFO thread-safe em memória (capacidade limitada) que preserva integralmente
    cada leitura recebida — incluindo `seq`, eventos com `pulsos=0` (obstrução/laser/falha)
    e re-enfileiramento no topo em falhas transitórias de rede/servidor.
    """

    def __init__(self, max_itens: int = MAX_ITENS_FILA_LOCAL) -> None:
        self._max_itens = max(1, max_itens)
        self._cond = threading.Condition()
        self._fila: deque[tuple[dict[str, Any], dict[str, Any]]] = deque()

    def _preservar_pulsos_descartados(
        self,
        bruto_descartado: dict[str, Any],
        payload_descartado: dict[str, Any],
    ) -> None:
        pulsos_perdidos = _extrair_pulsos_item(payload_descartado)
        seq_desc = payload_descartado.get("seq", "-")
        log.warning(
            "fila_cheia capacidade=%d descartando_leitura seq=%s pulsos=%d",
            self._max_itens,
            seq_desc,
            pulsos_perdidos,
        )
        if pulsos_perdidos > 0 and self._fila:
            prox_bruto, prox_payload = self._fila[0]
            atual = _extrair_pulsos_item(prox_payload)
            combinado = min(MAX_PULSOS_POR_ENVIO, atual + pulsos_perdidos)
            prox_payload["pulsosNaJanela"] = combinado
            prox_payload["pulsoDetectado"] = True
            prox_bruto["pulsosNaJanela"] = combinado
            prox_bruto["pulsoDetectado"] = True

    def enfileirar(self, dados_serial: dict[str, Any], payload_api: dict[str, Any]) -> None:
        with self._cond:
            if len(self._fila) >= self._max_itens:
                descartado_bruto, descartado_payload = self._fila.popleft()
                self._preservar_pulsos_descartados(descartado_bruto, descartado_payload)
            self._fila.append((dict(dados_serial), dict(payload_api)))
            self._cond.notify()

    def consumir_proximo(
        self, timeout: float = 0.5, parar_event: Optional[threading.Event] = None
    ) -> Optional[tuple[dict[str, Any], dict[str, Any]]]:
        with self._cond:
            if not self._fila:
                self._cond.wait(timeout=timeout)
            if not self._fila or (parar_event is not None and parar_event.is_set()):
                return None
            return self._fila.popleft()

    def recolocar_na_frente(
        self, dados_serial: dict[str, Any], payload_api: dict[str, Any]
    ) -> None:
        with self._cond:
            if len(self._fila) >= self._max_itens:
                descartado_bruto, descartado_payload = self._fila.pop()
                self._preservar_pulsos_descartados(descartado_bruto, descartado_payload)
            self._fila.appendleft((dict(dados_serial), dict(payload_api)))
            self._cond.notify()

    def notificar(self) -> None:
        with self._cond:
            self._cond.notify_all()

    def pendentes(self) -> int:
        with self._cond:
            return len(self._fila)


class ClienteHttpKeepAlive:
    """
    Cliente HTTP/1.1 com reutilização de conexão TCP (Keep-Alive),
    evitando sobrecarga de handshake e exaustão de portas efêmeras no Windows.
    """

    def __init__(self, base_url: str, sensor_id: int, api_key: str, timeout: float = 3.0) -> None:
        parsed = urlparse(base_url)
        self._is_https = parsed.scheme.lower() == "https"
        self._host = parsed.hostname or "127.0.0.1"
        self._port = parsed.port or (443 if self._is_https else 80)
        self._path = f"{parsed.path.rstrip('/')}/api/sensores/{sensor_id}/leitura"
        self._url_display = f"{base_url.rstrip('/')}/api/sensores/{sensor_id}/leitura"
        self._api_key = api_key
        self._timeout = timeout
        self._conn: Optional[http.client.HTTPConnection] = None

    def _obter_conexao(self) -> http.client.HTTPConnection:
        if self._conn is None:
            cls = http.client.HTTPSConnection if self._is_https else http.client.HTTPConnection
            self._conn = cls(self._host, self._port, timeout=self._timeout)
        return self._conn

    def fechar(self) -> None:
        if self._conn is not None:
            try:
                self._conn.close()
            except Exception:
                pass
            self._conn = None

    def enviar(self, payload: dict[str, Any]) -> tuple[int, str]:
        corpo = json.dumps(payload).encode("utf-8")
        headers = {
            "Content-Type": "application/json",
            "X-API-Key": self._api_key,
            "Connection": "keep-alive",
        }
        for tentativa in range(2):
            try:
                conn = self._obter_conexao()
                conn.request("POST", self._path, body=corpo, headers=headers)
                resp = conn.getresponse()
                conteudo = resp.read().decode("utf-8", errors="replace")
                if resp.getheader("Connection", "").lower() == "close":
                    self.fechar()
                return resp.status, conteudo
            except (http.client.HTTPException, OSError) as e:
                self.fechar()
                if tentativa == 1:
                    return 0, f"Erro de conexão com {self._url_display}: {e}"
            except Exception as e:
                self.fechar()
                return 0, f"Erro inesperado ao enviar leitura: {e}"
        return 0, f"Falha de comunicação com {self._url_display}"


def enviar_leitura_http(
    base_url: str,
    sensor_id: int,
    api_key: str,
    payload: dict[str, Any],
    timeout: float = 3.0,
) -> tuple[int, str]:
    """Função utilitária compatível para envios pontuais."""
    cliente = ClienteHttpKeepAlive(base_url, sensor_id, api_key, timeout=timeout)
    try:
        return cliente.enviar(payload)
    finally:
        cliente.fechar()


def formatar_resumo_mpu(dados: dict[str, Any]) -> str:
    partes = []
    if "seq" in dados:
        partes.append(f"Seq={dados['seq']}")
    if "vibracaoRmsG" in dados:
        partes.append(f"VibRMS={dados['vibracaoRmsG']}g")
    if "gyroPicoDps" in dados:
        partes.append(f"Giro={dados['gyroPicoDps']}dps")
    if "valor" in dados:
        partes.append(f"Indice={dados['valor']}%")
    if "objetoDetectado" in dados:
        partes.append(f"IR={'PECA' if dados['objetoDetectado'] else 'LIVRE'}")
    if "pulsosNaJanela" in dados:
        partes.append(f"Pulsos={dados['pulsosNaJanela']}")
    if "valorLdr" in dados and "vibracaoRmsG" not in dados and "objetoDetectado" not in dados:
        partes.append(f"LDR={dados['valorLdr']}")
    if "laserDetectado" in dados and "vibracaoRmsG" not in dados and "objetoDetectado" not in dados:
        partes.append(f"Laser={'OK' if dados['laserDetectado'] else 'INTERROMPIDO'}")
    if "pulsoDetectado" in dados:
        partes.append(f"Mov={'SIM' if dados['pulsoDetectado'] else 'NAO'}")
    return " | ".join(partes)


def executar_ponte(
    porta: Optional[str],
    baud: int,
    base_url: str,
    sensor_id: int,
    api_key: str,
    mostrar_serial: bool,
    timeout_http: float,
) -> None:
    serial_mod, _ = importar_pyserial()
    fila = FilaTelemetriaLocal()
    cliente_http = ClienteHttpKeepAlive(
        base_url=base_url,
        sensor_id=sensor_id,
        api_key=api_key,
        timeout=timeout_http,
    )

    log.info("============================================================")
    log.info("  SDAE — Ponte USB (Serial) -> API REST Spring Boot")
    log.info("============================================================")
    log.info("  Porta USB : %s (%d baud)", porta or "Autodetecção dinâmica", baud)
    log.info("  Servidor  : %s/api/sensores/%d/leitura", base_url.rstrip("/"), sensor_id)
    log.info("  Modo      : Keep-Alive + Fila FIFO Local (%d itens)", MAX_ITENS_FILA_LOCAL)
    log.info("  Pressione Ctrl+C para encerrar.")
    log.info("============================================================")

    try:
        while True:
            # Redescobre porta USB a cada tentativa quando --port não foi fixado
            porta_alvo = porta or detectar_porta_automatica()
            if not porta_alvo:
                log.warning(
                    "usb_nao_detectado Conecte o Arduino/ESP32 (nova busca em 3s)..."
                )
                time.sleep(3)
                continue

            try:
                with serial_mod.Serial(
                    porta_alvo,
                    baudrate=baud,
                    timeout=0.2,
                    write_timeout=1.0,
                ) as ser:
                    log.info(
                        "usb_conectado porta=%s aguardando_leituras_sensor", porta_alvo
                    )
                    parar_worker = threading.Event()
                    lock_tx = threading.Lock()
                    comandos_tx: list[bytes] = []

                    ultimo_timeout_enviado: Optional[int] = None
                    ultimo_estado_enviado: Optional[str] = None
                    ultimo_resync_ts = 0.0
                    backoff_http = 0.5

                    def enfileirar_cmd(cmd: bytes) -> None:
                        with lock_tx:
                            if len(comandos_tx) < 32:
                                comandos_tx.append(cmd)

                    def trabalhador_http() -> None:
                        nonlocal ultimo_timeout_enviado, ultimo_estado_enviado
                        nonlocal ultimo_resync_ts, backoff_http
                        while not parar_worker.is_set():
                            item = fila.consumir_proximo(timeout=0.5, parar_event=parar_worker)
                            if item is None:
                                continue

                            dados_item, payload_item = item
                            status, resposta = cliente_http.enviar(payload_item)
                            resumo = formatar_resumo_mpu(dados_item)
                            seq_item = payload_item.get("seq", "-")

                            if 200 <= status < 300:
                                backoff_http = 0.5
                                estado = extrair_campo_resposta(resposta, "estadoEsteira")
                                risco = extrair_campo_resposta(resposta, "nivelRisco")
                                timeout_raw = extrair_campo_resposta(resposta, "stopTimeoutSeconds")

                                agora_mono = time.monotonic()
                                forcar_resync = (agora_mono - ultimo_resync_ts) >= INTERVALO_RESYNC_SEG

                                try:
                                    if timeout_raw not in (None, "?"):
                                        t_val = int(float(timeout_raw))
                                        if t_val >= 1 and (t_val != ultimo_timeout_enviado or forcar_resync):
                                            enfileirar_cmd(f"SDAE_TIMEOUT:{t_val}\n".encode("ascii"))
                                            ultimo_timeout_enviado = t_val
                                except (ValueError, TypeError):
                                    pass

                                if estado and estado != "?" and (estado != ultimo_estado_enviado or forcar_resync):
                                    enfileirar_cmd(f"SDAE_ESTADO:{estado}\n".encode("ascii"))
                                    ultimo_estado_enviado = estado

                                if forcar_resync:
                                    enfileirar_cmd(b"SDAE_PING\n")
                                    ultimo_resync_ts = agora_mono

                                log.info(
                                    "http_ok status=%d %s -> Esteira=%s Risco=%s pendentes=%d",
                                    status,
                                    resumo,
                                    estado,
                                    risco,
                                    fila.pendentes(),
                                )
                            elif status == 401:
                                log.error(
                                    "http_401 sensor_id=%d seq=%s Chave de API inválida. "
                                    "Confira a variável %s ou --api-key-file.",
                                    sensor_id,
                                    seq_item,
                                    ENV_VAR_API_KEY,
                                )
                            elif status == 404:
                                log.error(
                                    "http_404 sensor_id=%d seq=%s Sensor não encontrado no sistema.",
                                    sensor_id,
                                    seq_item,
                                )
                            elif status in (0, 429, 500, 502, 503, 504):
                                fila.recolocar_na_frente(dados_item, payload_item)
                                log.warning(
                                    "falha_transitoria status=%d seq=%s %s fila_pendente=%d retry_em=%.1fs detalhe=%s",
                                    status,
                                    seq_item,
                                    resumo,
                                    fila.pendentes(),
                                    backoff_http,
                                    resposta[:160],
                                )
                                parar_worker.wait(timeout=backoff_http)
                                backoff_http = min(backoff_http * 2.0, 5.0)
                            else:
                                log.error(
                                    "falha_http status=%d seq=%s %s resposta=%s",
                                    status,
                                    seq_item,
                                    resumo,
                                    resposta[:200],
                                )

                    worker = threading.Thread(target=trabalhador_http, daemon=True)
                    worker.start()

                    try:
                        while True:
                            with lock_tx:
                                pendentes_tx = list(comandos_tx)
                                comandos_tx.clear()
                            for cmd_bytes in pendentes_tx:
                                ser.write(cmd_bytes)

                            linha_bytes = ser.readline()
                            if not linha_bytes:
                                continue
                            linha = linha_bytes.decode("utf-8", errors="replace").strip()
                            if not linha:
                                continue

                            dados = extrair_payload_serial(linha)
                            if dados is None:
                                if mostrar_serial:
                                    log.info("[SERIAL] %s", linha)
                                continue

                            payload_api = montar_payload_api(dados)
                            if not payload_api:
                                log.warning("payload_vazio_ignorado linha=%r", linha[:120])
                                continue

                            fila.enfileirar(dados, payload_api)
                    finally:
                        parar_worker.set()
                        fila.notificar()
                        worker.join(timeout=2.0)

            except serial_mod.SerialException as e:
                log.warning(
                    "usb_desconectado porta=%s erro=%s reconexao_em=2s pendentes=%d",
                    porta_alvo,
                    e,
                    fila.pendentes(),
                )
                time.sleep(2)
    except KeyboardInterrupt:
        log.info("ponte_encerrada_usuario pendentes=%d", fila.pendentes())
    finally:
        cliente_http.fechar()


def extrair_campo_resposta(resposta_json: str, campo: str) -> str:
    try:
        obj = json.loads(resposta_json)
        if isinstance(obj, dict) and campo in obj:
            return str(obj[campo])
    except json.JSONDecodeError:
        pass
    return "?"


def hora_atual() -> str:
    return datetime.now().strftime("%H:%M:%S")


def criar_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        allow_abbrev=False,
        description="Ponte USB Serial (Arduino Uno / ESP32 + HW-201 / MPU-6050) para a API do SDAE."
    )
    parser.add_argument(
        "--list-ports",
        action="store_true",
        help="Lista todas as portas seriais (COM / /dev/ttyUSB*) disponíveis e sai.",
    )
    parser.add_argument(
        "--port",
        help="Porta serial (ex.: COM3 no Windows ou /dev/ttyUSB0 no Linux). "
             "Pode ser definida via SDAE_PORT; se omitida, detecta automaticamente.",
    )
    parser.add_argument(
        "--baud",
        type=int,
        default=115200,
        help="Velocidade da porta serial em baud (padrão: 115200).",
    )
    parser.add_argument(
        "--url",
        default=None,
        help="URL base do servidor Spring Boot (padrão: SDAE_URL ou http://127.0.0.1:8080). "
             "Use 127.0.0.1 em vez de localhost no Windows para evitar atraso de IPv6.",
    )
    parser.add_argument(
        "--sensor-id",
        type=int,
        help="ID do sensor cadastrado no SDAE (ou defina SDAE_SENSOR_ID no ambiente/.env.usb).",
    )
    parser.add_argument(
        "--api-key-file",
        help="Caminho para arquivo com a X-API-Key do sensor (alternativa à env var SDAE_API_KEY).",
    )
    parser.add_argument(
        "--env-file",
        help="Caminho alternativo para arquivo .env.usb (padrão: .env.usb na raiz ou esp32/ponte_usb/.env.usb).",
    )
    parser.add_argument(
        "--mostrar-serial",
        action="store_true",
        help="Também imprime no terminal as linhas de log de texto enviadas pela placa.",
    )
    parser.add_argument(
        "--timeout",
        type=float,
        default=3.0,
        help="Timeout das requisições HTTP em segundos (padrão: 3.0).",
    )
    return parser


def resolver_sensor_id(sensor_id_cli: Optional[int]) -> Optional[int]:
    if sensor_id_cli is not None:
        return sensor_id_cli
    raw = os.environ.get("SDAE_SENSOR_ID", "").strip()
    if not raw:
        return None
    try:
        val = int(raw)
        return val if val > 0 else None
    except ValueError:
        return None


def main() -> None:
    parser = criar_parser()
    args = parser.parse_args()

    if args.list_ports:
        listar_portas()
        return

    try:
        env_carregado = carregar_env_usb(args.env_file)
        if env_carregado:
            log.info("config_usb_carregada arquivo=%s", env_carregado)
    except (FileNotFoundError, OSError) as exc:
        log.error("%s", exc)
        sys.exit(2)

    sensor_id = resolver_sensor_id(args.sensor_id)
    if not sensor_id:
        parser.error(
            "Informe --sensor-id ou defina SDAE_SENSOR_ID no ambiente/.env.usb "
            "(ou use --list-ports para listar as portas)."
        )

    try:
        api_key = obter_api_key(args.api_key_file)
    except (FileNotFoundError, ValueError, OSError) as exc:
        log.error("%s", exc)
        sys.exit(2)

    porta = args.port or os.environ.get("SDAE_PORT", "").strip() or None
    base_url = args.url or os.environ.get("SDAE_URL", "").strip() or "http://127.0.0.1:8080"

    executar_ponte(
        porta=porta,
        baud=args.baud,
        base_url=base_url,
        sensor_id=sensor_id,
        api_key=api_key,
        mostrar_serial=args.mostrar_serial,
        timeout_http=args.timeout,
    )


if __name__ == "__main__":
    main()
