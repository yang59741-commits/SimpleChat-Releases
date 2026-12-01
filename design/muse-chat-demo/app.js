// SimpleChat · Muse 布局聊天界面 demo（V3 蜡笔手账）
const $app = document.getElementById('app');
const S = {};
const esc = s => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const now = () => { const d = new Date(); return `${d.getHours()}:${String(d.getMinutes()).padStart(2, '0')}`; };
const clone = o => JSON.parse(JSON.stringify(o));

/* ---------- 引用：网页角标 [n] 与本地标记【记忆/会话：…】（规则同 App） ---------- */
const CITE_RE = /\[(\d+(?:\s*[,，、]\s*\d+)*)\]|【(\d+(?:\s*[,，、]\s*\d+)*)】/g;
const LOCAL_RE = /【(记忆|会话)：([^】\r\n]+)】/g;
let CITE = { n: 0, i: -1 };   // 当前渲染的消息有几个真实来源
// 全有或全无：括号里只要有一个编号不在来源里，就当普通文字
const cites = s => s.replace(CITE_RE, (all, a, b) => {
  const ns = (a || b).split(/\s*[,，、]\s*/).map(Number);
  if (!CITE.n || ns.some(n => n < 1 || n > CITE.n)) return all;
  return ns.map(n => `<button class="cite" data-act="cite" data-i="${CITE.i}" data-n="${n}">${n}</button>`).join('');
});
// 模型写的本地标记只有 ID 对得上真实检索结果时才成为引用卡片；正文里一律去掉
function localRefs(t) {
  const out = [];
  for (const [, kind, val] of t.matchAll(LOCAL_RE)) {
    let r = null;
    if (kind === '记忆') { const mem = MEMORIES[val.trim()]; if (mem) r = { kind: 'memory', id: val.trim(), ...mem }; }
    else {
      const mm = val.match(/^(.*?)[；;]\s*消息[：:]\s*([^；;]+)$/);
      const c = mm && CONV_REFS[mm[2].trim()];
      if (c && c.title === mm[1].trim()) r = { kind: 'conversation', id: mm[2].trim(), ...c };
    }
    if (r && !out.some(o => o.kind === r.kind && o.id === r.id)) out.push(r);
  }
  return out;
}
const stripLocal = t => t.replace(LOCAL_RE, '');

