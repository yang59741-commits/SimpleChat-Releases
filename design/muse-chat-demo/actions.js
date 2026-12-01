/* ---------- 发送 / 流式输出 ---------- */
function recordRecentSticker(id) {
  if (!STICKER_MAP[id]) return;
  S.recentStickers = [id, ...(S.recentStickers || []).filter(x => x !== id)].slice(0, 12);
}

function pickReply(q, stickerId) {
  const plainQ = stripAllStickers(q).trim();
  if (plainQ) {
    const hit = REPLIES.find(r => r.exact?.includes(plainQ) || r.k.some(k => plainQ.includes(k)));
    if (hit) return clone(hit);
  }
  if (stickerId && STICKER_REPLIES[stickerId]) return clone(STICKER_REPLIES[stickerId]);
  return clone(FALLBACK[S.fb++ % FALLBACK.length]);
}

function send(text, extraSticker) {
  if (S.stream) return;
  const fromInput = text === undefined;
  const rawText = (fromInput ? S.text : text).trim();
  const stId = extraSticker || (fromInput ? S.pendingSticker : null);
  const combined = [rawText, stId ? `[[sticker:${stId}]]` : ''].filter(Boolean).join('\n');
  if (!combined) return;
  if (!S.msgs.length) S.msgs.push({ ts: '今天 ' + now() });
  S.msgs.push({ r: 'u', t: combined });
  if (fromInput) { S.text = ''; S.pendingSticker = null; }
  if (stId) recordRecentSticker(stId);
  S.panel = 'none';
  // 「画…」「生成图片…」走生图；带「失败」二字可以看失败态
  const draw = rawText.match(/^(?:生成图片[:：]?|画一?张|再画一张|画)(.*)/);
  if (draw && !stId) {
    S.msgs.pop();
    return genImage(draw[1].trim() || rawText, { ratio: /竖/.test(rawText) ? '34' : '11', fail: /失败/.test(rawText), raw: rawText });
  }
  const semanticQ = formatStickersForPreview(combined);
  answer(pickReply(rawText, stId), semanticQ);
}

function pickSticker(id) {
  if (!STICKER_MAP[id] || S.stream) return;
  // 输入框为空且没有待发表情：单击直接发送；已有草稿文字时附在文字后一起发
  if (!S.text.trim() && !S.pendingSticker) {
    send('', id);
  } else {
    S.pendingSticker = id;
    S.panel = 'none';
    renderComposer();
    toast(`已附带「${STICKER_MAP[id].label}」，点发送一起发出`);
  }
}

function answer(rep, q) {
  const lv = S.think;
  const search = S.search ? rep.search || 0 : 0;
  // 搜索关掉时不带角标；阿烈发表情关掉时过滤所有 [[sticker:...]]，演示开关即时生效
  let pool = search ? rep.v : rep.v.map(t => t.replace(/\[\d+(?:\s*[,，、]\s*\d+)*\]/g, ''));
  if (!S.aiStickers) pool = pool.map(stripAllStickers);
  const m = {
    r: 'a', v: [''], si: 0, pool, qr: rep.qr, hist: !!rep.hist,
    think: lv ? rep.think + (lv === 2 ? 4 : 0) : 0, deep: lv === 2,
    thoughts: rep.thoughts || `对方说「${q}」，先弄清楚 ta 想聊什么。`
      + (search ? '搜到的信息挑重点讲，别堆数据。' : '')
      + '用阿烈的口吻回应，带一点动作描写。'
      + (S.aiStickers ? '合适时可在句尾配一个贴合情绪的表情。' : '当前已关闭助手表情，只回复文字。'),
    search, sq: rep.sq || q.replace(/[？?！!。，,～~、\[\]：:]/g, ' ').trim().slice(0, 14),
  };
  S.msgs.push(m);
  stream(S.msgs.length - 1, pool[0], 0);
}

/* 计时器统一挂在 S.stream.h 上，停止 / 切换阶段时一起清掉 */
const later = (fn, ms) => S.stream.h.push(setTimeout(fn, ms));
const every = (fn, ms) => S.stream.h.push(setInterval(fn, ms));
const clearH = () => { if (S.stream) { S.stream.h.forEach(h => { clearTimeout(h); clearInterval(h); }); S.stream.h = []; } };
const $ = sel => document.querySelector(sel);

