/* 走势图：上＝余额折线（实线历史 + 点线预测 + 注意/危险区），下＝日消耗柱，共用时间轴。
   悬停 / 键盘左右键给出同样的读数；表格视图是无障碍与核对的等价版本。 */
const W = 340, PL = 38, PR = 10, A0 = 10, A1 = 140, B0 = 164, B1 = 204, XL = 220;
const niceMax = v => { const p = Math.pow(10, Math.floor(Math.log10(v))), n = v / p; return (n <= 1 ? 1 : n <= 2 ? 2 : n <= 2.5 ? 2.5 : n <= 5 ? 5 : 10) * p; };
const sd = t => { const d = new Date(t); return `${d.getUTCMonth() + 1}/${d.getUTCDate()}`; };
const fx = v => v >= 100 ? Math.round(v) : v.toFixed(v < 10 ? 2 : 1);

function seriesOf(a, m, H) {
  const p = a.points, pts = p.map((x, i) => ({
    t: x.t, v: x.v, kind: 'hist',
    spend: i > 0 && x.v <= p[i - 1].v ? p[i - 1].v - x.v : 0,
    topup: i > 0 && x.v > p[i - 1].v ? x.v - p[i - 1].v : 0,
  }));
  const nHist = pts.length;
  if (m.days != null && !m.stale) for (let k = 1; k <= H; k++) {
    pts.push({ t: m.last.t + k * DAY, v: Math.max(0, m.left - m.rate * k), kind: 'proj' });
  }
  return { pts, nHist };
}

