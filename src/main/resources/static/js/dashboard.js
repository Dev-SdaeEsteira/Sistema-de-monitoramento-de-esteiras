/**
 * dashboard.js — SDAE Real-Time Telemetry & Monitoring
 * Atualização contínua via polling inteligente (2s) consumindo MySQL.
 */

let periodoAtual = '15m';
let ldrHistorico = [];
let ultimoAlertaCriticoDispensado = null;
let alertaCriticoAtualChave = null;
let pollingTimer = null;
let falhasConsecutivas = 0;

function dispensarRibbon() {
  const ribbon = document.getElementById('ribbon');
  if (ribbon) ribbon.classList.remove('on');
  ultimoAlertaCriticoDispensado = alertaCriticoAtualChave;
}

function atualizarIndicadorConexao(online, detalhe = '') {
  let badge = document.getElementById('sdaeConnStatus');
  if (!badge) {
    badge = document.createElement('div');
    badge.id = 'sdaeConnStatus';
    badge.style.cssText = 'position:fixed;bottom:14px;right:16px;z-index:999;padding:6px 12px;border-radius:20px;font-family:var(--font-mono);font-size:11px;font-weight:600;box-shadow:0 2px 8px rgba(0,0,0,.12);transition:all .2s;';
    document.body.appendChild(badge);
  }
  if (online) {
    const hora = new Date().toLocaleTimeString('pt-BR');
    badge.style.background = '#ECFDF5';
    badge.style.color = '#047857';
    badge.style.border = '1px solid #A7F3D0';
    badge.textContent = `● Conectado · Sync ${hora}`;
  } else {
    badge.style.background = '#FEF2F2';
    badge.style.color = '#B91C1C';
    badge.style.border = '1px solid #FECACA';
    badge.textContent = `⚠ Reconectando ao servidor${detalhe ? ' (' + detalhe + ')' : ''}...`;
  }
}

async function fetchJsonComTimeout(url, timeoutMs = 4000) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      credentials: 'same-origin',
      cache: 'no-store',
      signal: controller.signal
    });
    if (res.status === 401 || res.redirected) {
      window.location.replace('/login');
      return null;
    }
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const ct = res.headers.get('content-type') || '';
    if (!ct.includes('application/json')) throw new Error('Resposta não-JSON');
    return await res.json();
  } finally {
    clearTimeout(timer);
  }
}

function aplicarDadosDashboard(data) {
  // 1. Atualizar KPIs (Req. 16)
  setEl('kFuncionando', data.esteirasFuncionando ?? 0);
  setEl('kParadas',     data.esteirasParadas ?? 0);
  setEl('kOffline',     data.esteirasOffline ?? 0);
  setEl('kSensores',    data.totalSensores ?? 0);
  setEl('kAlert',       data.totalAlertas ?? 0);

  // 2. Atualizar Gauge de Risco
  const risco = data.nivelRiscoAtual ?? 0;
  setGauge(risco);

  // 3. Atualizar Cards das Esteiras (Req. 17)
  if (data.esteiras) {
    atualizarCardsEsteiras(data.esteiras);
    atualizarTabelaEsteiras(data.esteiras);
    atualizarAnimacaoPrincipal(data.esteiras);
  }

  // 4. Atualizar Tabela de Eventos (Req. 20)
  if (data.ultimosEventos) {
    atualizarTabelaEventos(data.ultimosEventos);
  }

  // 5. Atualizar Alertas
  if (data.ultimosAlertas) {
    atualizarAlertas(data.ultimosAlertas);
  }
}

async function carregarDashboard() {
  const data = await fetchJsonComTimeout('/api/dashboard', 4000);
  if (data) aplicarDadosDashboard(data);
  return data;
}