// 一条回复的流程：搜索（可选）→ 思考（可选）→ 逐字输出；动画期间只改局部节点
function stream(i, full, from) {
  const m = S.msgs[i];
  S.stream = { i, full, pos: from, h: [] };
  m.stopped = false;
  const seq = [];
  if (from === 0) {
    m.did = {};
    if (m.hist) seq.push(runHist);
    if (m.search) seq.push(runSearch);
    if (m.think) seq.push(runThink);
  }
  seq.push(runOut);
  const next = () => { clearH(); seq.shift()(m, i, next); };
  renderComposer();
  next();
}

// 先在本地历史会话里找候选，再核对候选会话正文；找到的记录由回答里的标记变成卡片
function runHist(m, i, done) {
  m.phase = 'hist'; m.histStep = 0;
  renderList();
  later(() => {
    m.histStep = 1;
    const el = $(`[data-hl="${i}"]`); if (el) { el.textContent = '正在核对候选会话正文…'; el.classList.add('swap'); }
  }, 1100);
  later(() => { m.did.hist = true; done(); }, 2200);
}

function runSearch(m, i, done) {
  m.phase = 'search'; m.found = 0;
  m.srcs = SITES.slice(0, m.search);
  renderList();
  const add = () => {
    const slips = $(`[data-slips="${i}"]`); if (!slips) return;
    slips.insertAdjacentHTML('beforeend', slipHTML(m.srcs[m.found], m.found));
    $(`[data-cnt="${i}"]`).textContent = ++m.found;
    if (m.found < m.srcs.length) later(add, 430);
    else later(gather, 520);
  };
  // 便签叠成一摞缩回去，然后进入下一步
  const gather = () => {
    $(`[data-slips="${i}"]`)?.classList.add('gather');
    const sl = $(`[data-sl="${i}"]`); if (sl) sl.textContent = '整理结果';
    later(() => { m.did.search = true; m.fresh = true; done(); }, 480);
  };
  later(add, 650);
}

function runThink(m, i, done) {
  m.phase = 'think'; m.t0 = Date.now();
  renderList();
  const fr = frags(m); let k = 0;
  every(() => {
    const el = $(`[data-sec="${i}"]`);
    if (el) el.textContent = `· ${Math.floor((Date.now() - m.t0) / 1000)}s`;
  }, 250);
  // 思考预览：新的一句从下面滑上来，旧的一句往上滑走
  every(() => {
    const pk = $(`[data-peek="${i}"]`); if (!pk || fr.length < 2) return;
    k = (k + 1) % fr.length;
    pk.querySelectorAll('span').forEach(s => { s.classList.add('out'); setTimeout(() => s.remove(), 320); });
    pk.insertAdjacentHTML('beforeend', `<span>${esc(fr[k])}</span>`);
  }, 780);
  later(() => {
    m.think = Math.max(1, Math.round((Date.now() - m.t0) / 1000));
    m.did.think = true; m.fresh = true; done();
  }, m.deep ? 4300 : 2700);
}

function runOut(m, i) {
  const st = S.stream, full = st.full;
  m.phase = 'out'; renderList();
  let lastTrailKey = '';
  every(() => {
    st.pos = Math.min(st.pos + 2, full.length);
    m.v[m.si] = full.slice(0, st.pos);
    const parsed = parseStickerMessage(m.v[m.si], true);
    const body = $(`[data-body="${i}"]`);
    if (body) body.innerHTML = renderPartsHTML(parsed.parts, i, true, srcShown(m).length);
    const trailKey = parsed.trailing.join(',');
    if (trailKey !== lastTrailKey) {
      lastTrailKey = trailKey;
      const tw = $(`[data-trail="${i}"]`);
      if (tw) tw.innerHTML = trailingStickersHTML(parsed.trailing, i, true);
    }
    toBottom();
    if (st.pos >= full.length) finish();
  }, 28);
}