function drawChart(a, m) {
  const p = a.points, s = a.sym, last = m.last, tone = TONE[m.status === 'stale' || m.status === 'base' ? 'ok' : m.status];
  const showProj = !m.stale && m.days != null;
  const H = showProj ? Math.max(2, Math.min(14, Math.ceil(m.days) + 1)) : 1;
  const { pts, nHist } = seriesOf(a, m, H);
  const t0 = p[0].t, t1 = last.t + H * DAY, yMax = niceMax(Math.max(...p.map(x => x.v)));
  const X = t => PL + (t - t0) / (t1 - t0) * (W - PL - PR), Y = v => A1 - v / yMax * (A1 - A0);
  const maxS = Math.max(1e-6, ...pts.filter(x => x.kind === 'hist').map(x => x.spend));
  const YS = v => B1 - v / maxS * (B1 - B0 - 6);
  const slot = (W - PL - PR) / ((t1 - t0) / DAY), bw = Math.min(24, slot * .55);
  let g = '';

  // 注意 / 危险区：只在知道本轮总额时画，作为底色（≈10% 的淡染），不画虚线
  if (m.baseKnown) {
    const yw = Y(m.base * (1 - TH.warnUsed)), yd = Y(m.base * (1 - TH.dangerUsed));
    g += `<rect x="${PL}" y="${yw}" width="${W - PL - PR}" height="${A1 - yw}" fill="var(--warn)" opacity=".10"/>`;
    g += `<rect x="${PL}" y="${yd}" width="${W - PL - PR}" height="${A1 - yd}" fill="var(--danger)" opacity=".12"/>`;
  }
  // 网格：实线发丝，一档偏离表面
  [0.5, 1].forEach(f => { const y = Y(yMax * f); g += `<line x1="${PL}" x2="${W - PR}" y1="${y}" y2="${y}" stroke="var(--grid)"/><text x="${PL - 6}" y="${y + 3.5}" text-anchor="end" font-size="10" fill="var(--muted)">${s}${fx(yMax * f)}</text>`; });
  g += `<line x1="${PL}" x2="${W - PR}" y1="${A1}" y2="${A1}" stroke="var(--axis)"/><text x="${PL - 6}" y="${A1 + 3.5}" text-anchor="end" font-size="10" fill="var(--muted)">${s}0</text>`;
  g += `<line x1="${PL}" x2="${W - PR}" y1="${B1}" y2="${B1}" stroke="var(--axis)"/><text x="${PL - 6}" y="${B0 + 4}" text-anchor="end" font-size="10" fill="var(--muted)">日耗</text>`;
  // 横轴：4 个整齐的刻度，「今天」落在历史与预测的交界
  for (let i = 0; i < 4; i++) { const t = t0 + (t1 - t0) * i / 3; g += `<text x="${X(t)}" y="${XL}" text-anchor="${i === 0 ? 'start' : i === 3 ? 'end' : 'middle'}" font-size="10" fill="var(--muted)">${sd(t)}</text>`; }

  // 日消耗柱：≤24px，顶部 4px 圆角，底部贴基线
  pts.filter(x => x.kind === 'hist' && x.spend > 0).forEach(x => {
    const h = Math.max(2, B1 - YS(x.spend)), y = B1 - h, r = Math.min(4, h / 2, bw / 2), x0 = X(x.t) - bw / 2;
    g += `<path d="M${x0},${B1}V${y + r}Q${x0},${y} ${x0 + r},${y}H${x0 + bw - r}Q${x0 + bw},${y} ${x0 + bw},${y + r}V${B1}Z" fill="var(--pri)"/>`;
  });

  // 余额折线：每轮一段，充值处断开（不画斜着的「回血」线）
  let d = ''; pts.slice(0, nHist).forEach((x, i) => { d += `${i === 0 || x.topup ? 'M' : 'L'}${X(x.t).toFixed(1)},${Y(x.v).toFixed(1)}`; });
  g += `<path d="${d}" fill="none" stroke="var(--pri)" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>`;
  // 预测：点线，颜色随状态；到零就停在零
  if (showProj) {
    const tx = last.t + Math.min(m.days, H) * DAY, vEnd = Math.max(0, m.left - m.rate * Math.min(m.days, H));
    g += `<path d="M${X(last.t)},${Y(m.left)}L${X(tx)},${Y(vEnd)}" fill="none" stroke="${tone}" stroke-width="2" stroke-linecap="round" stroke-dasharray="0.1 5"/>`;
    g += `<circle cx="${X(tx)}" cy="${Y(vEnd)}" r="6" fill="var(--card)"/><circle cx="${X(tx)}" cy="${Y(vEnd)}" r="4" fill="${tone}"/>`;
    // 标签带表面色描边（halo），压在线上也读得清
    if (m.days <= H) g += `<text x="${X(tx) + 4}" y="${Math.max(A0 + 8, Y(vEnd) - 16)}" text-anchor="end" font-size="10.5" font-weight="600" fill="var(--text)" stroke="var(--card)" stroke-width="3" paint-order="stroke">${sd(tx)} 用尽</text>`;
  }
  // 最近一次充值：只给最新的一个标签，避免满屏文字
  const tops = pts.slice(0, nHist).filter(x => x.topup);
  tops.forEach((x, i) => {
    g += `<circle cx="${X(x.t)}" cy="${Y(x.v)}" r="6" fill="var(--card)"/><circle cx="${X(x.t)}" cy="${Y(x.v)}" r="4" fill="var(--pri)"/>`;
    if (i === tops.length - 1) g += `<text x="${X(x.t) + 8}" y="${Y(x.v) + 3.5}" font-size="10.5" fill="var(--text)">充值 +${s}${fx(x.topup)}</text>`;
  });
  g += `<circle cx="${X(last.t)}" cy="${Y(last.v)}" r="6" fill="var(--card)"/><circle cx="${X(last.t)}" cy="${Y(last.v)}" r="4" fill="var(--pri)"/>`;
  g += `<g id="hov" style="display:none"><line id="hx" y1="${A0}" y2="${B1}" stroke="var(--axis)"/><circle id="hd1" r="6" fill="var(--card)"/><circle id="hd2" r="4" fill="var(--pri)"/></g>`;

  const plot = $('#plot'), view = $('#chartView'), tip = $('#tip');
  view.style.position = 'relative';
  plot.innerHTML = `<svg viewBox="0 0 ${W} 228" aria-hidden="true">${g}</svg>`;
  plot.setAttribute('aria-label', `${a.name} 余额走势。当前 ${money(s, m.left)}` + (showProj ? `，近 7 天日均 ${money(s, m.rate)}，预计 ${sd(last.t + m.days * DAY)} 前后用尽。` : '，暂无预测。') + ' 可用左右方向键逐日读数，或切换到表格视图。');
  const svg = plot.firstElementChild, hov = svg.querySelector('#hov');
  let cur = -1;
  const show = i => {
    cur = i; const x = pts[i], px = X(x.t), py = Y(x.v);
    hov.style.display = ''; svg.querySelector('#hx').setAttribute('x1', px); svg.querySelector('#hx').setAttribute('x2', px);
    ['#hd1', '#hd2'].forEach(q => { const c = svg.querySelector(q); c.setAttribute('cx', px); c.setAttribute('cy', py); });
    svg.querySelector('#hd2').setAttribute('fill', x.kind === 'proj' ? tone : 'var(--pri)');
    tip.innerHTML = x.kind === 'proj'
      ? `<b>${md(x.t)} · 预测</b><br><span>余额约</span> ${money(s, x.v)}`
      : `<b>${md(x.t)}</b><br><span>余额</span> ${money(s, x.v)}<br>` + (x.topup ? `<span>充值</span> +${money(s, x.topup)}` : `<span>当日消耗</span> ${money(s, x.spend)}`);
    const sc = svg.getBoundingClientRect().width / W, left = px * sc;
    tip.style.top = Math.max(0, py * sc - 28) + 'px';
    tip.style.left = left + 'px'; tip.style.transform = left > svg.getBoundingClientRect().width * .55 ? 'translateX(calc(-100% - 12px))' : 'translateX(12px)';
    tip.style.opacity = 1;
  };
  const hide = () => { hov.style.display = 'none'; tip.style.opacity = 0; cur = -1; };
  plot.onpointermove = e => { const r = svg.getBoundingClientRect(), x = (e.clientX - r.left) / r.width * W; let b = 0, bd = 1e9; pts.forEach((q, i) => { const dd = Math.abs(X(q.t) - x); if (dd < bd) { bd = dd; b = i; } }); show(b); };
  plot.onpointerleave = hide; plot.onblur = hide; plot.onfocus = () => show(nHist - 1);
  plot.onkeydown = e => { if (e.key === 'Escape') hide(); else if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') { e.preventDefault(); show(Math.min(pts.length - 1, Math.max(0, (cur < 0 ? nHist - 1 : cur) + (e.key === 'ArrowLeft' ? -1 : 1)))); } };

  const key = (css, txt) => `<span><i style="${css}"></i>${txt}</span>`;
  $('#legend').innerHTML = key('width:16px;height:2px;background:var(--pri)', '余额') + (showProj ? key(`width:16px;border-top:2px dotted ${tone}`, '预测') : '') + key('width:8px;height:10px;border-radius:2px 2px 0 0;background:var(--pri)', '日消耗')
    + (m.baseKnown ? key('width:10px;height:10px;border-radius:2px;background:color-mix(in srgb,var(--warn) 28%,var(--card))', '注意 / 危险区') : '');
  $('#chartFoot').textContent = m.stale ? '数据已过期，未绘制预测；刷新成功后恢复。'
    : !showProj ? '暂不预测：需要至少 24 小时的查询记录，且近 7 天有消耗。'
    : '预测 = 近 7 天日均消耗的线性外推，不含将来的突发用量，仅作参考。缺失的日子按「无数据」处理，不当作 0。';
}

function drawTable(a, m) {
  const s = a.sym, rows = a.points.map((x, i) => {
    const prev = a.points[i - 1], dv = prev ? x.v - prev.v : 0;
    return `<tr><td>${md(x.t)}</td><td class="tnum">${money(s, x.v)}</td><td class="tnum">${!prev ? '—' : dv > 0 ? `充值 +${money(s, dv)}` : `−${money(s, -dv)}`}</td></tr>`;
  }).reverse().join('');
  const proj = m.days != null && !m.stale ? `<tr><td>预测</td><td class="tnum" colspan="2">${md(NOW + m.days * DAY)}前后用尽（日均 ${money(s, m.rate)}）</td></tr>` : '';
  $('#tableView').innerHTML = `<table><thead><tr><th>日期</th><th>余额</th><th>变动</th></tr></thead><tbody>${proj}${rows}</tbody></table>`;
  $('#chartFoot').textContent = '表格与图表数据一致；每个读数都可以在这里找到，不依赖悬停。';
}