function atualizarCardsEsteiras(esteiras) {
  const container = document.getElementById('esteirasCardsContainer');
  if (!container) return;

  if (esteiras.length === 0) {
    const podeGerenciar = container.dataset.canManage === 'true';
    container.innerHTML = podeGerenciar
      ? '<div style="padding:20px;text-align:center;color:#64748B;font-size:13px;">Nenhuma esteira cadastrada.<br><a href="/esteiras/nova" style="color:#2563EB;font-weight:600;">Cadastrar esteira →</a></div>'
      : '<div style="padding:20px;text-align:center;color:#64748B;font-size:13px;">Nenhuma esteira cadastrada no momento.</div>';
    return;
  }

  let html = '';
  esteiras.forEach(e => {
    const estado = e.estado || 'STOPPED';
    let chipClass = 'chip-stop';
    let statusLabel = '🔴 Parada';
    let cardBorder = 'stopped';

    if (estado === 'RUNNING') {
      chipClass = 'chip-ok';
      statusLabel = '🟢 Funcionando';
      cardBorder = 'running';
    } else if (estado === 'OFFLINE') {
      chipClass = 'chip-off';
      statusLabel = '⚫ Offline';
      cardBorder = 'offline';
    } else if (estado === 'MAINTENANCE') {
      chipClass = 'chip-maint';
      statusLabel = '🟡 Manutenção';
      cardBorder = 'maintenance';
    } else if (estado === 'ERROR') {
      chipClass = 'chip-stop';
      statusLabel = '⚠ Erro';
      cardBorder = 'stopped';
    }

    const tempoLabel = estado === 'STOPPED' ? 'Parada há:' : (estado === 'RUNNING' ? 'Operando há:' : 'Tempo:');
    const tempoVal = estado === 'STOPPED' ? (e.tempoParadoFormatado || '00:00:00') : (e.tempoFuncionandoFormatado || '00:00:00');
    const isMpu = Boolean(e.sensorMpu6050);
    const isHw201 = Boolean(e.sensorHw201);
    const metricaLabel = isMpu ? 'Vibração / Giro' : (isHw201 ? 'Peças / Pulsos' : 'LDR Atual');
    const metricaVal = isMpu
      ? `${e.sensorVibracaoRms != null ? Number(e.sensorVibracaoRms).toFixed(3) : '0.000'}g · ${e.sensorVelocidadeAngular != null ? Number(e.sensorVelocidadeAngular).toFixed(1) : '0.0'}°/s`
      : (isHw201 ? `${e.sensorPulsos ?? 0} un.` : (e.sensorValorLdr ?? '—'));

    html += `
      <div class="esteira-card ${cardBorder}">
        <div class="ec-head">
          <div>
            <div class="ec-title">${escapeHtml(e.nome)}</div>
            <div class="ec-loc">${escapeHtml(e.localizacao)}</div>
          </div>
          <div>
            <span class="chip ${chipClass}">${statusLabel}</span>
          </div>
        </div>
        <div class="ec-grid">
          <div class="ec-item">
            <span class="ec-item-lbl">Sensor</span>
            <span class="ec-item-val">${escapeHtml(e.sensorNome || '—')}</span>
          </div>
          <div class="ec-item">
            <span class="ec-item-lbl">${metricaLabel}</span>
            <span class="ec-item-val">${metricaVal}</span>
          </div>
          <div class="ec-item">
            <span class="ec-item-lbl">${isMpu ? 'Último Mov.' : (isHw201 ? 'Última Peça' : 'Último Pulso')}</span>
            <span class="ec-item-val">${escapeHtml(e.ultimoPulsoTexto || '—')}</span>
          </div>
          <div class="ec-item">
            <span class="ec-item-lbl">Última Com.</span>
            <span class="ec-item-val">${escapeHtml(e.ultimaComunicacaoTexto || '—')}</span>
          </div>
          <div class="ec-item" style="grid-column: 1 / -1;">
            <span class="ec-item-lbl">${tempoLabel}</span>
            <span class="ec-item-val">${tempoVal}</span>
          </div>
        </div>
        <div style="margin-top:10px;text-align:right;">
          <a href="/esteiras/detalhe/${e.id}" style="font-size:12px;color:#2563EB;text-decoration:none;font-weight:600;">Ver detalhes →</a>
        </div>
      </div>
    `;
  });

  container.innerHTML = html;
}

