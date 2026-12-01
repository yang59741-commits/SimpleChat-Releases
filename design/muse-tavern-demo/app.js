'use strict';
/* ============================================================
 * 角色酒馆 demo · 单个手机实例（三版共用逻辑，差异只在发现页布局与 CSS）
 * ============================================================ */

const ic = (n, cls = '') => `<svg class="i ${cls}" viewBox="0 0 24 24">${ICONS[n] || ''}</svg>`;
const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const clone = o => JSON.parse(JSON.stringify(o));
const who = id => CHARS[id] || PERSONAS[id];
const tok = s => Math.max(1, Math.round((s || '').length * 0.8));

/** 角色扮演文本格式化：*动作* → 斜体旁白，“对白” → 强调色 */
function fmt(t, user) {
  let s = String(t || '');
  if ((s.match(/\*/g) || []).length % 2) s += '*';
  s = esc(s).replace(/\{\{user\}\}/g, user).replace(/\{\{char\}\}/g, '角色');
  s = s.replace(/\*([^*]+)\*/g, '<em class="act">$1</em>');
  s = s.replace(/“([^”]*)”/g, '<span class="say">“$1”</span>');
  return s.replace(/\n/g, '<br>');
}

/** 头像：主角用插画裁切，其余用蜡笔小动物 */
function av(id, size = 40, cls = '') {
  const c = who(id);
  const st = `width:${size}px;height:${size}px`;
  if (c.img) return `<span class="av av-img ${cls}" style="${st}"></span>`;
  return `<span class="av ${cls}" style="${st};background:${c.bg}">${critterSVG(c)}</span>`;
}
/** 大图：主角插画 / 小动物放大 */
function art(id) {
  const c = who(id);
  if (c.img) return `<img class="art" src="${c.img}" alt="${c.name}">`;
  return `<div class="art art-svg" style="background:${c.bg}">${critterSVG(c)}</div>`;
}

const FILTERS = ['全部', '兽人', '治愈', '奇幻', '美食', '日常', '冒险'];
const SHEET_TABS = [['set', '设定'], ['wi', '世界书'], ['preset', '预设'], ['mem', '记忆'], ['branch', '分支']];