function finish(stopped) {
  const st = S.stream; if (!st) return;
  clearH();
  const m = S.msgs[st.i];
  if (stopped) {
    m.stopped = m.phase;
    if (m.phase === 'think') m.think = Math.max(1, Math.round((Date.now() - m.t0) / 1000));
    if (m.phase === 'img') { m.img = 'fail'; m.failMsg = '已停止生成'; }
  }
  m.phase = 'done';
  S.stream = null;
  renderList(); renderComposer();
  if (stopped) toast('已停止生成');
}

function regen(i) {
  const m = S.msgs[i];
  if (S.stream || !m || m.r !== 'a') return;
  if (m.img) return runImage(i);
  const pool = m.pool || m.v.slice();
  const n = m.v.length;
  let next = n < pool.length ? pool[n]
    : FALLBACK[(S.fb++) % FALLBACK.length].v[0];
  if (!S.aiStickers) next = stripAllStickers(next);
  m.v.push(''); m.si = m.v.length - 1;
  stream(i, next, 0);
}

function cont(i) {
  const m = S.msgs[i];
  if (S.stream || m.r !== 'a') return;
  const base = txt(m);
  stream(i, base + '\n\n*他想了想，又补充道：* 对了，明天路上人多，**记得早点出门**～', base.length);
}

function genImage(prompt = '夏日祭烟花夜景，蜡笔画风', o = {}) {
  if (S.stream) return;
  if (!S.msgs.length) S.msgs.push({ ts: '今天 ' + now() });
  S.msgs.push({ r: 'u', t: o.raw || '生成图片：' + prompt });
  S.msgs.push({ r: 'a', v: [''], si: 0, img: 'run', ratio: o.ratio || '11', willFail: !!o.fail, qr: ['再画一张竖版的', '换成白天的场景'] });
  S.panel = 'none';
  runImage(S.msgs.length - 1);
}

// 接口没有真实进度：只轮换阶段文案 + 显示已等待秒数，不做假百分比
function runImage(i) {
  const m = S.msgs[i];
  Object.assign(m, { img: 'run', phase: 'img', wait: 0, stage: '构图中', v: [''], si: 0 });
  S.stream = { i, h: [] };
  renderList(); renderComposer();
  const stages = ['构图中', '上色中', '细化中'];
  every(() => {
    m.wait++;
    const w = $(`[data-wait="${i}"]`); if (w) w.textContent = m.wait;
    const next = stages[Math.min(Math.floor(m.wait / 1.6), 2)];
    if (next !== m.stage) {
      m.stage = next;
      const sg = $(`[data-stg="${i}"]`); if (sg) sg.innerHTML = `<span>${next}</span>`;
    }
  }, 1000);
  later(() => {
    clearH();
    if (m.willFail) { m.img = 'fail'; m.failMsg = '服务繁忙，这张没画出来'; m.willFail = false; }
    else { m.img = 'reveal'; m.v = [m.ratio === '34' ? '竖版的也画好啦，烟花更高了一点～' : '好啦，按你的描述画了一张，喜欢的话可以长按保存～']; }
    m.phase = 'done'; S.stream = null;
    renderList(); renderComposer();
  }, 5400);
}

