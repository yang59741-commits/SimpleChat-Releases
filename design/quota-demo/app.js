/* 额度用量方案 Demo —— 逻辑层 + 仪表行。
   analyze() 是将来要移植到 Kotlin 的纯函数（输入：余额快照列表；输出：状态）。 */
const $ = s => document.querySelector(s);
const DAY = 864e5, HOUR = 36e5;
const NOW = Date.UTC(2026, 10, 23, 12, 0);           // 固定「现在」，演示可复现
const TH = { warnUsed: .70, dangerUsed: .90, warnDays: 7, dangerDays: 2, staleHours: 6, minSpanDays: 1, rateWindowDays: 7 };
const RANK = { ok: 0, warn: 1, danger: 2 };
const TONE = { ok: 'var(--pri)', warn: 'var(--warn)', danger: 'var(--danger)', empty: 'var(--danger)', stale: 'var(--sub)', base: 'var(--sub)' };
const CHIP = { ok: '充足', warn: '注意', danger: '即将用尽', empty: '已用尽', stale: '待更新', base: '待建立基准' };

/* ── 假数据：按场景合成每日余额快照（含一次上轮充值） ── */
const rnd = seed => { let s = seed; return () => (s = (s * 16807) % 2147483647) / 2147483647; };
function gen(o) {
  const r = rnd(o.seed || 7), lastT = NOW - (o.staleH || 0) * HOUR;
  if (o.single) return { name: o.name, sym: o.sym, points: [{ t: lastT, v: o.left }] };
  const n = Math.max(1, Math.min(13, Math.round((o.baseline - o.left) / o.rate)));
  const w = Array.from({ length: n }, () => .6 + .8 * r()), ws = w.reduce((a, b) => a + b, 0);
  let v = o.baseline; const cyc = [{ t: lastT - n * DAY, v }];
  w.forEach((x, i) => { v -= x / ws * (o.baseline - o.left); cyc.push({ t: lastT - (n - 1 - i) * DAY, v }); });
  cyc[cyc.length - 1].v = o.left;
  const pre = [], m = 13 - n;
  if (m > 0) { let pv = o.baseline * .85; const low = o.baseline * .07;
    for (let k = 0; k < m; k++) { pre.push({ t: cyc[0].t - (m - k) * DAY, v: pv }); pv = Math.max(low, pv - (pv - low) / (m - k) * (.7 + .6 * r())); } }
  return { name: o.name, sym: o.sym, points: [...pre, ...cyc] };
}
const DS = (o) => gen({ name: 'DeepSeek 官方', sym: '¥', seed: 3, ...o });
const MQ = (o) => gen({ name: 'Monetwl 账号', sym: '¥', seed: 5, baseline: 50, left: 36, rate: 1.1, ...o });
const SCENARIOS = {
  healthy: () => ({ accts: [DS({ baseline: 100, left: 68, rate: 2.4 }), MQ({})], ctx: .35 }),
  warning: () => ({ accts: [DS({ baseline: 100, left: 24, rate: 5.5 }), MQ({})], ctx: .74 }),
  fast:    () => ({ accts: [DS({ baseline: 100, left: 45, rate: 28, seed: 9 }), MQ({})], ctx: .5 }),
  danger:  () => ({ accts: [DS({ baseline: 100, left: 6, rate: 7 }), MQ({})], ctx: .93 }),
  empty:   () => ({ accts: [DS({ baseline: 100, left: 0, rate: 7 }), MQ({})], ctx: 1 }),
  stale:   () => ({ accts: [DS({ baseline: 100, left: 40, rate: 2.8, staleH: 52 }), MQ({})], ctx: .5 }),
  fresh:   () => ({ accts: [DS({ single: true, left: 80 }), MQ({})], ctx: .2 }),
};

/* ── 判定逻辑（移植到 Kotlin 的部分） ── */
function analyze(a) {
  const p = a.points, last = p[p.length - 1];
  let c0 = p.length - 1;                                  // 本轮起点：最近一次「余额上升」（充值）之后
  while (c0 > 0 && p[c0].v <= p[c0 - 1].v + 1e-9) c0--;
  const cycle = p.slice(c0), left = last.v;
  const baseKnown = cycle.length >= 2;                    // 只有一个点就不知道「总量」，不硬画比例
  const base = Math.max(...cycle.map(x => x.v));
  const used = baseKnown && base > 0 ? Math.min(1, Math.max(0, 1 - left / base)) : null;
  const staleH = (NOW - last.t) / HOUR, stale = staleH > TH.staleHours;
  const win = cycle.filter(x => x.t >= last.t - TH.rateWindowDays * DAY);
  const span = (last.t - win[0].t) / DAY;
  const rate = span >= TH.minSpanDays ? (win[0].v - left) / span : null;   // 每日消耗；数据不足 → null，不当作 0
  const days = rate != null && rate > 0 ? left / rate : null;
  const byLevel = used == null ? 'ok' : used >= TH.dangerUsed ? 'danger' : used >= TH.warnUsed ? 'warn' : 'ok';
  const byPace = days == null ? 'ok' : days < TH.dangerDays ? 'danger' : days < TH.warnDays ? 'warn' : 'ok';
  const worse = RANK[byLevel] >= RANK[byPace] ? byLevel : byPace;
  const status = stale ? 'stale' : left <= 0 ? 'empty' : !baseKnown ? 'base' : worse;
  return { status, left, base, used, rate, days, stale, staleH, baseKnown, cycleStart: c0, last, byLevel, byPace, sym: a.sym };
}