function atualizarTabelaEsteiras(esteiras) {
  const tbody = document.getElementById('tbEsteirasBody');
  if (!tbody) return;

  if (esteiras.length === 0) {
    tbody.innerHTML = '<tr><td colspan="7" style="text-align:center;padding:16px;color:#64748B;">Nenhuma esteira monitorada.</td></tr>';
    return;
  }

  let html = '';
  esteiras.forEach(e => {
    let chip = '<span class="chip chip-stop">🔴 Parada</span>';
    if (e.estado === 'RUNNING') chip = '<span class="chip chip-ok">🟢 Funcionando</span>';
    else if (e.estado === 'OFFLINE') chip = '<span class="chip chip-off">⚫ Offline</span>';
    else if (e.estado === 'MAINTENANCE') chip = '<span class="chip chip-maint">🟡 Manutenção</span>';
    else if (e.estado === 'ERROR') chip = '<span class="chip chip-stop">⚠ Erro</span>';

    const isMpu = Boolean(e.sensorMpu6050);
    const isHw201 = Boolean(e.sensorHw201);
    const telemetriaTxt = isMpu
      ? `${e.sensorVibracaoRms != null ? Number(e.sensorVibracaoRms).toFixed(3) : '0.000'}g / ${e.sensorVelocidadeAngular != null ? Number(e.sensorVelocidadeAngular).toFixed(1) : '0.0'}°/s`
      : (isHw201 ? `${e.sensorPulsos ?? 0} peças` : (e.sensorValorLdr ?? '—'));

    let sinalTxt;
    if (!e.sensorId) {
      sinalTxt = '<span style="color:#64748B;">Sem sensor</span>';
    } else if (e.sensorNuncaConectou) {
      sinalTxt = '<span style="color:#64748B;font-weight:600;">Aguardando</span>';
    } else if (isMpu) {
      sinalTxt = e.sensorLaser
        ? '<span style="color:#059669;font-weight:600;">MPU OK</span>'
        : '<span style="color:#DC2626;font-weight:600;">Falha I2C</span>';
    } else if (isHw201) {
      sinalTxt = e.sensorObjetoDetectado
        ? '<span style="color:#2563EB;font-weight:600;">Peça Detectada</span>'
        : '<span style="color:#059669;font-weight:600;">Livre (IR OK)</span>';
    } else {
      sinalTxt = e.sensorLaser
        ? '<span style="color:#059669;font-weight:600;">Detectado</span>'
        : '<span style="color:#DC2626;font-weight:600;">Interrompido</span>';
    }

    html += `
      <tr>
        <td style="font-weight:600;">${escapeHtml(e.nome)}</td>
        <td>${escapeHtml(e.sensorNome || '—')}</td>
        <td>${chip}</td>
        <td style="text-align:right;font-weight:700;">${telemetriaTxt}</td>
        <td>${sinalTxt}</td>
        <td>${escapeHtml(e.ultimoPulsoTexto || '—')}</td>
        <td>${escapeHtml(e.ultimaComunicacaoTexto || '—')}</td>
      </tr>
    `;
  });

  tbody.innerHTML = html;
}

function atualizarAnimacaoPrincipal(esteiras) {
  const btrack = document.getElementById('mainBeltTrack');
  const chip   = document.getElementById('mainBeltStatusChip');
  const sub    = document.getElementById('beltSubText');
  const beam   = document.getElementById('laserBeamStatus');
  const title  = document.getElementById('beltCardTitle');
  const hwPin  = document.getElementById('beltHwPin');
  const modeTx = document.getElementById('beltModeText');

  if (!esteiras || esteiras.length === 0) {
    if (btrack) btrack.classList.add('halt');
    if (chip) {
      chip.className = 'chip chip-off';
      chip.textContent = 'Aguardando cadastro';
    }
    if (sub) sub.textContent = 'Nenhuma esteira cadastrada';
    if (beam) beam.textContent = 'Sensor: Aguardando cadastro';
    return;
  }

  const algumRodando = esteiras.some(e => e.estado === 'RUNNING');
  const principal = esteiras.find(e => e.sensorConectado) || esteiras[0];
  const usaHw201 = Boolean(principal.sensorHw201) || (!principal.sensorMpu6050 && esteiras.some(e => e.sensorHw201));
  const usaMpu = Boolean(principal.sensorMpu6050) || (!usaHw201 && esteiras.some(e => e.sensorMpu6050));

  if (btrack) {
    if (algumRodando) btrack.classList.remove('halt');
    else btrack.classList.add('halt');
  }

  if (chip) {
    if (algumRodando) {
      chip.className = 'chip chip-ok';
      chip.textContent = '🟢 Operando';
    } else {
      chip.className = 'chip chip-stop';
      chip.textContent = '🔴 Parada';
    }
  }

  if (sub) {
    sub.textContent = `${principal.nome} (${principal.estadoDescricao || principal.estado})`;
  }

  if (usaHw201) {
    const eIr = esteiras.find(e => e.sensorHw201 && e.sensorConectado) || esteiras.find(e => e.sensorHw201) || principal;
    const estadoIr = eIr.sensorNuncaConectou ? 'Aguardando' : (eIr.sensorObjetoDetectado ? 'Peça Detectada' : 'Caminho Livre');
    if (title) title.textContent = 'Monitoramento Físico: HW-201 (Infravermelho IR)';
    if (hwPin) hwPin.textContent = 'Arduino Uno · Pino D2 (HW-201 IR)';
    if (beam) beam.textContent = `HW-201 IR: ${estadoIr} | Peças: ${eIr.sensorPulsos ?? 0}`;
    if (modeTx) modeTx.textContent = 'Modo: Detecção de Passagem IR';
  } else if (usaMpu) {
    const eMpu = esteiras.find(e => e.sensorMpu6050) || principal;
    const vib = eMpu.sensorVibracaoRms != null ? Number(eMpu.sensorVibracaoRms).toFixed(3) : '0.000';
    const giro = eMpu.sensorVelocidadeAngular != null ? Number(eMpu.sensorVelocidadeAngular).toFixed(1) : '0.0';
    if (title) title.textContent = 'Monitoramento Físico: MPU-6050 (Acelerômetro + Giroscópio)';
    if (hwPin) hwPin.textContent = 'ESP32 I2C: GPIO 21 (SDA) / GPIO 22 (SCL)';
    if (beam) beam.textContent = `MPU-6050: Vib ${vib}g | Giro ${giro}°/s`;
    if (modeTx) modeTx.textContent = 'Modo: Vibração e Velocidade Angular';
  } else {
    const algumComLaser = esteiras.some(e => e.sensorLaser);
    if (title) title.textContent = 'Monitoramento Físico: Laser + LDR';
    if (hwPin) hwPin.textContent = 'ESP32 ADC: GPIO 34 (LDR)';
    if (beam) beam.textContent = algumComLaser ? 'Laser: Feixe Detectado' : 'Laser: Feixe Interrompido';
    if (modeTx) modeTx.textContent = 'Modo: Detecção de Feixe e Pulsos';
  }
}

