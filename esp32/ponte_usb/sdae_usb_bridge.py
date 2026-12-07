#!/usr/bin/env python3
"""
Ponte USB (Serial) -> HTTP resiliente para o sistema SDAE.

Lê as linhas "SDAE_JSON:{...}" enviadas pelo Arduino Uno/Nano ou ESP32
(sensor HW-201 IR / MPU-6050) pelo cabo USB e encaminha via HTTP POST
(com Keep-Alive e zero perda de contagem) para a API do Spring Boot:
    POST http://<host>:<port>/api/sensores/<sensor_id>/leitura
    Header: X-API-Key: <api_key>

Dependência única:
    pip install pyserial

Exemplos de uso:
    python sdae_usb_bridge.py --list-ports
    python sdae_usb_bridge.py --port COM3 --sensor-id 1 --api-key SUA_CHAVE
    python sdae_usb_bridge.py --sensor-id 1 --api-key SUA_CHAVE   # autodetecta porta USB
"""

from __future__ import annotations

import argparse
import http.client
import json
import sys
import threading
import time
from datetime import datetime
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


def importar_pyserial():
    try:
        import serial  # type: ignore
        from serial.tools import list_ports  # type: ignore
        return serial, list_ports
    except ImportError:
        print(
            "[ERRO] Biblioteca 'pyserial' não encontrada.\n"
            "Instale com:\n"
            "    pip install pyserial\n",
            file=sys.stderr,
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


def extrair_payload_serial(linha: str) -> Optional[dict[str, Any]]:
    """Extrai o dicionário JSON de uma linha começando com 'SDAE_JSON:'."""
    texto = linha.strip()
    if not texto.startswith(PREFIXO_JSON):
        return None
    bruto = texto[len(PREFIXO_JSON):].strip()
    try:
        dados = json.loads(bruto)
    except json.JSONDecodeError:
        return None
    return dados if isinstance(dados, dict) else None


def montar_payload_api(dados_serial: dict[str, Any]) -> dict[str, Any]:
    """Monta o corpo JSON completo aceito por POST /api/sensores/{id}/leitura."""
    chaves_aceitas = (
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


class EstadoTelemetriaAcumulada:
    """
    Buffer thread-safe com coalescing de heartbeats e preservação estrita de pulsos:
    mesmo se o servidor ficar lento ou cair temporariamente, os pulsos são acumulados
    e entregues integralmente assim que a API responder HTTP 2xx.
    """

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._disponivel = threading.Event()
        self._pulsos_pendentes = 0
        self._ultimo_bruto: Optional[dict[str, Any]] = None
        self._ultimo_payload: Optional[dict[str, Any]] = None

    def registrar(self, dados_serial: dict[str, Any], payload_api: dict[str, Any]) -> None:
        with self._lock:
            pulsos_raw = payload_api.get("pulsosNaJanela")
            if pulsos_raw is not None:
                try:
                    pulsos = max(0, int(pulsos_raw))
                except (TypeError, ValueError):
                    pulsos = 1 if payload_api.get("pulsoDetectado") else 0
            else:
                pulsos = 1 if payload_api.get("pulsoDetectado") else 0

            self._pulsos_pendentes += pulsos
            self._ultimo_bruto = dict(dados_serial)
            self._ultimo_payload = dict(payload_api)
            self._disponivel.set()

    def consumir_snapshot(
        self, timeout: float = 0.5
    ) -> Optional[tuple[dict[str, Any], dict[str, Any], int]]:
        if not self._disponivel.wait(timeout=timeout):
            return None
        with self._lock:
            self._disponivel.clear()
            if self._ultimo_payload is None or self._ultimo_bruto is None:
                return None

            pulsos_envio = self._pulsos_pendentes
            payload = dict(self._ultimo_payload)
            bruto = dict(self._ultimo_bruto)

            # Preserva pulsos acumulados no payload de saída (cap por envio alinhado ao backend)
            pulsos_neste_envio = min(pulsos_envio, 500)
            self._pulsos_pendentes -= pulsos_neste_envio
            if self._pulsos_pendentes > 0:
                self._disponivel.set()

            if "pulsosNaJanela" in payload or pulsos_neste_envio > 0:
                payload["pulsosNaJanela"] = pulsos_neste_envio
                bruto["pulsosNaJanela"] = pulsos_neste_envio
            if pulsos_neste_envio > 0:
                payload["pulsoDetectado"] = True
                bruto["pulsoDetectado"] = True

            return bruto, payload, pulsos_neste_envio

    def restaurar_pulsos(self, pulsos: int) -> None:
        """Devolve pulsos ao acumulador quando ocorre erro transitório de rede/servidor."""
        if pulsos <= 0:
            return
        with self._lock:
            self._pulsos_pendentes += pulsos
            self._disponivel.set()

    def pendentes(self) -> int:
        with self._lock:
            return self._pulsos_pendentes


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
    acumulador = EstadoTelemetriaAcumulada()
    cliente_http = ClienteHttpKeepAlive(
        base_url=base_url,
        sensor_id=sensor_id,
        api_key=api_key,
        timeout=timeout_http,
    )

    print("============================================================")
    print("  SDAE — Ponte USB (Serial) -> API REST Spring Boot")
    print("============================================================")
    print(f"  Porta USB : {porta or 'Autodetecção dinâmica'} ({baud} baud)")
    print(f"  Servidor  : {base_url.rstrip('/')}/api/sensores/{sensor_id}/leitura")
    print("  Modo      : Keep-Alive + Acúmulo de Pulsos (Zero Perda)")
    print("  Pressione Ctrl+C para encerrar.")
    print("============================================================\n")

    try:
        while True:
            # Redescobre porta USB a cada tentativa quando --port não foi fixado
            porta_alvo = porta or detectar_porta_automatica()
            if not porta_alvo:
                print(
                    f"[{hora_atual()}] Nenhuma placa USB detectada. "
                    "Conecte o Arduino/ESP32 (nova busca em 3s)..."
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
                    print(
                        f"[{hora_atual()}] Conectado à porta {porta_alvo}. "
                        "Aguardando leituras do sensor (HW-201)..."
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
                            snap = acumulador.consumir_snapshot(timeout=0.5)
                            if snap is None:
                                continue

                            dados_item, payload_item, pulsos_enviados = snap
                            status, resposta = cliente_http.enviar(payload_item)
                            resumo = formatar_resumo_mpu(dados_item)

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

                                print(
                                    f"[{hora_atual()}] OK ({status}) | {resumo} -> "
                                    f"Esteira={estado} | Risco={risco}"
                                )
                            elif status == 401:
                                print(
                                    f"[{hora_atual()}] ERRO 401 (Chave de API inválida para o sensor {sensor_id}). "
                                    "Confira o parâmetro --api-key."
                                )
                            elif status == 404:
                                print(
                                    f"[{hora_atual()}] ERRO 404 (Sensor ID {sensor_id} não encontrado no sistema)."
                                )
                            elif status in (0, 429, 500, 502, 503, 504):
                                # Erro transitório: devolve pulsos para zero perda e aguarda backoff
                                acumulador.restaurar_pulsos(pulsos_enviados)
                                print(
                                    f"[{hora_atual()}] FALHA TRANSITÓRIA HTTP ({status}) | {resumo} | "
                                    f"Pulsos preservados={acumulador.pendentes()} -> retry em {backoff_http:.1f}s"
                                )
                                parar_worker.wait(timeout=backoff_http)
                                backoff_http = min(backoff_http * 2.0, 5.0)
                            else:
                                print(f"[{hora_atual()}] FALHA HTTP ({status}) | {resumo} -> {resposta}")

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
                                    print(f"  [SERIAL] {linha}")
                                continue

                            payload_api = montar_payload_api(dados)
                            if not payload_api:
                                continue

                            acumulador.registrar(dados, payload_api)
                    finally:
                        parar_worker.set()
                        worker.join(timeout=2.0)

            except serial_mod.SerialException as e:
                print(
                    f"[{hora_atual()}] Conexão USB perdida em {porta_alvo} ({e}). "
                    "Tentando reconectar em 2s..."
                )
                time.sleep(2)
    except KeyboardInterrupt:
        print("\n[INFO] Ponte USB encerrada pelo usuário.")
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
        description="Ponte USB Serial (Arduino Uno / ESP32 + HW-201 / MPU-6050) para a API do SDAE."
    )
    parser.add_argument(
        "--list-ports",
        action="store_true",
        help="Lista todas as portas seriais (COM / /dev/ttyUSB*) disponíveis e sai.",
    )
    parser.add_argument(
        "--port",
        help="Porta serial (ex.: COM3 no Windows ou /dev/ttyUSB0 no Linux). Se omitida, detecta automaticamente.",
    )
    parser.add_argument(
        "--baud",
        type=int,
        default=115200,
        help="Velocidade da porta serial em baud (padrão: 115200).",
    )
    parser.add_argument(
        "--url",
        default="http://127.0.0.1:8080",
        help="URL base do servidor Spring Boot (padrão: http://127.0.0.1:8080). "
             "Use 127.0.0.1 em vez de localhost no Windows para evitar atraso de IPv6.",
    )
    parser.add_argument(
        "--sensor-id",
        type=int,
        help="ID do sensor cadastrado no SDAE (ex.: 1).",
    )
    parser.add_argument(
        "--api-key",
        help="Chave de API (X-API-Key) do sensor, visível na tela /sensores/editar/{id}.",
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


def main() -> None:
    parser = criar_parser()
    args = parser.parse_args()

    if args.list_ports:
        listar_portas()
        return

    if not args.sensor_id or not args.api_key:
        parser.error("Informe --sensor-id e --api-key (ou use --list-ports para listar as portas).")

    executar_ponte(
        porta=args.port,
        baud=args.baud,
        base_url=args.url,
        sensor_id=args.sensor_id,
        api_key=args.api_key,
        mostrar_serial=args.mostrar_serial,
        timeout_http=args.timeout,
    )


if __name__ == "__main__":
    main()