/* ---------- 迷你 Markdown：段落 / 列表 / **粗体** / `代码` / *动作* / 角标 ---------- */
const inline = s => s.split(/(`[^`]+`)/).map((seg, k) => k % 2 ? `<code>${seg.slice(1, -1)}</code>` : cites(seg)).join('')
  .replace(/\*\*([^*]+)\*\*/g, '<b>$1</b>')
  .replace(/\*([^*]+)\*/g, '<em class="act">$1</em>');
function md(t, ctx) {
  CITE = ctx || { n: 0, i: -1 };
  const out = []; let list = null, para = [];
  const fp = () => { if (para.length) { out.push('<p>' + para.join('<br>') + '</p>'); para = []; } };
  const fl = () => { if (list) { out.push(`<${list.tag}>${list.items.join('')}</${list.tag}>`); list = null; } };
  for (const raw of esc(t).split('\n')) {
    if (!raw.trim()) { fp(); fl(); continue; }
    const m = raw.match(/^(- |\d+\. )(.*)/);
    if (m) {
      const tag = m[1] === '- ' ? 'ul' : 'ol';
      fp(); if (!list || list.tag !== tag) { fl(); list = { tag, items: [] }; }
      list.items.push('<li>' + inline(m[2]) + '</li>'); continue;
    }
    fl(); para.push(inline(raw));
  }
  fp(); fl(); return out.join('');
}

/* ---------- 外壳：只渲染一次 ---------- */
function shell() {
  $app.innerHTML = `
  <div class="status"><span>${now()}</span><span class="bat">5G <i></i></span></div>
  <header class="top">
    <button class="circ sk" data-act="drawer" title="历史对话">${ic('menu')}</button>
    <div class="who">
      <button class="ava wolf sk" data-act="card" title="角色卡"></button>
      <button class="namepill sk" data-act="card">${BOT.name}${ic('down')}</button>
    </div>
    <div class="r">
      <button class="circ sk" data-act="call" title="语音聊天">${ic('phone')}</button>
      <button class="circ sk" data-act="more" title="更多">${ic('more')}</button>
    </div>
  </header>
  <main class="list" id="list"></main>
  <div class="composer" id="composer"></div>
  <nav class="tabs">
    <button class="on" data-act="tab" data-t="聊天">${ic('chat')}</button>
    <button data-act="tab" data-t="记忆">${ic('bulb')}</button>
    <button data-act="tab" data-t="每日打卡">${ic('check')}</button>
    <button data-act="tab" data-t="生图">${ic('image')}</button>
    <button data-act="tab" data-t="更多">${ic('grid')}</button>
    <i class="home"></i>
  </nav>
  <div id="layer"></div>
  <div id="toast"></div>
  <div class="splash" id="splash">
    <div class="logo">${ic('logo')}</div>
    <h2>SimpleChat</h2><p>正在打开「${BOT.name}」的对话…</p>
    <div class="dots"><i></i><i></i><i></i></div>
  </div>`;
}

/* ---------- 消息列表 ---------- */
const lastAi = () => { for (let i = S.msgs.length - 1; i >= 0; i--) if (S.msgs[i].r === 'a') return i; return -1; };
const txt = m => m.v[m.si || 0];

/* ---------- 回答前的过程：搜索 → 思考 ---------- */
const srcList = m => m.srcs || SITES.slice(0, m.search);
const frags = m => (m.thoughts || '').split(/(?<=[，。；！？])/).map(s => s.trim()).filter(Boolean);
const slipHTML = (s, k) => `<span class="slip sk" style="--rot:${[-4, 3, -2, 5, -3][k % 5]}deg;--k:${k}"><i style="background:${s.c}">${s.n[0]}</i>${esc(s.n)}</span>`;
const siteHTML = s => `<button class="site" data-act="site" data-t="${esc(s.n)}"><i style="background:${s.c}">${s.n[0]}</i><span><b>${esc(s.t)}</b><small>${esc(s.n)} · ${s.d}</small></span></button>`;

function searchRunHTML(m, i) {
  return `<div class="srch">
    <div class="q"><span class="lens">${ic('search')}</span><span class="lbl" data-sl="${i}">正在搜索</span><b>${esc(m.sq || '')}</b></div>
    <div class="slips" data-slips="${i}">${srcList(m).slice(0, m.found).map(slipHTML).join('')}</div>
    <div class="cnt">已找到 <b data-cnt="${i}">${m.found || 0}</b> 个网页</div>
  </div>`;
}

function thinkRunHTML(m, i) {
  return `<div class="thk ${m.deep ? 'deep' : ''}">
    <div class="h"><svg class="scribble" viewBox="0 0 32 14"><path pathLength="1" d="M1 9c2.6-6 4.6-6 5.6 0s3 5 5-1 4-6 5.6 0 3 5 5 0 3.4-4.6 7.8-2.4"/></svg>
      <span class="lbl">${m.deep ? '深入思考中' : '正在思考'}</span><span class="sec" data-sec="${i}">· 0s</span></div>
    <div class="peek" data-peek="${i}"><span>${esc(frags(m)[0] || '')}</span></div>
  </div>`;
}

// 跨会话检索：文案同 App（正在检索相关会话记录… → 正在核对候选会话正文…）
const histRunHTML = (m, i) => `<div class="hist">${ic('msgcircle')}<span class="lbl" data-hl="${i}">${m.histStep ? '正在核对候选会话正文…' : '正在检索相关会话记录…'}</span></div>`;

// 真正拿到手的网页来源：搜完是全部，中途停止只算已找到的
const srcShown = m => {
  if (!m.search) return [];
  const did = m.did || { search: true };
  return did.search ? srcList(m) : srcList(m).slice(0, m.found || 0);
};

function procHTML(m, i) {
  if (m.phase === 'hist') return `<div class="proc run">${histRunHTML(m, i)}</div>`;
  if (!m.search && !m.think) return m.stopped === 'hist' ? '<div class="proc sum">已停止检索</div>' : '';
  if (m.phase === 'search' || m.phase === 'think') {
    return `<div class="proc run">${m.phase === 'search' ? searchRunHTML(m, i) : thinkRunHTML(m, i)}</div>`;
  }
  // 完成后收成一行浅色小字：✦ 已搜索 3 个网页 · 已思考 3 秒 ⌄，点开看来源和思考内容
  const did = m.did || { search: true, think: true };
  const fresh = m.fresh; m.fresh = false;
  const items = [];
  if (m.stopped === 'hist') items.push('已停止检索');
  if (m.search && (did.search || m.stopped === 'search')) {
    const n = m.stopped === 'search' ? m.found || 0 : srcList(m).length;
    items.push(n ? `已搜索 ${n} 个网页` : '已停止搜索');
  }
  if (m.think && (did.think || m.stopped === 'think')) {
    items.push(did.think ? `已思考 ${m.think} 秒` : `思考 ${m.think} 秒后停止`);
  }
  if (!items.length) return '';
  const sites = did.search || m.found ? srcList(m).slice(0, did.search ? undefined : m.found) : [];
  return `<div class="proc sum ${m.open ? 'open' : ''} ${fresh ? 'fresh' : ''}" data-act="think" data-i="${i}">
      ${ic(m.think ? 'spark' : 'globe')}<span>${items.join('<i class="sep">·</i>')}</span>${ic('down', 'chev')}</div>
    <div class="detail">
      ${m.search && sites.length ? `<div class="sites">${sites.map(siteHTML).join('')}</div>` : ''}
      ${m.think ? `<div class="thoughts">${esc(m.thoughts || '')}</div>` : ''}
    </div>`;
}

/* ---------- 生图：按比例占位 → 蜡笔排线 → 对角涂开揭晓 ---------- */
function hatchSVG() {
  const cols = ['#e98a5b', '#8fbcd4', '#f0c96a', '#b9a3d6'];
  let s = '';
  for (let k = 0; k < 14; k++) {
    const x = -40 + k * 11;
    s += `<line pathLength="1" x1="${x}" y1="108" x2="${x + 46}" y2="-8" stroke="${cols[k % 4]}" style="--k:${k}"/>`;
  }
  return `<svg class="hatch" viewBox="0 0 100 100" preserveAspectRatio="none">${s}</svg>`;
}
function imgHTML(m, i) {
  if (!m.img) return '';
  const r = m.ratio === '34' ? 'r34' : '';
  if (m.img === 'run') {
    return `<div class="img gen ${r}">${hatchSVG()}
      <div class="cap"><span data-stg="${i}"><span>${m.stage || '构图中'}</span></span><small>已等待 <b data-wait="${i}">${m.wait || 0}</b>s</small></div></div>`;
  }
  if (m.img === 'fail') {
    return `<div class="img fail ${r}">${ic('image')}<p>${esc(m.failMsg || '图片没画出来')}</p>
      <button class="qbtn" data-act="imgretry" data-i="${i}">${ic('regen')}重新生成</button></div>`;
  }
  const reveal = m.img === 'reveal'; if (reveal) m.img = 'done';
  return `<div class="img ${r} ${reveal ? 'reveal' : ''}">${reveal ? hatchSVG() : ''}${artSVG()}
    ${reveal ? '<i class="spk s1">✦</i><i class="spk s2">✦</i><i class="spk s3">✧</i>' : ''}</div>`;
}

/* ---------- 回答下方：本地引用卡片（记忆 / 会话）+ 参考来源条 ---------- */
const plain = s => s.replace(/\*/g, '').replace(/([。！？…])\s+/g, '$1');
function localCardsHTML(refs) {
  if (!refs.length) return '';
  return `<div class="lrefs">${refs.map(r => {
    const mem = r.kind === 'memory';
    return `<button class="lref sk ${mem ? 'mem' : 'talk'}" data-act="lref" data-k="${r.kind}" data-id="${esc(r.id)}">
      <i class="li">${ic(mem ? 'brain' : 'msgcircle')}</i>
      <span><b>${mem ? '长期记忆' : esc(r.title)}</b><small>${esc(plain(r.preview))}</small></span>${ic('right', 'go')}</button>`;
  }).join('')}</div>`;
}
function srcStripHTML(m, i) {
  const ss = srcShown(m); if (!ss.length) return '';
  return `<div class="refs ${m.srcOpen ? 'open' : ''}">
    <button class="rpill" data-act="srcs" data-i="${i}">${ic('globe')}<span>参考来源（${ss.length}篇网页）</span>${ic('down', 'chev')}</button>
    <div class="rlist">${ss.map((s, k) => `<button class="rrow" data-act="cite" data-i="${i}" data-n="${k + 1}">
      <b><em>[${k + 1}]</em>${esc(s.t)}</b><small>https://${s.d}</small></button>`).join('')}
      <button class="rall" data-act="cite" data-i="${i}" data-n="0">${ic('search')}search_results</button></div>
  </div>`;
}
// 流式中途：完整的本地标记直接去掉，半截的「【…」和未闭合的「[[sticker:…」先藏起来，免得闪一下原文
const cleanProse = (t, streaming) => {
  const s = stripLocal(t);
  return streaming ? s.replace(/【[^】\n]*$/, '') : s;
};

function renderPartsHTML(parts, i, streaming, srcCount) {
  return parts.map((p, idx) => {
    if (p.kind === 'sticker') {
      const rot = stickerTilt(`${i}-in-${idx}-${p.id}`);
      return `<div class="st-inline st-pop" style="--rot:${rot}" data-act="stprev" data-sid="${p.id}" data-i="${i}">${stickerMediaHTML(p.id)}</div>`;
    }
    const text = cleanProse(p.value, streaming && idx === parts.length - 1);
    return text.trim() ? md(text, { n: srcCount, i }) : '';
  }).join('');
}

function trailingStickersHTML(ids, i, pop) {
  if (!ids.length) return '';
  return ids.map((id, k) => {
    const rot = stickerTilt(`${i}-tr-${k}-${id}`);
    return `<button class="st-trail ${pop ? 'st-pop' : ''}" style="--rot:${rot}" data-act="msg" data-i="${i}" data-sid="${id}" title="${esc(STICKER_MAP[id]?.label || '')}">${stickerMediaHTML(id)}</button>`;
  }).join('');
}

const seen = new WeakSet();   // 只给新出现的气泡播放入场动画
function msgHTML(m, i) {
  const nu = seen.has(m) ? '' : 'new'; seen.add(m);
  if (m.ts) return `<div class="ts">${esc(m.ts)}</div>`;
  const hl = m.hl ? 'hl' : ''; m.hl = false;   // 从引用卡片跳过来时，闪一下被引用的那条

  // ── 用户消息：纯表情无框贴纸 / 气泡文字 + 伴随贴纸 ──
  if (m.r === 'u') {
    const parsed = parseStickerMessage(m.t, false);
    if (parsed.mode === 'pure') {
      const solo = parsed.stickers.map((id, k) => {
        const rot = stickerTilt(`u-${i}-${k}-${id}`);
        return `<button class="st-solo ${nu ? 'st-pop' : ''}" style="--rot:${rot}" data-act="msg" data-i="${i}" data-sid="${id}" title="${esc(STICKER_MAP[id]?.label || '')}">${stickerMediaHTML(id)}</button>`;
      }).join('');
      return `<div class="row u ${nu}">${solo}</div>`;
    }
    const userText = parsed.parts.filter(p => p.kind === 'text').map(p => p.value).join('\n').trim();
    const trail = trailingStickersHTML(parsed.trailing, i, !!nu);
    if (trail) {
      return `<div class="row u ${nu}"><div class="msg-col">
        <div class="bub sk ${hl}" data-act="msg" data-i="${i}">${esc(userText)}</div>
        ${trail}
      </div></div>`;
    }
    return `<div class="row u ${nu}"><div class="bub sk ${hl}" data-act="msg" data-i="${i}">${esc(userText)}</div></div>`;
  }

  // ── AI 消息：支持纯表情 / 段落插表情 / 气泡下伴随贴纸 + 流式防闪烁 ──
  const busy = S.stream && S.stream.i === i;
  const revealing = m.img === 'reveal';
  const img = imgHTML(m, i);
  const qr = !busy && i === lastAi() && m.qr && m.qr.length && m.img !== 'fail'
    ? `<div class="qr">${m.qr.map(q => `<button class="qbtn" data-act="qr" data-q="${esc(q)}">${ic('play')}${esc(q)}</button>`).join('')}</div>` : '';
  let tools = '';
  if (!busy && i === lastAi()) {
    const n = m.v.length, si = (m.si || 0) + 1;
    tools = `<div class="tools">
      <button data-act="copy" data-i="${i}" title="复制">${ic('copy')}</button>
      <button data-act="regen" data-i="${i}" title="重新生成">${ic('regen')}</button>
      <button data-act="speak" data-i="${i}" title="朗读">${ic('volume')}</button>
      ${n > 1 ? `<button data-act="ver" data-d="-1" data-i="${i}" title="上一个版本">${ic('left')}</button>
      <span class="ver">${si}/${n}</span>
      <button data-act="ver" data-d="1" data-i="${i}" title="下一个版本">${ic('right')}</button>` : ''}
    </div>`;
  }
  const out = busy && m.phase === 'out';
  const parsed = parseStickerMessage(txt(m), out);
  const srcCount = srcShown(m).length;

  // 若 AI 纯发一张表情且没有思考/图片/快捷回复，也直接无框贴纸呈现
  if (parsed.mode === 'pure' && !img && !procHTML(m, i) && !qr) {
    const solo = parsed.stickers.map((id, k) => {
      const rot = stickerTilt(`a-${i}-${k}-${id}`);
      return `<button class="st-solo ${nu ? 'st-pop' : ''}" style="--rot:${rot}" data-act="msg" data-i="${i}" data-sid="${id}" title="${esc(STICKER_MAP[id]?.label || '')}">${stickerMediaHTML(id)}</button>`;
    }).join('');
    return `<div class="row a ${nu}">${solo}</div>${tools}`;
  }

  const bodyContent = renderPartsHTML(parsed.parts, i, out, srcCount);
  const body = txt(m) || m.phase === 'out'
    ? `<div class="body ${out ? 'streaming' : ''}" data-body="${i}">${bodyContent}</div>` : '';
  // 引用卡片和来源条等整段答完再出现，避免流式时跳动；顺序同 App：正文 → 本地引用 → 参考来源
  const refs = busy ? '' : localCardsHTML(localRefs(txt(m))) + srcStripHTML(m, i);
  const trail = trailingStickersHTML(parsed.trailing, i, !!nu || out);
  return `<div class="row a ${nu}"><div class="msg-col">
    <div class="bub sk ${revealing ? 'revealing' : ''} ${hl}" data-act="msg" data-i="${i}">
      ${procHTML(m, i)}${img}${body}${refs}${qr}
    </div>
    <div class="st-trail-wrap" data-trail="${i}">${trail}</div>
  </div></div>${tools}`;
}

function emptyHTML() {
  const sugg = ['帮我规划明天的夏日祭', '今天差点忘打卡', '明天天气怎么样？', '你还记得我吗？'];
  return `<div class="empty">
    <h3>一起对话，开始创作吧</h3>
    <p>我是${BOT.name}，想聊什么都可以，也可以互相发表情哦～</p>
    <div class="sugg">${sugg.map(q => `<button class="qbtn" data-act="qr" data-q="${esc(q)}">${ic('play')}${q}</button>`).join('')}</div>
  </div>`;
}

function renderList() {
  const el = document.getElementById('list');
  el.innerHTML = S.msgs.length ? S.msgs.map(msgHTML).join('') : emptyHTML();
  const hl = el.querySelector('.bub.hl');
  if (hl) el.scrollTop += hl.getBoundingClientRect().top - el.getBoundingClientRect().top - el.clientHeight / 3;
  else toBottom();
}
function toBottom() { const el = document.getElementById('list'); el.scrollTop = el.scrollHeight; }

/* ---------- 输入区 ---------- */
function rightBtn() {
  if (S.stream) return `<button class="b stop" data-act="stop" title="停止生成">${ic('stop')}</button>`;
  if (S.text.trim() || S.pendingSticker) return `<button class="b send" data-act="send" title="发送">${ic('send')}</button>`;
  return `<button class="b mic" data-act="mic" title="语音输入">${ic('mic')}</button>`;
}
function panelHTML() {
  const lv = ['关闭', '标准', '深入'];
  return `<div class="panel sk">
    <div class="grid">
      <button class="tile" data-act="attach" data-t="拍照"><i>${ic('camera')}</i>拍照</button>
      <button class="tile" data-act="attach" data-t="相册"><i>${ic('image')}</i>相册</button>
      <button class="tile" data-act="attach" data-t="文件"><i>${ic('file')}</i>文件</button>
      <button class="tile hot" data-act="genimg"><i>${ic('wand')}</i>生成图片</button>
    </div>
    <div class="opts">
      <span>思考</span>
      <div class="seg">${lv.map((l, k) => `<button class="${S.think === k ? 'on' : ''}" data-act="level" data-k="${k}">${l}</button>`).join('')}</div>
      <span>智能搜索</span>
      <button class="sw ${S.search ? 'on' : ''}" data-act="search" title="智能搜索"></button>
    </div>
    <div class="opts sub">
      <span>阿烈主动发表情</span>
      <button class="sw ${S.aiStickers ? 'on' : ''}" data-act="aistickers" title="阿烈回复时可使用表情"></button>
    </div>
  </div>`;
}
function stickerPanelHTML() {
  const tab = S.stickerTab || 'core';
  const items = tab === 'recent'
    ? (S.recentStickers || []).map(id => STICKER_MAP[id]).filter(Boolean)
    : STICKERS.filter(s => s.group === tab);
  const grid = items.length
    ? items.map(st => `
      <button class="st-tile ${st.real ? 'real' : ''}" data-act="pickst" data-sid="${st.id}" title="${esc(st.label)}（长按或右键放大）">
        ${st.real ? '<i class="st-badge">样图</i>' : ''}
        <div class="st-box">${stickerMediaHTML(st.id)}</div>
        <span>${esc(st.label)}</span>
      </button>`).join('')
    : '<div class="st-empty">发过表情后会出现在这里～</div>';
  const modeHint = S.text.trim() ? '当前有草稿：点表情将附在文字后一起发' : '单击直接发送 · 长按/右键看大图';
  return `<div class="panel sk st-panel">
    <div class="st-head">
      <div class="st-tabs">${STICKER_GROUPS.map(g =>
        `<button class="${tab === g.id ? 'on' : ''}" data-act="sttab" data-tab="${g.id}">${g.label}</button>`
      ).join('')}</div>
      <button class="st-aisw ${S.aiStickers ? 'on' : ''}" data-act="aistickers" title="切换阿烈是否主动发表情">
        <i></i>阿烈发表情:${S.aiStickers ? '开' : '关'}
      </button>
    </div>
    <div class="st-grid">${grid}</div>
    <div class="st-hint"><span>${modeHint}</span><span>透明贴纸</span></div>
  </div>`;
}
function pendingStickerHTML() {
  const st = S.pendingSticker && STICKER_MAP[S.pendingSticker];
  if (!st) return '';
  return `<div class="st-pending sk">
    <div class="st-thumb">${stickerMediaHTML(st.id)}</div>
    <div><span>将附带「${esc(st.label)}」</span><small>随文字一起发送</small></div>
    <button class="rm" data-act="rmst" title="移除表情">${ic('x')}</button>
  </div>`;
}
function renderComposer() {
  const activePanel = S.panel === 'plus' ? panelHTML() : S.panel === 'sticker' ? stickerPanelHTML() : '';
  document.getElementById('composer').innerHTML = `
    ${activePanel}
    ${pendingStickerHTML()}
    <div class="pill sk">
      <button class="b plus ${S.panel === 'plus' ? 'on' : ''}" data-act="plus" title="附件与选项">${ic('plus')}</button>
      <textarea id="inp" rows="1" placeholder="发消息">${esc(S.text)}</textarea>
      <button class="b stbtn ${S.panel === 'sticker' ? 'on' : ''}" data-act="sticker" title="阿烈表情包">${ic('smile')}</button>
      <span id="rb">${rightBtn()}</span>
    </div>`;
  const ta = document.getElementById('inp');
  ta.oninput = () => { S.text = ta.value; grow(ta); document.getElementById('rb').innerHTML = rightBtn(); };
  ta.onkeydown = e => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); } };
  grow(ta);
}
function grow(ta) { ta.style.height = '44px'; ta.style.height = Math.min(ta.scrollHeight, 110) + 'px'; }
const refreshBtn = () => { const rb = document.getElementById('rb'); if (rb) rb.innerHTML = rightBtn(); };

/* ---------- 浮层 / 提示 ---------- */
function layer(html) { document.getElementById('layer').innerHTML = html; }
function closeLayer() { stopCall(); layer(''); }
let toastT;
function toast(t) {
  const el = document.getElementById('toast');
  el.innerHTML = `<div class="toast">${esc(t)}</div>`;
  clearTimeout(toastT); toastT = setTimeout(() => el.innerHTML = '', 1700);
}