function atualizarTabelaEventos(eventos) {
  const tbody = document.getElementById('tbEventosBody');
  const count = document.getElementById('eventosCountBadge');
  if (count) count.textContent = `${eventos.length} registros`;
  if (!tbody) return;

  if (eventos.length === 0) {
    tbody.innerHTML = '<tr><td colspan="6" style="text-align:center;padding:16px;color:#64748B;">Nenhum evento registrado no banco.</td></tr>';
    return;
  }

  let html = '';
  eventos.forEach(ev => {
    const dt = ev.dataHoraInicio ? new Date(ev.dataHoraInicio).toLocaleTimeString('pt-BR') : '—';
    const duracao = ev.duracaoFormatada || '—';

    html += `
      <tr>
        <td>${dt}</td>
        <td style="font-weight:600;">${escapeHtml(ev.esteiraNome || '—')}</td>
        <td><span style="font-weight:600;color:#2563EB;">${escapeHtml(ev.tipoEvento || '—')}</span></td>
        <td>${escapeHtml(ev.estadoAnterior || '—')}</td>
        <td>${escapeHtml(ev.novoEstado || '—')}</td>
        <td>${escapeHtml(duracao)}</td>
      </tr>
    `;
  });

  tbody.innerHTML = html;
}

function atualizarAlertas(alertas) {
  const tbody = document.getElementById('tbAlertasBody');
  const ribbon = document.getElementById('ribbon');
  const ribbonMsg = document.getElementById('ribbonMsg');
  const badge = document.getElementById('alertasCountBadge');
  if (badge) badge.textContent = `${alertas.length} alerta(s)`;
  if (!tbody) return;

  if (alertas.length === 0) {
    tbody.innerHTML = '<tr><td style="text-align:center;padding:16px;color:#64748B;">Nenhum alerta ativo.</td></tr>';
    alertaCriticoAtualChave = null;
    if (ribbon) ribbon.classList.remove('on');
    return;
  }

  // Verifica se o mais recente é crítico e ainda não foi dispensado pelo usuário
  const maisRecente = alertas[0];
  if (ribbon && ribbonMsg && maisRecente.nivelRisco === 'CRITICO') {
    const chave = `${maisRecente.id ?? ''}|${maisRecente.dataHora ?? ''}|${maisRecente.mensagem ?? ''}`;
    alertaCriticoAtualChave = chave;
    if (chave !== ultimoAlertaCriticoDispensado) {
      ribbonMsg.textContent = maisRecente.mensagem;
      ribbon.classList.add('on');
    }
  } else if (ribbon) {
    alertaCriticoAtualChave = null;
    ribbon.classList.remove('on');
  }

  let html = '';
  alertas.forEach(a => {
    const hora = a.dataHora ? new Date(a.dataHora).toLocaleTimeString('pt-BR') : '—';
    const cor = a.nivelRisco === 'CRITICO' ? '#DC2626' : (a.nivelRisco === 'ATENCAO' ? '#D97706' : '#059669');
    html += `
      <tr>
        <td style="white-space:nowrap;color:#64748B;">${hora}</td>
        <td style="color:${cor};font-weight:500;">${escapeHtml(a.mensagem)}</td>
      </tr>
    `;
  });

  tbody.innerHTML = html;
}