/* ---------- 浮层内容 ---------- */
function drawerHTML() {
  return `<div class="scrim" data-act="close"></div>
  <aside class="drawer">
    <h3>历史对话 <button data-act="close">${ic('x')}</button></h3>
    <div class="search sk">${ic('search')}搜索对话</div>
    <button class="newbtn sk" data-act="newchat">${ic('newchat')}新建对话</button>
    ${HISTORY.map((g, gi) => `<div class="grp">${g.g}</div>` + g.items.map((c, ci) =>
      `<button class="conv ${S.conv === gi + '-' + ci ? 'on' : ''}" data-act="conv" data-c="${gi}-${ci}">
        ${c.t.startsWith('生成图片') ? `<i class="dot">${ic('image')}</i>` : '<i class="wolf"></i>'}
        <span><b>${esc(c.t)}</b><small>${esc(c.s)}</small></span></button>`).join('')).join('')}
    <div class="foot"><i class="me">我</i><span>我的</span><button data-act="toast" data-t="设置页不在本次 demo 范围">${ic('sliders')}</button></div>
  </aside>`;
}
function moreHTML() {
  return `<div class="scrim" data-act="close" style="background:transparent"></div>
  <div class="pop sk">
    <button data-act="newchat">${ic('newchat')}新建对话</button>
    <button data-act="genimg">${ic('wand')}生成图片</button>
    <button data-act="toast" data-t="已导出为 Markdown">${ic('export')}导出对话</button>
    <button data-act="card">${ic('sliders')}对话设置</button>
  </div>`;
}
function cardHTML() {
  return `<div class="scrim" data-act="close"></div>
  <div class="sheet"><div class="grab"></div>
    <div class="card">
      <div class="wolf sk"></div><h3>${BOT.name}</h3>
      <div class="tags">${BOT.tags.map(t => `<span>${t}</span>`).join('')}</div>
      <p>${BOT.intro}</p>
      <div class="kv"><span>模型</span>${BOT.model}</div>
      <div class="kv"><span>思考档位</span>${['关闭', '标准', '深入'][S.think]}</div>
      <div class="kv"><span>智能搜索</span>${S.search ? '已开启' : '已关闭'}</div>
      <div class="kv"><span>阿烈表情包</span>16 日常 + 3 打卡表情</div>
      <div class="kv"><span>阿烈主动发表情</span><button class="sw ${S.aiStickers ? 'on' : ''}" data-act="aistickers_card" title="切换阿烈发表情"></button></div>
      <div class="kv"><span>记忆</span>已启用 · 12 条</div>
    </div>
    <button class="cancel" data-act="close">关闭</button>
  </div>`;
}
function stickerPreviewSheetHTML(id) {
  const st = STICKER_MAP[id];
  if (!st) return '';
  return `<div class="scrim" data-act="close"></div>
  <div class="sheet"><div class="grab"></div>
    <div class="st-prev">
      <div class="big sk">${stickerMediaHTML(st.id)}</div>
      <h4>${esc(st.label)} <span class="tag real">${st.group === 'checkin' ? '打卡表情 · 透明 WebP' : '日常表情 · 透明 WebP'}</span></h4>
      <p>${esc(st.emotion)}</p>
      <code>[[sticker:${st.id}]]</code>
      <div class="btns">
        <button class="sec" data-act="close">关闭</button>
        <button class="pri" data-act="sendst" data-sid="${st.id}">发送这张表情</button>
      </div>
    </div>
  </div>`;
}
function msgSheetHTML(i, sid) {
  const m = S.msgs[i], ai = m.r === 'a', last = i === lastAi();
  const t = (act, icon, label, cls = '') => `<button class="tile ${cls}" data-act="${act}" data-i="${i}"><i>${ic(icon)}</i>${label}</button>`;
  const rawQuote = ai ? plain(stripLocal(txt(m))) : m.t;
  const quoteText = formatStickersForPreview(rawQuote) || rawQuote;
  return `<div class="scrim" data-act="close"></div>
  <div class="sheet"><div class="grab"></div>
    <div class="quote">${esc(quoteText)}</div>
    <div class="acts">
      ${sid && STICKER_MAP[sid] ? `<button class="tile" data-act="stprev" data-sid="${sid}"><i>${ic('smile')}</i>看大表情</button>` : ''}
      ${t('copy', 'copy', '复制')}
      ${ai ? t('regen', 'regen', '重新生成') : ''}
      ${ai && last ? t('cont', 'continue', '继续生成') : ''}
      ${t('edit', 'edit', ai ? '修改回复' : '修改输入')}
      ${ai ? t('speak', 'volume', '朗读') : ''}
      ${t('fork', 'branch', '从这里新建对话')}
      ${t('del', 'trash', '删除', 'del')}
    </div>
    <button class="cancel" data-act="close">取消</button>
  </div>`;
}
// 来源面板：点角标或来源行打开，列出这条回答的全部网页，点中的那篇高亮
function srcSheetHTML(i, n) {
  const ss = srcShown(S.msgs[i]);
  return `<div class="scrim" data-act="close"></div>
  <div class="sheet srcsheet"><div class="grab"></div>
    <h3>${ic('globe')}参考来源 <small>${ss.length} 篇网页</small></h3>
    <div class="slist">${ss.map((s, k) => `<button class="sitem ${k + 1 === n ? 'on' : ''}" data-act="toast" data-t="打开 ${s.d}（demo 中不跳转）">
      <div class="sh"><em>${k + 1}</em><i style="background:${s.c}">${s.n[0]}</i>${esc(s.n)}${ic('ext', 'go')}</div>
      <b>${esc(s.t)}</b><p>${esc(s.s || '')}</p></button>`).join('')}</div>
    <button class="cancel" data-act="close">关闭</button>
  </div>`;
}
function memSheetHTML(id) {
  const mem = MEMORIES[id]; const [gi, ci] = mem.conv.split('-').map(Number);
  return `<div class="scrim" data-act="close"></div>
  <div class="sheet memsheet"><div class="grab"></div>
    <h3><i class="li">${ic('brain')}</i>长期记忆</h3>
    <p class="mtext">${esc(mem.preview)}</p>
    <div class="kv"><span>记录时间</span>${mem.when}</div>
    <div class="kv"><span>来源对话</span>${esc(HISTORY[gi].items[ci].t)}</div>
    <div class="btns"><button class="sec" data-act="close">关闭</button>
    <button class="pri" data-act="openref" data-c="${mem.conv}">${ic('msgcircle')}打开来源对话</button></div>
  </div>`;
}
// 切换对话前先把当前对话存起来，从来源对话再切回来时内容还在
function openConv(key, hl) {
  const [gi, ci] = key.split('-').map(Number); const c = HISTORY[gi].items[ci];
  closeLayer(); finish();
  if (S.conv) S.saved[S.conv] = S.msgs;
  S.conv = key;
  S.msgs = S.saved[key] || (key === '0-0' ? clone(SEED) : CONV_MSGS[key] ? clone(CONV_MSGS[key])
    : [{ ts: HISTORY[gi].g }, { r: 'u', t: c.t }, { r: 'a', v: [c.s.replace('[图片]', '好啦，图片已经生成～')], si: 0, think: 2, img: c.s === '[图片]' ? 'done' : undefined }]);
  // 从引用卡片进来：标出被引用的那条（已存过的对话也重新标一次）
  const ref = CONV_MSGS[key] || [];
  S.msgs.forEach((m, k) => m.hl = !!(hl && ref[k] && ref[k].hl));
  renderList();
  if (hl) toast(`已打开来源对话「${c.t}」`);
}