class PhoneApp {
  constructor(root, variant) {
    this.root = root;
    this.v = variant;
    this.s = {
      tab: 'discover', stack: [], sheet: null, filter: '全部',
      chats: makeChats(), books: clone(BOOKS), persona: 'xia', preset: 'immersive',
      params: { ...PRESETS[0] }, prompts: clone(PROMPT_ORDER), memory: MEMORY.slice(),
      note: '保持夏日祭的氛围；阿烈偶尔会用团扇做小动作。', noteDepth: 4,
      plus: false, sel: null, edit: null, draft: {}, speaker: 'auto',
      branches: [{ n: '主线', d: '当前 · 3 条消息', cur: true }, { n: '雨夜版本', d: '从开场白 #3 分出 · 12 条' }],
      liked: {}, provider: 'ds', flags: { stream: true, autoSum: true, wiRecursive: true, ttsAuto: false, bindPersona: true },
      greetIdx: 0, adv: false, call: null,
    };
    this.streaming = null;
    root.innerHTML = `<div class="stat"><b>9:41</b><span class="stat-r">5G ▮▮▮ 86%</span></div><div class="view"></div><div class="layer"></div><div class="toast"></div>`;
    this.$view = root.querySelector('.view');
    this.$layer = root.querySelector('.layer');
    this.$toast = root.querySelector('.toast');
    root.addEventListener('click', e => this.onClick(e));
    root.addEventListener('input', e => this.onInput(e));
    root.addEventListener('keydown', e => {
      if (e.target.matches('.composer textarea') && e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); this.send(); }
    });
    this.render();
  }

  /* ---------------- 导航 ---------------- */
  get top() { return this.s.stack[this.s.stack.length - 1] || { s: this.s.tab }; }
  push(s, id) { this.s.stack.push({ s, id }); this.s.sel = null; this.s.edit = null; this.s.plus = false; this.render(true); }
  back() { if (this.s.sheet) return this.closeSheet(); this.s.stack.pop(); this.s.sel = null; this.s.edit = null; this.render(true); }
  chat(id) { return this.s.chats.find(c => c.id === id); }
  get personaName() { return PERSONAS[this.s.persona].name; }

  toast(msg) {
    this.$toast.textContent = msg;
    this.$toast.classList.add('on');
    clearTimeout(this._tt);
    this._tt = setTimeout(() => this.$toast.classList.remove('on'), 1800);
  }

  render(fresh = false) {
    const t = this.top;
    const key = t.s + ':' + (t.id || '');
    const sc = this.$view.querySelector('.scroll');
    const keep = !fresh && key === this._key && sc ? sc.scrollTop : null;
    this._key = key;
    const fn = this['scr_' + t.s];
    this.$view.className = `view scr-${t.s}`;
    this.$view.innerHTML = fn ? fn.call(this, t.id) : `<div class="pad">未知页面</div>`;
    const ns = this.$view.querySelector('.scroll');
    if (t.s === 'chat' && ns && (fresh || this._stick)) ns.scrollTop = ns.scrollHeight;
    else if (ns && keep != null) ns.scrollTop = keep;
    this.renderLayer();
  }

  renderLayer() {
    let h = '';
    if (this.s.sheet) h += this.sheetHTML();
    if (this.s.call) h += this.callHTML();
    this.$layer.innerHTML = h;
    this.$layer.classList.toggle('on', !!h);
    const ss = this.$layer.querySelector('.sheet .scroll');
    if (ss && this._sheetScroll != null) ss.scrollTop = this._sheetScroll;
  }

  /* ---------------- 公共片段 ---------------- */
  hd(title, { back = true, right = '', sub = '' } = {}) {
    return `<div class="hd">${back ? `<button class="ib" data-act="back">${ic('back')}</button>` : ''}
      <div class="hd-t"><b>${title}</b>${sub ? `<small>${sub}</small>` : ''}</div>${right}</div>`;
  }
  nav() {
    const tabs = [['discover', 'compass', '发现'], ['chats', 'chat', '聊天'], ['create', 'pen', '创作'], ['me', 'user', '我的']];
    return `<nav class="nav">${tabs.map(([k, i, l]) =>
      `<button data-act="tab" data-v="${k}" class="${this.s.tab === k ? 'on' : ''}">${ic(i)}<span>${l}</span></button>`).join('')}</nav>`;
  }
  chips(list, cur, act) {
    return `<div class="chiprow">${list.map(x => `<button class="chip ${x === cur ? 'on' : ''}" data-act="${act}" data-v="${x}">${x}</button>`).join('')}</div>`;
  }
  tags(c, n = 3) { return `<div class="tags">${c.tags.slice(0, n).map(t => `<span class="tag">${t}</span>`).join('')}</div>`; }
  sw(key, on) { return `<button class="sw ${on ? 'on' : ''}" data-act="flag" data-v="${key}"><i></i></button>`; }
  slider(label, key, min, max, step, val, unit = '') {
    return `<div class="sld"><div class="sld-h"><span>${label}</span><output>${val}${unit}</output></div>
      <input type="range" min="${min}" max="${max}" step="${step}" value="${val}" data-param="${key}" data-unit="${unit}"></div>`;
  }
  filtered() {
    const f = this.s.filter;
    return CHAR_ORDER.map(id => CHARS[id]).filter(c => f === '全部' || c.tags.includes(f));
  }

  /* ================= 发现（三版布局不同） ================= */
  scr_discover() {
    const list = this.filtered();
    if (this.v === 'muse') return this.disc_muse(list);
    if (this.v === 'crayon') return this.disc_crayon(list);
    return this.disc_simple(list);
  }
  disc_simple(list) {
    const L = CHARS.lie;
    return `<div class="hd hd-big"><h1>发现</h1><span class="sp"></span>
        <button class="ib" data-act="toast" data-v="搜索角色、标签、作者（demo）">${ic('search')}</button>
        <button class="ib" data-act="open" data-v="import">${ic('upload')}</button></div>
      <div class="scroll pad">
        ${this.chips(FILTERS, this.s.filter, 'filter')}
        <div class="feat card" data-act="open" data-v="detail:lie">
          <div class="feat-art">${art('lie')}</div>
          <div class="feat-tx"><span class="badge">${ic('flame')}今日推荐</span><b>${L.name}</b><small>${L.title}</small><p>${L.tagline}</p>
          <button class="btn pri sm" data-act="start" data-v="lie">${ic('chat')}开始聊天</button></div>
        </div>
        <div class="sec-t">最近聊过</div>
        <div class="recent">${this.s.chats.slice(0, 4).map(c => `<button data-act="open" data-v="chat:${c.id}">${c.group ? this.stackAv(c.group, 52) : av(c.char, 52)}<span>${c.group ? c.title : CHARS[c.char].name}</span></button>`).join('')}</div>
        <div class="sec-t">全部角色 <small>${list.length}</small></div>
        <div class="list card">${list.map(c => `<div class="crow" data-act="open" data-v="detail:${c.id}">${av(c.id, 50)}
          <div class="ct"><b>${c.name}</b><span>${c.title}</span>${this.tags(c)}</div>
          <button class="btn ghost sm" data-act="start" data-v="${c.id}">聊天</button></div>`).join('')}</div>
      </div>${this.nav()}`;
  }
  disc_muse(list) {
    const L = CHARS.lie;
    return `<div class="hd"><div class="logo">${ic('spark')}<b>角色广场</b></div><span class="sp"></span>
        <button class="ib" data-act="toast" data-v="搜索角色、标签、作者（demo）">${ic('search')}</button></div>
      <div class="scroll">
        <div class="hero" data-act="open" data-v="detail:lie">${art('lie')}<div class="hero-g"></div>
          <div class="hero-tx">${this.tags(L, 4)}<h2>${L.name}</h2><p>${L.tagline}</p>
            <div class="hero-meta">${ic('chat')}${L.chats}　${ic('heart')}${L.likes}</div>
            <button class="btn pri" data-act="start" data-v="lie">进入夏日祭 ${ic('fwd')}</button></div>
        </div>
        <div class="pad-x">${this.chips(FILTERS, this.s.filter, 'filter')}</div>
        <div class="sec-t pad-x">${ic('flame')}正在热聊</div>
        <div class="posters">${list.map(c => `<div class="poster" data-act="open" data-v="detail:${c.id}">${art(c.id)}<div class="poster-g"></div>
          <div class="poster-tx"><b>${c.name}</b><span>${c.title}</span><i>${ic('chat')}${c.chats}</i></div></div>`).join('')}</div>
        <div class="nav-spacer"></div>
      </div>${this.nav()}`;
  }
  disc_crayon(list) {
    const L = CHARS.lie;
    return `<div class="hd hd-big"><h1 class="hand">今天想和谁聊聊？</h1><span class="sp"></span>
        <button class="ib" data-act="toast" data-v="搜索角色、标签、作者（demo）">${ic('search')}</button></div>
      <div class="scroll pad">
        <div class="stk-feat sk" data-act="open" data-v="detail:lie"><i class="tape"></i>
          <div class="stk-art">${art('lie')}</div>
          <div class="stk-bub sk">${L.tagline}</div>
          <div class="stk-name"><b class="hand">${L.name}</b><small>${L.title}</small></div>
          <button class="btn pri sm" data-act="start" data-v="lie">一起逛祭典 →</button>
        </div>
        ${this.chips(FILTERS, this.s.filter, 'filter')}
        <div class="sgrid">${list.map((c, i) => `<div class="scard sk" style="--rot:${[-2, 1.5, -1, 2, -1.5][i % 5]}deg" data-act="open" data-v="detail:${c.id}">
          ${av(c.id, 76)}<b class="hand">${c.name}</b><span>${c.title}</span>${this.tags(c, 2)}</div>`).join('')}</div>
      </div>${this.nav()}`;
  }
  stackAv(ids, size) {
    const s = Math.round(size * 0.66);
    return `<span class="av-stack" style="width:${size}px;height:${size}px">${ids.slice(0, 3).map((id, i) => av(id, s, 'st' + i)).join('')}</span>`;
  }

  /* ================= 角色详情 ================= */
  scr_detail(id) {
    const c = CHARS[id];
    const book = this.s.books.find(b => b.id === c.book);
    return `<div class="scroll">
        <div class="dhero">${art(id)}<div class="dhero-g"></div>
          <button class="ib float l" data-act="back">${ic('back')}</button>
          <button class="ib float r" data-act="toast" data-v="已导出为 PNG 角色卡（Tavern Card V2）">${ic('download')}</button></div>
        <div class="dbody">
          <h2 class="hand">${c.name}</h2>
          <div class="dsub">${c.title} · 作者 @${c.creator}</div>
          <div class="dstats"><span>${ic('chat')}${c.chats} 对话</span><button class="${this.s.liked[id] ? 'on' : ''}" data-act="like" data-v="${id}">${ic('heart')}${c.likes}</button></div>
          ${this.tags(c, 6)}
          <div class="quote sk">${c.tagline}</div>
          <section class="blk"><h4>角色简介</h4><p>${esc(c.desc)}</p></section>
          <section class="blk"><h4>开场白 <small>${c.greetings.length} 条 · 聊天时可左右切换</small></h4>
            ${c.greetings.map((g, i) => `<div class="greet sk"><i>#${i + 1}</i><p>${fmt(g, this.personaName)}</p></div>`).join('')}</section>
          <section class="blk"><h4>关联设定</h4>
            <div class="kv"><span>${ic('book')}世界书</span><b>${book ? book.name + ' · ' + book.entries.length + ' 条' : '未绑定'}</b></div>
            <div class="kv"><span>${ic('user')}默认人设</span><b>${this.personaName}</b></div>
            <div class="kv"><span>${ic('layers')}卡片格式</span><b>Tavern Card V2 · 约 ${tok(c.desc + c.personality + c.scenario + c.greetings.join(''))} tokens</b></div>
          </section>
        </div>
      </div>
      <div class="dfoot"><button class="btn ghost" data-act="open" data-v="editor:${id}">${ic('pen')}编辑卡片</button>
        <button class="btn pri grow" data-act="start" data-v="${id}">${ic('chat')}开始聊天</button></div>`;
  }

  /* ================= 聊天列表 ================= */
  scr_chats() {
    return `<div class="hd hd-big"><h1 class="hand">聊天</h1><span class="sp"></span>
        <button class="ib" data-act="toast" data-v="新建群聊：选择 2~6 个角色（demo）">${ic('users')}</button></div>
      <div class="scroll pad">
        <div class="search">${ic('search')}<span>搜索聊天记录</span></div>
        <div class="list card">${this.s.chats.map(c => {
          const last = c.msgs[c.msgs.length - 1];
          const txt = last ? (last.r === 'user' ? '你：' + last.t : (last.sw ? last.sw[last.si] : '[场景插图]')) : '';
          const name = c.group ? c.title : CHARS[c.char].name;
          return `<div class="crow" data-act="open" data-v="chat:${c.id}">${c.group ? this.stackAv(c.group, 50) : av(c.char, 50)}
            <div class="ct"><b>${name}${c.group ? `<span class="tag mini">群聊 ${c.group.length}</span>` : ''}${c.branch ? `<span class="tag mini">${ic('branch')}${c.branch}</span>` : ''}</b>
            <span class="one">${esc(txt.replace(/\*/g, ''))}</span></div><time>${c.time}</time></div>`;
        }).join('')}</div>
        <p class="foot-hint">左滑可删除 / 导出为 JSONL（与 SillyTavern 聊天记录互通）</p>
      </div>${this.nav()}`;
  }

  /* ================= 聊天 ================= */
  scr_chat(id) {
    const c = this.chat(id);
    const main = c.group ? null : CHARS[c.char];
    const name = c.group ? c.title : main.name;
    const typing = this.streaming && this.streaming.chat === id;
    const sub = typing ? `<span class="typing">${who(this.streaming.who).name} 正在输入<i>.</i><i>.</i><i>.</i></span>`
      : (c.group ? c.group.map(g => CHARS[g].name).join('、') : main.title);
    const lastAi = c.msgs.map(m => m.r).lastIndexOf('ai');
    const bgId = c.group ? c.group[0] : c.char;
    return `<div class="chat-bg">${art(bgId)}<div class="chat-bg-g"></div></div>
      <div class="hd chat-hd"><button class="ib" data-act="back">${ic('back')}</button>
        <div class="who" data-act="${c.group ? 'toast' : 'open'}" data-v="${c.group ? '群成员：' + c.group.map(g => CHARS[g].name).join('、') : 'detail:' + c.char}">
          ${c.group ? this.stackAv(c.group, 36) : av(c.char, 36)}<div><b>${name}</b><small>${sub}</small></div></div>
        <button class="ib" data-act="call">${ic('phone')}</button>
        <button class="ib" data-act="sheet" data-v="set">${ic('sliders')}</button></div>
      <div class="scroll msgs">
        <div class="scene sk">${ic('book')}<span>${c.group ? '场景：夏日祭第二晚，神社石阶上' : fmt(main.scenario, this.personaName)}</span></div>
        ${c.msgs.map((m, i) => this.msgHTML(c, m, i, i === lastAi)).join('')}
      </div>
      ${this.composer(c)}`;
  }

  msgHTML(c, m, i, isLastAi) {
    const sel = this.s.sel === i;
    const user = this.personaName;
    const acts = sel ? `<div class="macts">
        <button data-act="m" data-v="edit">${ic('pen')}编辑</button><button data-act="m" data-v="copy">${ic('copy')}复制</button>
        <button data-act="m" data-v="tts">${ic('volume')}朗读</button><button data-act="m" data-v="branch">${ic('branch')}分支</button>
        <button data-act="m" data-v="del" class="dng">${ic('trash')}删除</button></div>` : '';
    if (m.r === 'img') {
      return `<div class="m a" data-mi="${i}"><div class="mh">${av(m.who, 26)}<b>${who(m.who).name}</b><span class="tag mini">${ic('image')}场景插图</span></div>
        <div class="scene-img ${m.done ? '' : 'gen'} sk">${m.done ? `<img src="${WOLF}" alt=""><small>“夏夜神社 · 阿烈挥手” · 1024×1024</small>` : `<div class="aur"></div><span class="shim">正在根据最近 6 条对话绘制场景…</span>`}</div></div>`;
    }
    if (this.s.edit === i) {
      const txt = m.r === 'user' ? m.t : m.sw[m.si];
      return `<div class="m ${m.r === 'user' ? 'u' : 'a'} editing" data-mi="${i}"><textarea class="edit-ta" rows="5">${esc(txt)}</textarea>
        <div class="edit-b"><button class="btn ghost sm" data-act="editCancel">取消</button><button class="btn pri sm" data-act="editSave">保存</button></div></div>`;
    }
    if (m.r === 'user') {
      return `<div class="m u ${sel ? 'sel' : ''}" data-mi="${i}"><div class="bub sk" data-act="msg" data-v="${i}">${fmt(m.t, user)}</div>${acts}</div>`;
    }
    const w = who(m.who);
    const swipe = isLastAi && m.sw.length ? `<div class="swb">
        <button data-act="swipe" data-v="-1" ${m.si === 0 ? 'disabled' : ''}>${ic('back')}</button><span>${m.si + 1}/${m.sw.length}</span>
        <button data-act="swipe" data-v="1" title="右滑到底会生成新回复">${ic('fwd')}</button>
        <span class="sp"></span><button data-act="regen" title="重新生成">${ic('refresh')}</button><button data-act="m" data-v="tts" data-i="${i}">${ic('volume')}</button></div>` : '';
    const wi = m.wi && m.wi.length ? `<button class="wi-chip" data-act="toast" data-v="本轮触发世界书：${m.wi.join('、')}">${ic('book')}${m.wi.length}</button>` : '';
    return `<div class="m a ${sel ? 'sel' : ''}" data-mi="${i}">
      <div class="mh">${av(m.who, 26)}<b>${w.name}</b>${wi}</div>
      <div class="bub sk" data-act="msg" data-v="${i}">${fmt(m.sw[m.si], user)}</div>${swipe}${acts}</div>`;
  }

  composer(c) {
    const busy = !!this.streaming;
    const d = this.s.draft[c.id] || '';
    const name = c.group ? '大家' : CHARS[c.char].name;
    const spk = c.group ? `<button class="chip sm" data-act="speaker">${ic('users')}下一位：${this.s.speaker === 'auto' ? '自动' : CHARS[this.s.speaker].name}</button>` : '';
    const plus = this.s.plus ? `<div class="plus-grid">
        <button data-act="scene">${ic('image')}<span>场景插图</span></button>
        <button data-act="call">${ic('phone')}<span>语音通话</span></button>
        <button data-act="toast" data-v="选择图片发送（demo）">${ic('upload')}<span>发图片</span></button>
        <button data-act="sheet" data-v="wi">${ic('book')}<span>世界书</span></button>
        <button data-act="sheet" data-v="mem">${ic('bulb')}<span>记忆</span></button>
        <button data-act="sheet" data-v="branch">${ic('branch')}<span>分支</span></button>
        <button data-act="sheet" data-v="preset">${ic('sliders')}<span>预设</span></button>
        <button data-act="toast" data-v="已将前 20 条总结进记忆（demo）">${ic('archive')}<span>总结</span></button></div>` : '';
    return `<div class="composer">
      <div class="quick">${spk}
        <button class="chip sm" data-act="quick" data-v="act">${ic('asterisk')}动作</button>
        <button class="chip sm" data-act="quick" data-v="cont">${ic('ffwd')}继续</button>
        <button class="chip sm" data-act="quick" data-v="imp">${ic('wand')}代写</button>
        <button class="chip sm" data-act="sheet" data-v="set">${ic('note')}作者注释</button></div>
      <div class="inbox sk">
        <textarea rows="1" placeholder="以「${this.personaName}」的身份对${name}说…" data-draft="${c.id}">${esc(d)}</textarea>
        <div class="ctrls"><button class="b40 ${this.s.plus ? 'on' : ''}" data-act="plus">${ic('plus')}</button>
          <button class="chip sm persona" data-act="open" data-v="personas">${av(this.s.persona, 20)}${this.personaName}${ic('down')}</button>
          <span class="sp"></span><button class="b40" data-act="toast" data-v="按住说话（demo）">${ic('mic')}</button>
          <button class="b40 pri" data-act="${busy ? 'stop' : 'send'}">${ic(busy ? 'stop' : 'up')}</button></div>
      </div>${plus}</div>`;
  }

  /* ================= 创作 ================= */
  scr_create() {
    const mine = CHAR_ORDER.filter(id => CHARS[id].creator === '你');
    return `<div class="hd hd-big"><h1 class="hand">创作</h1></div>
      <div class="scroll pad">
        <div class="cgrid">
          <button class="ctile sk big" data-act="open" data-v="editor:new">${ic('spark')}<b>新建角色卡</b><small>描述、性格、开场白、示例对话</small></button>
          <button class="ctile sk" data-act="open" data-v="import">${ic('upload')}<b>导入角色卡</b><small>PNG / JSON · 兼容 V1/V2</small></button>
          <button class="ctile sk" data-act="toast" data-v="新建群聊：选择角色与发言顺序（demo）">${ic('users')}<b>新建群聊</b><small>多角色同场</small></button>
          <button class="ctile sk" data-act="open" data-v="books">${ic('book')}<b>世界书</b><small>关键词触发的设定</small></button>
          <button class="ctile sk" data-act="open" data-v="presets">${ic('sliders')}<b>预设</b><small>采样参数与提示词编排</small></button>
        </div>
        <div class="sec-t">我的角色卡 <small>${mine.length}</small></div>
        <div class="list card">${mine.map(id => { const c = CHARS[id]; return `<div class="crow" data-act="open" data-v="editor:${id}">${av(id, 46)}
          <div class="ct"><b>${c.name}</b><span>${c.greetings.length} 条开场白 · 约 ${tok(c.desc + c.personality + c.greetings.join(''))} tokens</span></div>${ic('pen', 'mute')}</div>`; }).join('')}</div>
      </div>${this.nav()}`;
  }

  scr_import() {
    return `${this.hd('导入角色卡')}<div class="scroll pad">
      <div class="drop sk" data-act="toast" data-v="已读取「阿烈.png」：Tavern Card V2，含 3 条开场白与 1 本世界书">${ic('upload')}<b>选择 PNG 或 JSON 文件</b><small>PNG 内嵌的角色数据会被自动读取</small></div>
      <div class="sec-t">也可以从链接导入</div>
      <div class="field sk"><input placeholder="粘贴角色卡链接 / chub 角色地址"></div>
      <div class="sec-t">导入时</div>
      <div class="list card">
        <div class="row">${ic('book')}<span>同时导入内嵌世界书</span>${this.sw('impBook', true)}</div>
        <div class="row">${ic('code')}<span>导入卡片附带的正则脚本</span>${this.sw('impRegex', false)}</div>
      </div></div>`;
  }

  scr_editor(id) {
    const isNew = id === 'new';
    const c = isNew ? { name: '', title: '', tags: [], desc: '', personality: '', scenario: '', greetings: [''], examples: '' } : CHARS[id];
    const gi = Math.min(this.s.greetIdx, c.greetings.length - 1);
    const fld = (label, val, rows = 3, ph = '') => `<label class="fld"><span>${label}<small>约 ${tok(val)} tokens</small></span>
      <textarea rows="${rows}" placeholder="${ph}">${esc(val)}</textarea></label>`;
    return `${this.hd(isNew ? '新建角色卡' : '编辑 · ' + c.name, { right: `<button class="btn pri sm" data-act="saveCard">保存</button>` })}
      <div class="scroll pad">
        <div class="ed-av">${isNew ? `<span class="av av-empty" style="width:84px;height:84px">${ic('plus')}</span>` : av(id, 84)}
          <div><button class="chip sm" data-act="toast" data-v="从相册选择头像（demo）">${ic('image')}更换头像</button>
          <button class="chip sm" data-act="toast" data-v="将按角色描述生成同画风立绘（demo）">${ic('spark')}AI 生成立绘</button></div></div>
        <div class="card form">
          <label class="fld"><span>名称</span><input value="${esc(c.name)}" placeholder="角色名"></label>
          <label class="fld"><span>一句话介绍</span><input value="${esc(c.title)}" placeholder="例：夏祭狼 · 体育馆教练"></label>
          <div class="fld"><span>标签</span><div class="tags">${c.tags.map(t => `<span class="tag">${t}</span>`).join('')}<button class="tag add" data-act="toast" data-v="添加标签（demo）">＋</button></div></div>
        </div>
        <div class="sec-t">核心设定</div>
        <div class="card form">${fld('角色描述', c.desc, 4, '外貌、身份、背景……')}${fld('性格', c.personality, 2)}${fld('场景', c.scenario, 2, '可使用 {{user}} / {{char}}')}</div>
        <div class="sec-t">开场白 <small>聊天开始时可左右切换</small></div>
        <div class="card form"><div class="gtabs">${c.greetings.map((g, i) => `<button class="chip sm ${i === gi ? 'on' : ''}" data-act="greet" data-v="${i}">#${i + 1}</button>`).join('')}<button class="chip sm" data-act="toast" data-v="已新增开场白 #${c.greetings.length + 1}（demo）">＋</button></div>
          ${fld('开场白 #' + (gi + 1), c.greetings[gi], 5)}</div>
        <div class="sec-t">示例对话</div>
        <div class="card form">${fld('用 &lt;START&gt; 分隔多段', c.examples || '', 4, '{{user}}: …\n{{char}}: …')}</div>
        <button class="adv-t" data-act="adv">${ic(this.s.adv ? 'down' : 'fwd')}高级设定</button>
        ${this.s.adv ? `<div class="card form">${fld('系统提示词覆盖', '', 2, '留空则使用预设的主提示词')}${fld('后置指令', '', 2, '在聊天记录之后插入')}
          <div class="kv"><span>${ic('book')}绑定世界书</span><b>${!isNew && c.book ? '鸣海镇设定集' : '无'} ${ic('fwd')}</b></div>
          <div class="kv"><span>${ic('note')}角色备注（不发送给模型）</span><b>${ic('fwd')}</b></div></div>` : ''}
        <div class="ed-foot"><button class="btn ghost" data-act="toast" data-v="已导出 阿烈.png（Tavern Card V2）">${ic('download')}导出 PNG</button>
          <button class="btn ghost" data-act="${isNew ? 'toast' : 'start'}" data-v="${isNew ? '请先填写名称' : id}">${ic('chat')}试聊</button></div>
      </div>`;
  }

  /* ================= 我的 ================= */
  scr_me() {
    const p = PERSONAS[this.s.persona];
    const tile = (i, t, d, v, act = 'open') => `<button class="mrow" data-act="${act}" data-v="${v}">${ic(i)}<span><b>${t}</b><small>${d}</small></span>${ic('fwd', 'mute')}</button>`;
    return `<div class="hd hd-big"><h1 class="hand">我的</h1></div>
      <div class="scroll pad">
        <div class="pcard card sk" data-act="open" data-v="personas">${av(p.id, 60)}<div><small>当前人设</small><b>${p.name}</b><p>${p.desc}</p></div>${ic('fwd', 'mute')}</div>
        <div class="sec-t">角色扮演</div>
        <div class="list card">
          ${tile('user', '人设 Persona', Object.keys(PERSONAS).length + ' 个 · 你在故事里的身份', 'personas')}
          ${tile('book', '世界书 Lorebook', this.s.books.length + ' 本 · 关键词触发的背景设定', 'books')}
          ${tile('sliders', '预设 Preset', PRESETS.find(x => x.id === this.s.preset).name + ' · 采样参数与提示词编排', 'presets')}
          ${tile('code', '正则脚本', '格式化输出、隐藏思考内容 · 3 条', '正则脚本：对 AI 输出做查找替换（demo）', 'toast')}
          ${tile('puzzle', '扩展', '自动总结 · 朗读 TTS · 场景生图', '扩展管理（demo）', 'toast')}
        </div>
        <div class="sec-t">应用</div>
        <div class="list card">
          ${tile('link', 'API 连接', PROVIDERS.find(x => x.id === this.s.provider).name + ' · 已连接', 'api')}
          ${tile('palette', '外观', '主题色、聊天背景、气泡样式', '外观设置（demo）', 'toast')}
          ${tile('archive', '数据与备份', '导出全部角色卡、聊天与世界书', '已生成备份 simplechat-tavern.zip（demo）', 'toast')}
        </div>
      </div>${this.nav()}`;
  }

  scr_personas() {
    return `${this.hd('人设 Persona', { right: `<button class="ib" data-act="toast" data-v="新建人设（demo）">${ic('plus')}</button>` })}
      <div class="scroll pad"><p class="hint">人设是你在故事里的身份，会以 {{user}} 的形式写进提示词。</p>
        <div class="list card">${Object.values(PERSONAS).map(p => `<div class="crow" data-act="persona" data-v="${p.id}">${av(p.id, 48)}
          <div class="ct"><b>${p.name}</b><span class="two">${p.desc}</span></div><span class="radio ${this.s.persona === p.id ? 'on' : ''}"></span></div>`).join('')}</div>
        <div class="list card">
          <div class="row">${ic('link')}<span>与当前角色绑定（下次自动切换）</span>${this.sw('bindPersona', this.s.flags.bindPersona)}</div>
        </div></div>`;
  }

  scr_books() {
    return `${this.hd('世界书', { right: `<button class="ib" data-act="toast" data-v="导入世界书 JSON（demo）">${ic('upload')}</button>` })}
      <div class="scroll pad"><p class="hint">对话里出现关键词时，对应条目会被自动插入提示词；常驻条目始终生效。</p>
        <div class="list card">${this.s.books.map((b, i) => `<div class="crow" data-act="open" data-v="book:${i}"><span class="bk-ic sk">${ic('book')}</span>
          <div class="ct"><b>${b.name}</b><span>${b.entries.length} 条 · 绑定：${b.bound}</span></div>
          <button class="sw ${b.on ? 'on' : ''}" data-act="bookOn" data-v="${i}"><i></i></button></div>`).join('')}</div>
        <div class="sec-t">全局设置</div>
        <div class="card form">${this.slider('扫描深度（最近几条消息）', 'scan', 1, 10, 1, 4)}${this.slider('世界书 token 预算', 'wibudget', 256, 4096, 256, 1024)}
          <div class="row">${ic('refresh')}<span>递归扫描（条目内容也能触发条目）</span>${this.sw('wiRecursive', this.s.flags.wiRecursive)}</div></div>
      </div>`;
  }

  scr_book(i) {
    const b = this.s.books[i];
    return `${this.hd(b.name, { sub: b.entries.length + ' 条 · 绑定 ' + b.bound, right: `<button class="ib" data-act="toast" data-v="新增条目（demo）">${ic('plus')}</button>` })}
      <div class="scroll pad">${b.entries.map((e, j) => `<div class="entry card sk ${e.on ? '' : 'off'}" data-act="entry" data-v="${i}:${j}">
        <div class="en-h"><b>${e.t}</b><span class="tag mini ${e.mode === 'const' ? 'blue' : ''}">${e.mode === 'const' ? '常驻' : '关键词'}</span><span class="sp"></span>
          <button class="sw ${e.on ? 'on' : ''}" data-act="entryOn" data-v="${i}:${j}"><i></i></button></div>
        <div class="keys">${e.keys.map(k => `<span class="key">${k}</span>`).join('')}</div>
        <p>${e.content}</p><small class="mute">插入位置：${e.pos} · 约 ${tok(e.content)} tokens</small></div>`).join('')}
      </div>`;
  }

  scr_presets() {
    const p = this.s.params;
    return `${this.hd('预设', { right: `<button class="ib" data-act="toast" data-v="导入 SillyTavern 预设 JSON（demo）">${ic('upload')}</button>` })}
      <div class="scroll pad">
        ${this.chips(PRESETS.map(x => x.name), PRESETS.find(x => x.id === this.s.preset).name, 'preset')}
        <div class="card form">${this.paramSliders(p)}</div>
        <div class="sec-t">提示词编排 <small>拖动排序 · 开关控制是否发送</small></div>
        <div class="list card">${this.s.prompts.map((x, i) => `<div class="prow ${x.on ? '' : 'off'}">${ic('grip', 'mute')}
          <div class="ct"><b>${x.t}</b><span>${x.d.replace('{{persona}}', this.personaName)}</span></div>
          ${x.lock ? `<span class="tag mini">必需</span>` : `<button class="sw ${x.on ? 'on' : ''}" data-act="prompt" data-v="${i}"><i></i></button>`}</div>`).join('')}</div>
        <button class="btn ghost wide" data-act="toast" data-v="最终提示词约 2,140 tokens（demo）">${ic('note')}预览最终提示词</button>
      </div>`;
  }
  paramSliders(p) {
    return `${this.slider('温度 temperature', 'temp', 0, 2, 0.05, p.temp)}${this.slider('top_p', 'top_p', 0, 1, 0.01, p.top_p)}
      ${this.slider('最大回复长度', 'len', 50, 1500, 50, p.len, ' tokens')}${this.slider('上下文长度', 'ctx', 4, 128, 4, p.ctx, 'k')}
      <div class="row">${ic('chat')}<span>流式输出</span>${this.sw('stream', this.s.flags.stream)}</div>`;
  }

  scr_api() {
    const cur = PROVIDERS.find(x => x.id === this.s.provider);
    return `${this.hd('API 连接')}
      <div class="scroll pad">
        <div class="list card">${PROVIDERS.map(x => `<div class="crow" data-act="provider" data-v="${x.id}"><span class="bk-ic sk">${ic('link')}</span>
          <div class="ct"><b>${x.name}</b><span>${x.model}</span></div><span class="radio ${this.s.provider === x.id ? 'on' : ''}"></span></div>`).join('')}</div>
        <div class="sec-t">${cur.name}</div>
        <div class="card form">
          <label class="fld"><span>Base URL</span><input value="${cur.id === 'ds' ? 'https://api.deepseek.com' : ''}" placeholder="https://"></label>
          <label class="fld"><span>API Key</span><input value="${cur.id === 'ds' ? 'sk-••••••••••••3f2a' : ''}" placeholder="sk-…"></label>
          <label class="fld"><span>模型</span><input value="${cur.model}"></label>
        </div>
        <button class="btn pri wide" data-act="test">${ic('check')}测试连接</button>
        <p class="hint">与 SimpleChat 现有的多服务商配置共用，角色聊天可单独指定模型。</p>
      </div>`;
  }

  /* ================= 浮层：对话面板 ================= */
  sheetHTML() {
    const t = this.s.sheet;
    const c = this.chat(this.top.id);
    let body = '';
    if (t === 'set') {
      const used = c ? c.msgs.reduce((a, m) => a + tok(m.t || (m.sw ? m.sw[m.si] : '')), 0) + 1480 : 0;
      const pct = Math.min(100, used / (this.s.params.ctx * 10));
      body = `<div class="pcard card sk" data-act="open" data-v="personas">${av(this.s.persona, 44)}<div><small>以此身份聊天</small><b>${this.personaName}</b></div><span class="sp"></span><span class="chip sm">切换</span></div>
        <div class="sec-t">作者注释 <small>每隔几轮插入一次，用来悄悄引导剧情</small></div>
        <div class="card form"><textarea class="note-ta" rows="3" data-note="1">${esc(this.s.note)}</textarea>
          <div class="seg">${[2, 4, 6].map(d => `<button class="${this.s.noteDepth === d ? 'on' : ''}" data-act="depth" data-v="${d}">@深度 ${d}</button>`).join('')}</div></div>
        <div class="sec-t">上下文</div>
        <div class="card form"><div class="meter"><i style="width:${pct.toFixed(1)}%"></i></div>
          <div class="kv"><span>已用约 ${(used / 1000).toFixed(1)}k / ${this.s.params.ctx}k tokens</span><b>角色卡 1.2k · 世界书 0.3k</b></div></div>
        <div class="list card">
          <div class="row">${ic('volume')}<span>自动朗读角色回复</span>${this.sw('ttsAuto', this.s.flags.ttsAuto)}</div>
          <div class="row" data-act="toast" data-v="已导出为 JSONL（demo）">${ic('download')}<span>导出本次聊天</span>${ic('fwd', 'mute')}</div></div>`;
    } else if (t === 'wi') {
      const hit = new Set((c ? c.msgs : []).flatMap(m => m.wi || []));
      body = this.s.books.map((b, bi) => `<div class="sec-t">${b.name}<span class="sp"></span><button class="sw ${b.on ? 'on' : ''}" data-act="bookOn" data-v="${bi}"><i></i></button></div>
        <div class="list card ${b.on ? '' : 'off'}">${b.entries.map((e, j) => `<div class="prow ${e.on ? '' : 'off'}" data-act="entry" data-v="${bi}:${j}">
          <span class="dot ${!b.on || !e.on ? '' : e.mode === 'const' ? 'blue' : hit.has(e.t) ? 'green' : 'gray'}"></span>
          <div class="ct"><b>${e.t}</b><span>${e.mode === 'const' ? '常驻' : hit.has(e.t) ? '本轮已触发' : '待命 · ' + e.keys.join(' / ')}</span></div>
          <button class="sw ${e.on ? 'on' : ''}" data-act="entryOn" data-v="${bi}:${j}"><i></i></button></div>`).join('')}</div>`).join('');
    } else if (t === 'preset') {
      body = `${this.chips(PRESETS.map(x => x.name), PRESETS.find(x => x.id === this.s.preset).name, 'preset')}
        <div class="card form">${this.paramSliders(this.s.params)}</div>
        <button class="btn ghost wide" data-act="open" data-v="presets">${ic('layers')}提示词编排</button>`;
    } else if (t === 'mem') {
      body = `<p class="hint">角色会记住这些事，跨聊天生效。也可以在消息上长按「记住这句」。</p>
        <div class="list card">${this.s.memory.map((x, i) => `<div class="prow">${ic('bulb', 'mute')}<div class="ct"><b class="nb">${x}</b></div>
          <button class="ib sm" data-act="forget" data-v="${i}">${ic('x')}</button></div>`).join('')}</div>
        <div class="list card"><div class="row">${ic('archive')}<span>每 20 条自动总结进记忆</span>${this.sw('autoSum', this.s.flags.autoSum)}</div></div>`;
    } else if (t === 'branch') {
      body = `<p class="hint">在任意消息上点「分支」，就能从那里开一条平行剧情。</p>
        <div class="list card">${this.s.branches.map((b, i) => `<div class="crow" data-act="branchGo" data-v="${i}"><span class="bk-ic sk">${ic('branch')}</span>
          <div class="ct"><b>${b.n}</b><span>${b.d}</span></div><span class="radio ${b.cur ? 'on' : ''}"></span></div>`).join('')}</div>`;
    } else if (t && t.startsWith('entry:')) {
      const [bi, j] = t.slice(6).split(':').map(Number);
      const e = this.s.books[bi].entries[j];
      return `<div class="scrim" data-act="closeSheet"></div><div class="sheet sk"><div class="grab"></div>
        <div class="sh-h"><b>${e.t}</b><span class="sp"></span><button class="ib sm" data-act="closeSheet">${ic('x')}</button></div>
        <div class="scroll pad">
          <div class="card form"><div class="fld"><span>关键词</span><div class="keys">${e.keys.map(k => `<span class="key">${k}</span>`).join('')}<button class="key add" data-act="toast" data-v="添加关键词（demo）">＋</button></div></div>
          <label class="fld"><span>内容<small>约 ${tok(e.content)} tokens</small></span><textarea rows="4">${esc(e.content)}</textarea></label></div>
          <div class="sec-t">触发方式</div>
          <div class="seg">${['关键词', '常驻'].map(x => `<button class="${(e.mode === 'const') === (x === '常驻') ? 'on' : ''}" data-act="entryMode" data-v="${bi}:${j}:${x}">${x}</button>`).join('')}</div>
          <div class="sec-t">插入位置</div>
          <div class="seg">${['角色设定前', '角色设定后', '@深度 4'].map(x => `<button class="${e.pos === x ? 'on' : ''}" data-act="entryPos" data-v="${bi}:${j}:${x}">${x}</button>`).join('')}</div>
          <div class="card form">${this.slider('触发概率', 'prob', 0, 100, 5, 100, '%')}</div>
          <button class="btn pri wide" data-act="closeSheet">完成</button>
        </div></div>`;
    }
    return `<div class="scrim" data-act="closeSheet"></div><div class="sheet sk"><div class="grab"></div>
      <div class="sh-tabs">${SHEET_TABS.map(([k, l]) => `<button class="${t === k ? 'on' : ''}" data-act="sheet" data-v="${k}">${l}</button>`).join('')}</div>
      <div class="scroll pad">${body}</div></div>`;
  }

  callHTML() {
    const c = this.chat(this.top.id);
    const id = c && !c.group ? c.char : 'lie';
    const sec = this.s.call.t;
    return `<div class="call"><div class="call-bg">${art(id)}</div>
      <div class="call-top"><small>语音通话 · ${String(Math.floor(sec / 60)).padStart(2, '0')}:${String(sec % 60).padStart(2, '0')}</small></div>
      <div class="call-av"><span class="ring"></span><span class="ring r2"></span>${av(id, 128)}</div>
      <b class="call-n hand">${who(id).name}</b>
      <div class="call-sub">“${this.s.call.line}”</div>
      <div class="wave">${Array.from({ length: 18 }, (_, i) => `<i style="animation-delay:${(i * 0.07).toFixed(2)}s"></i>`).join('')}</div>
      <div class="call-b"><button data-act="toast" data-v="已静音（demo）">${ic('micoff')}<span>静音</span></button>
        <button class="hang" data-act="hang">${ic('phoneoff')}<span>挂断</span></button>
        <button data-act="toast" data-v="字幕已开启（demo）">${ic('caption')}<span>字幕</span></button></div></div>`;
  }

  /* ================= 交互 ================= */
  onInput(e) {
    const t = e.target;
    if (t.dataset.param) {
      const unit = t.dataset.unit || '';
      t.closest('.sld').querySelector('output').textContent = t.value + unit;
      if (t.dataset.param in this.s.params) this.s.params[t.dataset.param] = +t.value;
    } else if (t.dataset.draft) {
      this.s.draft[t.dataset.draft] = t.value;
      t.style.height = 'auto';
      t.style.height = Math.min(t.scrollHeight, 96) + 'px';
    } else if (t.dataset.note) this.s.note = t.value;
  }

  onClick(e) {
    const el = e.target.closest('[data-act]');
    if (!el || !this.root.contains(el) || el.disabled) return;
    e.stopPropagation();
    const a = el.dataset.act, v = el.dataset.v;
    const ss = this.$layer.querySelector('.sheet .scroll');
    this._sheetScroll = ss ? ss.scrollTop : null;
    const S = this.s;
    switch (a) {
      case 'tab': S.tab = v; S.stack = []; this.render(true); break;
      case 'back': this.back(); break;
      case 'toast': this.toast(v); break;
      case 'open': { const [s, id] = v.split(':'); if (S.sheet) { S.sheet = null; } this.push(s, id); break; }
      case 'filter': S.filter = v; this.render(); break;
      case 'start': this.startChat(v); break;
      case 'like': S.liked[v] = !S.liked[v]; this.toast(S.liked[v] ? '已收藏' : '已取消收藏'); this.render(); break;
      case 'sheet': S.sheet = v; S.plus = false; if (!this.$layer.querySelector('.sheet') || a === 'sheet') this._sheetScroll = null; this.renderLayer(); break;
      case 'closeSheet': S.sheet = null; this.renderLayer(); break;
      case 'plus': S.plus = !S.plus; this._stick = true; this.render(); this._stick = false; break;
      case 'send': this.send(); break;
      case 'stop': this.stopStream(); break;
      case 'quick': this.quick(v); break;
      case 'msg': S.sel = S.sel === +v ? null : +v; S.edit = null; this.render(); break;
      case 'm': this.msgAction(v, el.dataset.i); break;
      case 'editSave': this.saveEdit(); break;
      case 'editCancel': S.edit = null; this.render(); break;
      case 'swipe': this.swipe(+v); break;
      case 'regen': this.regen(); break;
      case 'speaker': { const c = this.chat(this.top.id); const opts = ['auto', ...c.group]; S.speaker = opts[(opts.indexOf(S.speaker) + 1) % opts.length]; this.render(); break; }
      case 'persona': S.persona = v; this.toast(`已切换为「${PERSONAS[v].name}」`); this.render(); break;
      case 'preset': { const p = PRESETS.find(x => x.name === v); S.preset = p.id; S.params = { ...p }; this.render(); this.renderLayer(); break; }
      case 'prompt': S.prompts[v].on = !S.prompts[v].on; this.render(); break;
      case 'flag': S.flags[v] = !S.flags[v]; el.classList.toggle('on'); break;
      case 'bookOn': S.books[v].on = !S.books[v].on; this.render(); break;
      case 'entryOn': { const [b, j] = v.split(':'); const en = S.books[b].entries[j]; en.on = !en.on; this.render(); break; }
      case 'entry': S.sheet = 'entry:' + v; this._sheetScroll = null; this.renderLayer(); break;
      case 'entryMode': { const [b, j, x] = v.split(':'); S.books[b].entries[j].mode = x === '常驻' ? 'const' : 'key'; this.render(); break; }
      case 'entryPos': { const [b, j, x] = v.split(':'); S.books[b].entries[j].pos = x; this.render(); break; }
      case 'depth': S.noteDepth = +v; this.renderLayer(); break;
      case 'forget': S.memory.splice(+v, 1); this.toast('已忘记这条记忆'); this.renderLayer(); break;
      case 'branchGo': S.branches.forEach((b, i) => b.cur = i === +v); this.toast(`已切换到「${S.branches[v].n}」`); this.renderLayer(); break;
      case 'provider': S.provider = v; this.render(); break;
      case 'test': this.toast('连接正常 · 312 ms · 模型可用'); break;
      case 'greet': S.greetIdx = +v; this.render(); break;
      case 'adv': S.adv = !S.adv; this.render(); break;
      case 'saveCard': this.toast('角色卡已保存'); this.back(); break;
      case 'call': this.startCall(); break;
      case 'hang': clearInterval(this._ct); S.call = null; this.toast('通话结束 · 已生成通话摘要'); this.renderLayer(); break;
      case 'scene': this.scene(); break;
    }
  }

  startChat(charId) {
    let c = this.s.chats.find(x => x.char === charId && !x.group);
    if (!c) {
      c = { id: 'n' + Date.now(), char: charId, time: '刚刚', msgs: [{ r: 'ai', who: charId, sw: CHARS[charId].greetings.slice(), si: 0 }] };
      this.s.chats.unshift(c);
    }
    this.push('chat', c.id);
  }

  quick(v) {
    const c = this.chat(this.top.id);
    if (!c) return;
    if (v === 'act') {
      const ta = this.$view.querySelector('.composer textarea');
      const cur = this.s.draft[c.id] || '';
      this.s.draft[c.id] = cur + '**';
      ta.value = this.s.draft[c.id];
      ta.focus();
      ta.setSelectionRange(ta.value.length - 1, ta.value.length - 1);
    } else if (v === 'cont') {
      if (this.streaming) return;
      const i = c.msgs.map(m => m.r).lastIndexOf('ai');
      if (i < 0) return;
      const m = c.msgs[i];
      const base = m.sw[m.si];
      this.stream(c, i, base + CONTINUE_TAIL, base.length);
    } else if (v === 'imp') {
      if (this.streaming) return;
      const ta = this.$view.querySelector('.composer textarea');
      let k = 0;
      this.toast('AI 正在以你的身份代写…');
      clearInterval(this._it);
      this._it = setInterval(() => {
        k += 2;
        ta.value = IMPERSONATE.slice(0, k);
        this.s.draft[c.id] = ta.value;
        if (k >= IMPERSONATE.length) clearInterval(this._it);
      }, 35);
    }
  }

  send() {
    const c = this.chat(this.top.id);
    if (!c) return;
    if (this.streaming) return this.toast('正在生成中…');
    const text = (this.s.draft[c.id] || '').trim();
    if (!text) return this.toast('先写点什么吧');
    this.s.draft[c.id] = '';
    this.s.plus = false;
    this.s.sel = null;
    c.msgs.push({ r: 'user', t: text });
    c.time = '刚刚';
    let speaker = c.group ? (this.s.speaker === 'auto' ? c.group[c.msgs.length % c.group.length] : this.s.speaker) : c.char;
    const { t, wi } = this.pickReply(speaker, text);
    c.msgs.push({ r: 'ai', who: speaker, sw: [''], si: 0, wi });
    this.stream(c, c.msgs.length - 1, t, 0, true);
  }

  pickReply(speaker, text, avoid) {
    const pool = REPLIES[speaker] || REPLIES.lie;
    let r = text ? pool.find(x => x.k && x.k.some(k => text.includes(k))) : null;
    if (!r) {
      const free = pool.filter(x => !x.k && x.t !== avoid);
      r = free.length ? free[Math.floor(Math.random() * free.length)] : pool[0];
    }
    const wi = (r.wi || []).slice();
    if (text && /祭|祭典/.test(text)) wi.push('夏日祭');
    return { t: r.t, wi };
  }

  stream(c, i, full, from = 0, newSwipe = false) {
    const m = c.msgs[i];
    this.streaming = { chat: c.id, i, who: m.who };
    let k = from;
    this._stick = true;
    this.render();
    this._stick = false;
    clearInterval(this._st);
    const speed = this.s.flags.stream ? 2 : full.length;
    this._st = setInterval(() => {
      k = Math.min(full.length, k + speed);
      m.sw[m.si] = full.slice(0, k);
      const el = this.$view.querySelector(`[data-mi="${i}"] .bub`);
      if (el) {
        el.innerHTML = fmt(m.sw[m.si], this.personaName) + '<span class="caret"></span>';
        const sc = this.$view.querySelector('.scroll');
        if (sc && sc.scrollHeight - sc.scrollTop - sc.clientHeight < 140) sc.scrollTop = sc.scrollHeight;
      }
      if (k >= full.length) this.finishStream();
    }, 28);
  }
  finishStream() {
    clearInterval(this._st);
    this.streaming = null;
    if (this.top.s === 'chat') { this._stick = true; this.render(); this._stick = false; }
  }
  stopStream() { this.finishStream(); this.toast('已停止生成'); }

  swipe(d) {
    if (this.streaming) return;
    const c = this.chat(this.top.id);
    const i = c.msgs.map(m => m.r).lastIndexOf('ai');
    const m = c.msgs[i];
    const n = m.si + d;
    if (n < 0) return;
    if (n < m.sw.length) { m.si = n; this.render(); return; }
    // 右滑到底：生成一条新回复
    const prevUser = [...c.msgs].slice(0, i).reverse().find(x => x.r === 'user');
    const { t, wi } = this.pickReply(m.who, null, m.sw[m.si]);
    m.sw.push('');
    m.si = m.sw.length - 1;
    m.wi = prevUser ? wi : m.wi;
    this.stream(c, i, t, 0);
  }
  regen() {
    if (this.streaming) return;
    const c = this.chat(this.top.id);
    const i = c.msgs.map(m => m.r).lastIndexOf('ai');
    const m = c.msgs[i];
    const { t } = this.pickReply(m.who, null, m.sw[m.si]);
    m.sw[m.si] = '';
    this.stream(c, i, t, 0);
  }

  msgAction(v, idx) {
    const c = this.chat(this.top.id);
    const i = idx != null ? +idx : this.s.sel;
    const m = c.msgs[i];
    if (!m) return;
    if (v === 'edit') { this.s.edit = i; this.s.sel = null; this.render(); this.$view.querySelector('.edit-ta')?.focus(); }
    else if (v === 'copy') { this.toast('已复制'); this.s.sel = null; this.render(); }
    else if (v === 'tts') { this.toast(`正在朗读 · ${who(m.who || this.s.persona).name}的声音`); }
    else if (v === 'branch') {
      const n = '分支 ' + (this.s.branches.length + 1);
      this.s.branches.push({ n, d: `从第 ${i + 1} 条消息分出 · ${i + 1} 条` });
      this.toast(`已从这里创建「${n}」`); this.s.sel = null; this.render();
    } else if (v === 'del') { c.msgs.splice(i, 1); this.s.sel = null; this.toast('已删除'); this.render(); }
  }
  saveEdit() {
    const c = this.chat(this.top.id);
    const m = c.msgs[this.s.edit];
    const val = this.$view.querySelector('.edit-ta').value;
    if (m.r === 'user') m.t = val; else m.sw[m.si] = val;
    this.s.edit = null;
    this.toast('已保存修改');
    this.render();
  }

  startCall() {
    const lines = ['喂？听得到吗？这边烟花声好大——', '哈哈，你声音怎么这么小，害羞啦？', '等我一下，我找个安静点的地方……', '好了！你说，我在听。'];
    let k = 0;
    this.s.plus = false;
    this.s.call = { t: 0, line: lines[0] };
    this.render();
    clearInterval(this._ct);
    this._ct = setInterval(() => {
      if (!this.s.call) return clearInterval(this._ct);
      this.s.call.t++;
      if (this.s.call.t % 3 === 0) this.s.call.line = lines[++k % lines.length];
      // 只更新计时与字幕，不整层重绘（否则入场动画每秒重放）
      const sec = this.s.call.t;
      const top = this.$layer.querySelector('.call-top small');
      const sub = this.$layer.querySelector('.call-sub');
      if (top) top.textContent = `语音通话 · ${String(Math.floor(sec / 60)).padStart(2, '0')}:${String(sec % 60).padStart(2, '0')}`;
      if (sub) sub.textContent = `“${this.s.call.line}”`;
    }, 1000);
  }

  scene() {
    const c = this.chat(this.top.id);
    if (!c) return;
    this.s.plus = false;
    const m = { r: 'img', who: c.group ? c.group[0] : c.char, done: false };
    c.msgs.push(m);
    this._stick = true; this.render(); this._stick = false;
    setTimeout(() => { m.done = true; if (this.top.s === 'chat') { this._stick = true; this.render(); this._stick = false; } }, 2400);
  }
}