// ── GAUGE ─────────────────────────────────────────────────────────
function setGauge(v) {
  const circ = 2 * Math.PI * 60;
  const arc  = document.getElementById('garc');
  if (!arc) return;
  arc.style.strokeDashoffset = circ - (v / 100) * circ;
  setEl('gnum', Math.round(v));
  if (v >= 70) {
    arc.style.stroke = '#EF4444';
  } else if (v >= 35) {
    arc.style.stroke = '#F59E0B';
  } else {
    arc.style.stroke = '#2563EB';
  }
}

// ── GRÁFICO HISTÓRICO LDR × TEMPO (Req. 21) ───────────────────────
async function carregarGraficoLdr() {
  const dados = await fetchJsonComTimeout(
    `/api/dashboard/grafico-telemetria?periodo=${encodeURIComponent(periodoAtual)}`,
    4000
  );
  if (dados) {
    ldrHistorico = dados;
    desenharGraficoLdr();
  }
  return dados;
}

function mudarPeriodoGrafico(p, btn) {
  periodoAtual = p;
  document.querySelectorAll('.btn-period').forEach(b => b.classList.remove('active'));
  if (btn) btn.classList.add('active');
  carregarGraficoLdr().catch(err => console.warn('Erro ao trocar período do gráfico:', err));
}