function editHTML(i) {
  const m = S.msgs[i], ai = m.r === 'a';
  return `<div class="scrim" data-act="close"></div>
  <div class="sheet edit"><div class="grab"></div>
    <textarea id="edt">${esc(ai ? txt(m) : m.t)}</textarea>
    <div class="btns"><button class="sec" data-act="close">取消</button>
    <button class="pri" data-act="save" data-i="${i}">${ai ? '保存' : '保存并发送'}</button></div>
  </div>`;
}

/* ---------- 语音 ---------- */
let callT;
function startCall() {
  let sec = 0, line = 0;
  layer(`<div class="call">
    <div class="hd">语音聊天 · ${BOT.model}</div>
    <div class="ring"><i></i><i></i><div class="wolf"></div></div>
    <h3>${BOT.name}</h3><div class="tm">00:00</div>
    <div class="sub">${CALL_LINES[0]}</div>
    <div class="ctl">
      <button data-act="mute" title="静音">${ic('mic')}</button>
      <button class="hang" data-act="hang" title="挂断">${ic('phone')}</button>
      <button data-act="spk" title="扬声器">${ic('volume')}</button>
    </div></div>`);
  callT = setInterval(() => {
    sec++;
    const tm = document.querySelector('.call .tm'); if (!tm) return stopCall();
    tm.textContent = `00:${String(sec).padStart(2, '0')}`;
    if (sec % 3 === 0) document.querySelector('.call .sub').textContent = CALL_LINES[++line % CALL_LINES.length];
    S.callSec = sec;
  }, 1000);
  S.callSec = 0;
}
function stopCall() { clearInterval(callT); callT = null; }

function mic() {
  layer(`<div class="rec sk"><div class="wave">${'<i></i>'.repeat(9)}</div>正在聆听…</div>`);
  setTimeout(() => {
    layer('');
    S.text = '明天几点放烟花呀？'; renderComposer();
    document.getElementById('inp').focus();
  }, 1600);
}