/* ── 小工具 ── */
const money = (s, v) => s + v.toFixed(2);
const md = t => { const d = new Date(t); return `${d.getUTCMonth() + 1} 月 ${d.getUTCDate()} 日`; };
const ICON = {
  ok: g => `<circle cx="8" cy="8" r="7" fill="var(--tone)"/><path d="M4.8 8.2l2.2 2.2 4.2-4.4" fill="none" stroke="#fff" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/>`,
  warn: g => `<path d="M8 1.6l6.8 12H1.2z" fill="var(--tone)" stroke="var(--tone)" stroke-width="1.4" stroke-linejoin="round"/><path d="M8 6.2v3.4M8 11.6v.1" stroke="#1a1a1a" stroke-width="1.6" stroke-linecap="round"/>`,
  danger: g => `<circle cx="8" cy="8" r="7" fill="var(--tone)"/><path d="M8 4.6v4M8 11.2v.1" stroke="#fff" stroke-width="1.7" stroke-linecap="round"/>`,
  empty: g => `<circle cx="8" cy="8" r="7" fill="var(--tone)"/><path d="M5.4 5.4l5.2 5.2M10.6 5.4l-5.2 5.2" stroke="#fff" stroke-width="1.6" stroke-linecap="round"/>`,
  stale: g => `<circle cx="8" cy="8" r="6.2" fill="none" stroke="var(--tone)" stroke-width="1.5"/><path d="M8 4.6V8l2.2 1.4" fill="none" stroke="var(--tone)" stroke-width="1.5" stroke-linecap="round"/>`,
};
ICON.base = ICON.stale;
const icon = (st, size = 14) => `<svg width="${size}" height="${size}" viewBox="0 0 16 16" style="--tone:${TONE[st]}" aria-hidden="true">${ICON[st]()}</svg>`;

/* ── 仪表行（meter list 的一行）：名称 + 状态 chip，条，数字，一句话说明 ── */
function rowHTML(r) {
  const used = r.used, pct = used == null ? '已用 —' : `已用 ${Math.round(used * 100)}%`;
  const label = `${r.name}，${r.chip || CHIP[r.status]}，${r.big} ${r.unit}，${pct}`;
  return `<div class="row ${r.status === 'stale' ? 'dim' : ''}" style="--tone:${TONE[r.status]}">
    <div class="head"><span class="name">${r.name}</span>
      <span class="chip">${icon(r.status)}${r.chip || CHIP[r.status]}</span></div>
    <div class="meter ${used == null ? 'empty' : ''}" role="meter" aria-valuemin="0" aria-valuemax="100" aria-valuenow="${used == null ? 0 : Math.round(used * 100)}" aria-label="${label}">
      <i style="width:${(used || 0) * 100}%"></i>${r.mark != null ? `<u style="left:calc(${r.mark * 100}% - 1px)"></u>` : ''}</div>
    <div class="fig tnum"><strong>${r.big}</strong><span>${r.unit}</span><span class="pct">${pct}</span></div>
    ${r.note ? `<div class="note">${r.note}</div>` : ''}</div>`;
}

function acctRow(a, m) {
  const s = a.sym;
  let note;
  if (m.status === 'empty') note = '余额为 0：新消息暂时无法发送，已有对话仍可查看；充值后自动恢复。';
  else if (m.stale) note = `数据已 ${Math.floor(m.staleH / 24)} 天未更新，上次剩余 ${money(s, m.left)}；过期数据不做预测。`;
  else if (!m.baseKnown) note = '只有一次查询记录，还不知道本轮总额；下次查询起开始记录（也可手动填写本轮充值额）。';
  else if (m.rate == null) note = '趋势暂不可用：至少需要 24 小时的查询记录。';
  else if (m.rate <= 0) note = '近 7 天没有消耗。';
  else if (m.days > 60) note = `近 7 天日均 ${money(s, m.rate)} · 按此速度可用 60 天以上`;
  else note = `近 7 天日均 ${money(s, m.rate)} · 预计 ${md(NOW + m.days * DAY)}前后用尽（约 ${m.days < 10 ? m.days.toFixed(1) : Math.round(m.days)} 天）`;
  return rowHTML({ name: a.name, status: m.status, used: m.baseKnown ? m.used : null, big: money(s, m.left),
    unit: m.baseKnown ? `剩余 / 本轮 ${money(s, m.base)}` : '剩余', note });
}