function desenharGraficoLdr() {
  const cvs = document.getElementById('mc');
  if (!cvs) return;
  const ctx = cvs.getContext('2d');
  const w = cvs.offsetWidth || 260;
  const h = 100;
  cvs.width = w;
  cvs.height = h;
  ctx.clearRect(0, 0, w, h);

  if (!ldrHistorico || ldrHistorico.length === 0) {
    setEl('ldrMin', '--');
    setEl('ldrMax', '--');
    setEl('ldrCur', '--');
    ctx.fillStyle = '#64748B';
    ctx.font = '12px IBM Plex Mono, monospace';
    ctx.textAlign = 'center';
    ctx.fillText('Aguardando telemetria...', w / 2, h / 2);
    return;
  }

  const usaMpu = ldrHistorico.some(d => d.temDadosMpu6050);
  const usaHw201 = !usaMpu && ldrHistorico.some(d => d.sensorHw201);
  const valores = usaMpu
    ? ldrHistorico.map(d => Number(d.vibracaoRms ?? 0))
    : (usaHw201
      ? ldrHistorico.map(d => (d.pulso ? 1 : (d.objetoDetectado ? 0.5 : 0)))
      : ldrHistorico.map(d => Number(d.valorLdr ?? 0)));

  const min = Math.min(...valores);
  const max = Math.max(...valores);
  const cur = valores[valores.length - 1];

  if (usaMpu) {
    setEl('chartCardTitle', 'Vibração MPU-6050 × Tempo');
    setEl('lblMin', 'Vib Mín');
    setEl('lblMax', 'Vib Máx');
    setEl('ldrMin', `${min.toFixed(3)}g`);
    setEl('ldrMax', `${max.toFixed(3)}g`);
    setEl('ldrCur', `${cur.toFixed(3)}g`);
  } else if (usaHw201) {
    const totalPulsosJanela = ldrHistorico.reduce((acc, d) => acc + (d.pulsosNaJanela != null ? Number(d.pulsosNaJanela) : (d.pulso ? 1 : 0)), 0);
    const totalObstrucoes = ldrHistorico.filter(d => !d.pulso && d.objetoDetectado).length;
    const ultimo = ldrHistorico[ldrHistorico.length - 1];
    const estadoAtualIr = ultimo && ultimo.pulso ? 'Peça' : (ultimo && ultimo.objetoDetectado ? 'Obstruído' : 'Livre');
    setEl('chartCardTitle', 'Detecções IR (HW-201) × Tempo');
    setEl('lblMin', 'Detecções');
    setEl('lblMax', 'Obstruções');
    setEl('ldrMin', totalPulsosJanela);
    setEl('ldrMax', totalObstrucoes);
    setEl('ldrCur', estadoAtualIr);
  } else {
    setEl('chartCardTitle', 'Gráfico LDR × Tempo');
    setEl('lblMin', 'LDR Mín');
    setEl('lblMax', 'LDR Máx');
    setEl('ldrMin', min);
    setEl('ldrMax', max);
    setEl('ldrCur', cur);
  }

  // Grade de fundo
  [0.25, 0.5, 0.75].forEach(y => {
    ctx.beginPath();
    ctx.strokeStyle = '#E8EDF5';
    ctx.lineWidth = 1;
    ctx.moveTo(0, y * h);
    ctx.lineTo(w, y * h);
    ctx.stroke();
  });

  const tetoPadrao = usaMpu ? 1.5 : (usaHw201 ? 1.0 : 4095);
  if (valores.length === 1) {
    const y = h - (Math.min(tetoPadrao, Math.max(0, valores[0])) / tetoPadrao) * (h - 20) - 10;
    ctx.beginPath();
    ctx.strokeStyle = 'rgba(37,99,235,0.45)';
    ctx.lineWidth = 1.5;
    ctx.moveTo(0, y);
    ctx.lineTo(w, y);
    ctx.stroke();

    ctx.beginPath();
    ctx.fillStyle = '#2563EB';
    ctx.arc(w / 2, y, 4, 0, Math.PI * 2);
    ctx.fill();
    return;
  }

  const range = usaHw201 ? 1.0 : ((max - min) > 0 ? (max - min) : tetoPadrao);
  const escalaMin = usaHw201 ? 0 : ((max - min) > 0 ? min : 0);

  // Curva (em degrau para HW-201 IR, contínua para MPU-6050 / LDR)
  ctx.beginPath();
  let prevY = null;
  valores.forEach((v, i) => {
    const x = (i / (valores.length - 1)) * w;
    const y = h - ((v - escalaMin) / range) * (h - 20) - 10;
    if (i === 0) {
      ctx.moveTo(x, y);
    } else if (usaHw201 && prevY !== null) {
      ctx.lineTo(x, prevY);
      ctx.lineTo(x, y);
    } else {
      ctx.lineTo(x, y);
    }
    prevY = y;
  });

  ctx.strokeStyle = usaHw201 ? '#059669' : '#2563EB';
  ctx.lineWidth = 2;
  ctx.stroke();

  // Preenchimento gradiente
  ctx.lineTo(w, h);
  ctx.lineTo(0, h);
  ctx.closePath();
  const grad = ctx.createLinearGradient(0, 0, 0, h);
  grad.addColorStop(0, usaHw201 ? 'rgba(5,150,105,0.22)' : 'rgba(37,99,235,0.2)');
  grad.addColorStop(1, usaHw201 ? 'rgba(5,150,105,0.0)' : 'rgba(37,99,235,0.0)');
  ctx.fillStyle = grad;
  ctx.fill();
}

function setEl(id, val) {
  const el = document.getElementById(id);
  if (el) el.textContent = val;
}

function escapeHtml(text) {
  if (text === null || text === undefined) return '';
  return String(text)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#039;');
}

// ── INICIALIZAÇÃO E POLLING SEQUENCIAL SEM SOBREPOSIÇÃO (Req. 22) ──
async function cicloAtualizacaoDashboard() {
  if (document.hidden) {
    pollingTimer = setTimeout(cicloAtualizacaoDashboard, 2000);
    return;
  }

  try {
    await Promise.all([carregarDashboard(), carregarGraficoLdr()]);
    falhasConsecutivas = 0;
    atualizarIndicadorConexao(true);
  } catch (err) {
    falhasConsecutivas++;
    const detalhe = err && err.name === 'AbortError' ? 'timeout' : (err && err.message ? err.message : 'offline');
    atualizarIndicadorConexao(false, detalhe);
    console.warn('Falha na atualização do dashboard:', err);
  } finally {
    const proximoMs = falhasConsecutivas === 0
      ? 1000
      : Math.min(1000 * (falhasConsecutivas + 1), 5000);
    pollingTimer = setTimeout(cicloAtualizacaoDashboard, proximoMs);
  }
}

document.addEventListener('DOMContentLoaded', () => {
  cicloAtualizacaoDashboard();
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && pollingTimer) {
      clearTimeout(pollingTimer);
      cicloAtualizacaoDashboard();
    }
  });
});