/* ---------- 长按 / 右键放大预览表情 ---------- */
let pressTimer = null, suppressNextClick = false;
$app.addEventListener('pointerdown', e => {
  const stEl = e.target.closest('[data-sid]');
  if (!stEl || e.button === 2) return;
  clearTimeout(pressTimer);
  pressTimer = setTimeout(() => {
    suppressNextClick = true;
    layer(stickerPreviewSheetHTML(stEl.dataset.sid));
  }, 420);
});
['pointerup', 'pointerleave', 'pointercancel', 'pointermove'].forEach(ev => {
  $app.addEventListener(ev, () => { clearTimeout(pressTimer); pressTimer = null; });
});
$app.addEventListener('contextmenu', e => {
  const stEl = e.target.closest('[data-sid]');
  if (!stEl) return;
  e.preventDefault();
  layer(stickerPreviewSheetHTML(stEl.dataset.sid));
});

/* ---------- 点击分发 ---------- */
$app.addEventListener('click', e => {
  if (suppressNextClick) { suppressNextClick = false; return; }
  const el = e.target.closest('[data-act]'); if (!el) return;
  const a = el.dataset.act, i = +el.dataset.i;
  if (S.panel !== 'none' && !el.closest('.composer')) { S.panel = 'none'; renderComposer(); }
  switch (a) {
    case 'close': closeLayer(); break;
    case 'drawer': layer(drawerHTML()); break;
    case 'more': layer(moreHTML()); break;
    case 'card': layer(cardHTML()); break;
    case 'call': startCall(); break;
    case 'hang': {
      const s = S.callSec || 0; closeLayer();
      S.msgs.push({ ts: `语音聊天 · 00:${String(s).padStart(2, '0')}` }); renderList(); break;
    }
    case 'mute': el.classList.toggle('on'); el.innerHTML = ic(el.classList.contains('on') ? 'micoff' : 'mic'); break;
    case 'spk': el.classList.toggle('on'); break;
    case 'tab': if (el.dataset.t !== '聊天') toast(`「${el.dataset.t}」页不在本次 demo 范围`); break;
    case 'toast': closeLayer(); toast(el.dataset.t); break;
    case 'plus': S.panel = S.panel === 'plus' ? 'none' : 'plus'; renderComposer(); break;
    case 'sticker': S.panel = S.panel === 'sticker' ? 'none' : 'sticker'; renderComposer(); break;
    case 'sttab': S.stickerTab = el.dataset.tab; renderComposer(); break;
    case 'pickst': pickSticker(el.dataset.sid); break;
    case 'rmst': S.pendingSticker = null; renderComposer(); break;
    case 'stprev': layer(stickerPreviewSheetHTML(el.dataset.sid)); break;
    case 'sendst': closeLayer(); send('', el.dataset.sid); break;
    case 'aistickers':
      S.aiStickers = !S.aiStickers; renderComposer();
      toast(S.aiStickers ? '已开启：阿烈回复时可使用表情' : '已关闭：阿烈仅回复文字'); break;
    case 'aistickers_card':
      S.aiStickers = !S.aiStickers; layer(cardHTML()); renderComposer();
      toast(S.aiStickers ? '已开启：阿烈回复时可使用表情' : '已关闭：阿烈仅回复文字'); break;
    case 'level': S.think = +el.dataset.k; renderComposer(); toast(['已关闭思考', '思考：标准', '思考：深入'][S.think]); break;
    case 'search': S.search = !S.search; renderComposer(); toast(S.search ? '已开启智能搜索' : '智能搜索已关闭'); break;
    case 'attach': S.panel = 'none'; renderComposer(); toast(`打开${el.dataset.t}（demo 中不实际选择）`); break;
    case 'genimg': closeLayer(); genImage(); break;
    case 'send': send(); break;
    case 'stop': finish(true); break;
    case 'mic': mic(); break;
    case 'qr': send(el.dataset.q); break;
    case 'think': { const m = S.msgs[i]; m.open = !m.open; el.classList.toggle('open', m.open); break; }
    case 'site': toast(`打开「${el.dataset.t}」（demo 中不跳转）`); break;
    case 'imgretry': if (!S.stream) runImage(i); break;
    case 'cite': {
      layer(srcSheetHTML(i, +el.dataset.n));
      const sl = document.querySelector('.slist'), on = sl.querySelector('.sitem.on');   // 只滚面板内部，不带动外层页面
      if (on) sl.scrollTop = on.getBoundingClientRect().top - sl.getBoundingClientRect().top - 8;
      break;
    }
    case 'srcs': { const m = S.msgs[i]; m.srcOpen = !m.srcOpen; el.parentElement.classList.toggle('open', m.srcOpen); break; }
    case 'lref':
      if (el.dataset.k === 'memory') layer(memSheetHTML(el.dataset.id));
      else openConv(CONV_REFS[el.dataset.id].conv, true);
      break;
    case 'openref': openConv(el.dataset.c, true); break;
    case 'msg':
      if (S.stream) return;
      el.classList.add('pick'); layer(msgSheetHTML(i, el.dataset.sid));
      setTimeout(() => el.classList.remove('pick'), 400); break;
    case 'copy': {
      const m = S.msgs[i];
      const raw = m.r === 'a' ? stripLocal(txt(m)) : m.t;
      const clean = stripStickersForSpeech(raw) || formatStickersForPreview(raw);
      navigator.clipboard?.writeText(clean).catch(() => {});
      closeLayer(); toast('已复制（已过滤表情标签）'); break;
    }
    case 'regen': closeLayer(); regen(i); break;
    case 'cont': closeLayer(); cont(i); break;
    case 'speak': {
      const m = S.msgs[i]; const raw = txt(m);
      const hasSt = hasMessageSticker(raw);
      closeLayer();
      toast(hasSt ? '正在朗读（已自动跳过表情标签）' : '正在朗读…');
      break;
    }
    case 'ver': {
      const m = S.msgs[i]; const n = m.v.length;
      m.si = ((m.si || 0) + +el.dataset.d + n) % n; renderList(); break;
    }
    case 'edit': layer(editHTML(i)); setTimeout(() => document.getElementById('edt')?.focus(), 50); break;
    case 'save': {
      const v = document.getElementById('edt').value.trim(); if (!v) return;
      const m = S.msgs[i]; closeLayer();
      if (m.r === 'a') { m.v[m.si || 0] = v; renderList(); toast('已修改回复'); }
      else { S.msgs = S.msgs.slice(0, i); send(v); }
      break;
    }
    case 'fork':
      closeLayer(); S.msgs = S.msgs.slice(0, i + 1); S.conv = null;
      HISTORY[0].items.unshift({ t: '夏日祭的约定（分支）', s: '从这里新建对话' });
      renderList(); toast('已从这里新建对话'); break;
    case 'del': closeLayer(); S.msgs.splice(i, 1); renderList(); toast('已删除'); break;
    case 'newchat': closeLayer(); finish(); if (S.conv) S.saved[S.conv] = S.msgs; S.msgs = []; S.conv = null; renderList(); break;
    case 'conv': openConv(el.dataset.c, false); break;
  }
});

/* ---------- 日/夜纸面切换 ---------- */
const themeBtn = document.getElementById('themeToggle');
if (themeBtn) {
  themeBtn.onclick = () => {
    const night = document.documentElement.dataset.theme === 'night';
    document.documentElement.dataset.theme = night ? 'day' : 'night';
    themeBtn.textContent = night ? '🌙 夜间手账' : '☀️ 白天纸面';
  };
}

/* ---------- 启动：模拟从桌面打开 App ---------- */
function launch() {
  stopCall();
  Object.assign(S, {
    msgs: clone(SEED), text: '', panel: 'none', think: 1, search: true,
    aiStickers: true, stickerTab: 'core', pendingSticker: null,
    recentStickers: ['alie_hug', 'alie_checkin_remind', 'alie_happy', 'alie_sleepy'],
    stream: null, fb: 0, conv: '0-0', saved: {},
  });
  shell(); renderList(); renderComposer();
  setTimeout(() => {
    const sp = document.getElementById('splash'); sp.classList.add('out');
    setTimeout(() => sp.remove(), 500);
  }, 1300);
}
document.getElementById('relaunch').onclick = launch;
launch();