/* ── 提示条：只在需要行动时出现，取最紧的一个账户，不拦截 ── */
function bannerHTML(accts, ms) {
  let pick = -1, score = 0;
  ms.forEach((m, i) => { const sc = m.status === 'empty' ? 3 : m.stale || !m.baseKnown ? 0 : RANK[m.status === 'ok' ? 'ok' : m.status] ; if (sc > score) { score = sc; pick = i; } });
  if (pick < 0) return '';
  const a = accts[pick], m = ms[pick], n = a.name.split(' ')[0];
  const days = m.days != null ? (m.days < 10 ? m.days.toFixed(1) : Math.round(m.days)) : null;
  const left = Math.round((1 - m.used) * 100);
  let st = m.status, title, sub;
  if (st === 'empty') { title = `${n} 余额已用尽`; sub = '新消息暂时无法发送，已有对话和历史仍可查看。充值后自动恢复。'; }
  else if (m.byLevel === 'ok') { title = `${n} 消耗偏快`; sub = `余额还剩 ${left}%，但按近 7 天消耗，预计 ${days} 天后用尽。`; }
  else { title = st === 'danger' ? `${n} 余额即将用尽` : `${n} 余额偏低`; sub = `剩余 ${left}%${days ? `，按近 7 天消耗约 ${days} 天后用尽` : ''}。用尽后聊天请求会失败。`; }
  return `<div class="banner" style="--tone:${TONE[st]}" role="status">${icon(st, 18)}<div><b>${title}</b><span>${sub}</span></div><a href="#">去充值</a></div>`;
}

/* ── 状态阶梯：同一个组件的六种状态 ── */
function ladderHTML() {
  const R = (status, used, note, extra) => rowHTML({ name: CHIP[status], status, used, big: '¥' + (100 - (used || 0) * 100).toFixed(2), unit: '剩余 / 本轮 ¥100.00', note, ...extra });
  return [
    R('ok', .35, '已用 < 70%：主色，无提示'),
    R('warn', .74, '已用 ≥ 70% 或 预计 < 7 天：琥珀色 + 平静提示条'),
    R('danger', .93, '已用 ≥ 90% 或 预计 < 2 天：红色，提示条带「去充值」'),
    R('empty', 1, '已用尽：条满，写清后果与恢复方式'),
    R('stale', .6, '数据超过 6 小时未更新：整行变淡，不预测'),
    R('base', null, '无基准：不画比例，避免给出假进度'),
  ].join('');
}

/* ── 对话上下文：同一仪表组件，唯一差别是多一条「自动压缩线」 ── */
function ctxHTML(ratio) {
  const win = 64000, used = Math.round(ratio * win);
  const st = ratio >= TH.dangerUsed ? 'danger' : ratio >= TH.warnUsed ? 'warn' : 'ok';
  const k = v => (v / 1000).toFixed(1) + 'K';
  return rowHTML({ name: '上下文窗口', status: st, used: Math.min(1, ratio), chip: { ok: '宽松', warn: '偏满', danger: '将满' }[st], big: k(used), unit: `/ ${k(win)} tokens（本地估算）`, mark: .8,
    note: '竖线 = 自动压缩阈值（80%）；超过后会先压缩旧消息。' });
}

/* ── 渲染 ── */
const S = { scn: 'healthy', acct: 0, view: 'chart', data: null, ms: null };
function render() {
  S.data = SCENARIOS[S.scn](); S.ms = S.data.accts.map(analyze);
  $('#banner').innerHTML = bannerHTML(S.data.accts, S.ms);
  $('#meters').innerHTML = S.data.accts.map((a, i) => acctRow(a, S.ms[i])).join('');
  $('#metersFoot').textContent = '预付余额，没有重置日期。「本轮总额」= 上次充值后见到的最高余额；余额上升即视为充值，自动开始新一轮。';
  $('#acctSeg').innerHTML = S.data.accts.map((a, i) => `<button aria-pressed="${i === S.acct}" data-i="${i}">${a.name.split(' ')[0]}</button>`).join('');
  $('#ctx').innerHTML = ctxHTML(S.data.ctx);
  $('#ladder').innerHTML = ladderHTML();
  drawChartArea();
}
function drawChartArea() {
  const a = S.data.accts[S.acct], m = S.ms[S.acct];
  const chart = S.view === 'chart';
  $('#chartView').classList.toggle('hidden', !chart); $('#tableView').classList.toggle('hidden', chart);
  $('#vChart').setAttribute('aria-pressed', chart); $('#vTable').setAttribute('aria-pressed', !chart);
  if (chart) drawChart(a, m); else drawTable(a, m);
}

$('#scn').onchange = e => { S.scn = e.target.value; S.acct = 0; render(); };
$('#acctSeg').onclick = e => { const b = e.target.closest('button'); if (b) { S.acct = +b.dataset.i; render(); } };
$('#vChart').onclick = () => { S.view = 'chart'; drawChartArea(); };
$('#vTable').onclick = () => { S.view = 'table'; drawChartArea(); };
const theme = d => { document.body.classList.toggle('dark', d); $('#tLight').setAttribute('aria-pressed', !d); $('#tDark').setAttribute('aria-pressed', d); if (S.data) drawChartArea(); };
$('#tLight').onclick = () => theme(false); $('#tDark').onclick = () => theme(true);
render();
