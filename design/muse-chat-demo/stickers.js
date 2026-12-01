// SimpleChat · 阿烈双向表情包原型（16 张日常核心 + 3 张打卡表情，不占 16 张名额）
// 协议格式：[[sticker:id]]（纯文本存储，零库表迁移，流式自动隐藏未闭合标签）

const STICKER_GROUPS = [
  { id: 'recent', label: '最近' },
  { id: 'core', label: '阿烈 · 16' },
  { id: 'checkin', label: '打卡 · 3' },
];

const STICKERS = [
  // ── 暖心陪伴 (4) ───────────────────────────────────────
  { id: 'alie_hug', group: 'core', label: '抱抱', emotion: '暖心安慰 · 张开双臂抱抱', img: 'assets/stickers/alie_hug.webp' },
  { id: 'alie_happy', group: 'core', label: '开心', emotion: '元气招手 · 眯眼大笑', img: 'assets/stickers/alie_happy.webp' },
  { id: 'alie_pat', group: 'core', label: '摸摸头', emotion: '伸爪顺毛 · 温柔安抚', img: 'assets/stickers/alie_pat.webp' },
  { id: 'alie_cheer', group: 'core', label: '加油', emotion: '举爪打气 · 给你撑腰', img: 'assets/stickers/alie_cheer.webp' },
  // ── 互动吐槽 (4) ───────────────────────────────────────
  { id: 'alie_confused', group: 'core', label: '疑惑', emotion: '歪头竖耳 · 脑袋问号', img: 'assets/stickers/alie_confused.webp' },
  { id: 'alie_smug', group: 'core', label: '得意', emotion: '抱臂翘嘴 · 小骄傲哼哼', img: 'assets/stickers/alie_smug.webp' },
  { id: 'alie_shy', group: 'core', label: '害羞', emotion: '双爪捂脸 · 耳朵压低', img: 'assets/stickers/alie_shy.webp' },
  { id: 'alie_sweat', group: 'core', label: '流汗', emotion: '挠头赔笑 · 尴尬滴汗', img: 'assets/stickers/alie_sweat.webp' },
  // ── 情绪共情 (4) ───────────────────────────────────────
  { id: 'alie_sad', group: 'core', label: '委屈', emotion: '耷拉耳朵 · 眼眶湿润', img: 'assets/stickers/alie_sad.webp' },
  { id: 'alie_shock', group: 'core', label: '震惊', emotion: '瞪圆眼睛 · 全身炸毛', img: 'assets/stickers/alie_shock.webp' },
  { id: 'alie_angry', group: 'core', label: '超凶', emotion: '鼓腮炸毛 · 假装生气', img: 'assets/stickers/alie_angry.webp' },
  { id: 'alie_love', group: 'core', label: '喜欢', emotion: '星星眼 · 捧小心心', img: 'assets/stickers/alie_love.webp' },
  // ── 日常场景 (4) ───────────────────────────────────────
  { id: 'alie_sleepy', group: 'core', label: '晚安', emotion: '趴臂犯困 · 吹鼻涕泡', img: 'assets/stickers/alie_sleepy.webp' },
  { id: 'alie_thinking', group: 'core', label: '思考', emotion: '托腮琢磨 · 记小本本', img: 'assets/stickers/alie_thinking.webp' },
  { id: 'alie_ok', group: 'core', label: '收到', emotion: '竖起狼爪 · 眨眼点赞', img: 'assets/stickers/alie_ok.webp' },
  { id: 'alie_eat', group: 'core', label: '干饭', emotion: '捧碗干饭 · 满脸幸福', img: 'assets/stickers/alie_eat.webp' },
  // ── 打卡表情 (3，不占 16 张日常名额) ───────────────────
  { id: 'alie_checkin_remind', group: 'checkin', label: '到点啦', emotion: '打卡表情 · 托腮提醒', img: 'assets/stickers/alie_thinking.webp' },
  { id: 'alie_checkin_watch', group: 'checkin', label: '盯——', emotion: '打卡表情 · 叉腰等你', img: 'assets/stickers/alie_checkin_watch.webp' },
  { id: 'alie_checkin_praise', group: 'checkin', label: '完成啦', emotion: '打卡表情 · 竖大拇指送小红花', img: 'assets/stickers/alie_checkin_praise.webp' },
];

const STICKER_MAP = Object.fromEntries(STICKERS.map(s => [s.id, s]));
// 流式末尾未闭合的前缀，避免逐字输出时闪现 "[[stick..."
const STICKER_PARTIAL_RE = /\[\[(?:s(?:t(?:i(?:c(?:k(?:e(?:r(?::[a-z0-9_]*)?)?)?)?)?)?)?)?\]?$|\[$/;

function stickerTilt(seed) {
  const s = String(seed || '');
  let h = 0;
  for (let i = 0; i < s.length; i++) h = ((h << 5) - h + s.charCodeAt(i)) | 0;
  const deg = ((Math.abs(h) % 9) - 4) * 0.55; // -2.2° ~ +2.2°
  return deg.toFixed(2) + 'deg';
}

function stickerTokens(raw, streaming = false) {
  const text = String(raw || "");
  if (!text.includes("[[") && !(streaming && text.endsWith("["))) return text ? [{ kind: "text", value: text }] : [];
  const parts = [];
  let cursor = 0, pos = 0, lineStart = 0;
  function appendText(value) {
    const tail = parts[parts.length - 1];
    if (tail?.kind === "text") tail.value += value;
    else parts.push({ kind: "text", value });
  }
  function addToken(start, end, id) {
    const value = text.slice(cursor, start);
    if (value) appendText(value);
    if (id && Object.hasOwn(STICKER_MAP, id)) parts.push({ kind: "sticker", id });
    cursor = end;
  }
  while (pos < text.length) {
    const char = text[pos];
    if (char === "\n") { lineStart = ++pos; continue; }
    if (char === "`" || char === "~") {
      let end = pos + 1;
      while (text[end] === char) end++;
      const run = end - pos;
      const fence = run >= 3 && /^ {0,3}$/.test(text.slice(lineStart, pos));
      if (fence) {
        const closing = new RegExp("^ {0,3}" + char + "{" + run + ",}[ \\t]*\\r?$", "gm");
        const newline = text.indexOf("\n", end);
        if (newline === -1) break;
        closing.lastIndex = newline + 1;
        if (!closing.exec(text)) break;
        pos = closing.lastIndex;
        lineStart = text.lastIndexOf("\n", pos - 1) + 1;
        continue;
      }
      if (char === "`") {
        const runs = /`+/g;
        runs.lastIndex = end;
        const paragraphEnd = text.indexOf("\n\n", end);
        let match;
        while ((match = runs.exec(text))) {
          if (paragraphEnd >= 0 && match.index >= paragraphEnd) break;
          if (match[0].length === run) { end = runs.lastIndex; break; }
        }
        lineStart = text.lastIndexOf("\n", end - 1) + 1;
      }
      pos = end;
      continue;
    }
    if (char === "[" && text[pos + 1] === "[") {
      const mark = /\[\[sticker:([a-z0-9_]+)\]\]/y;
      mark.lastIndex = pos;
      const match = mark.exec(text);
      if (match) { addToken(pos, mark.lastIndex, match[1]); pos = mark.lastIndex; continue; }
      if (streaming && STICKER_PARTIAL_RE.exec(text.slice(pos))?.index === 0) {
        addToken(pos, text.length); break;
      }
    } else if (streaming && char === "[" && pos === text.length - 1) {
      addToken(pos, text.length); break;
    }
    pos++;
  }
  if (cursor < text.length) appendText(text.slice(cursor));
  return parts;
}

function stickerPlainText(raw, labels = false) {
  return stickerTokens(raw).map(p => p.kind === "text" ? p.value :
    labels ? "[表情: " + STICKER_MAP[p.id].label + "]" : "").join("");
}

function stripAllStickers(raw) { return stickerPlainText(raw); }
function stripStickersForSpeech(raw) { return stripAllStickers(raw).trimEnd(); }
function formatStickersForPreview(raw) { return stickerPlainText(raw, true).replace(/\s+/g, " ").trim(); }
function hasMessageSticker(raw) { return stickerTokens(raw).some(p => p.kind === "sticker"); }

function parseStickerMessage(raw, streaming) {
  const clean = stickerTokens(raw, streaming);

  const stickers = clean.filter(t => t.kind === 'sticker');
  const hasText = clean.some(t => t.kind === 'text' && t.value.trim().length > 0);

  if (!hasText && stickers.length > 0) {
    return { mode: 'pure', stickers: stickers.map(s => s.id), parts: [], trailing: [] };
  }

  // 把位于最末尾的连续表情拆出来，贴在气泡外下方（像真人在发完文字后补发表情）
  const body = clean.slice();
  const trailing = [];
  while (body.length) {
    const tail = body[body.length - 1];
    if (tail.kind === 'text' && !tail.value.trim()) {
      body.pop();
    } else if (tail.kind === 'sticker') {
      trailing.unshift(body.pop().id);
    } else {
      break;
    }
  }
  // 去掉正文末尾多余换行
  if (body.length && body[body.length - 1].kind === 'text') {
    body[body.length - 1].value = body[body.length - 1].value.replace(/\s+$/, '');
  }

  return { mode: 'mixed', stickers: [], parts: body, trailing };
}

/* ---------- 手绘蜡笔占位草图 SVG（仅给未实绘的 18 个槽位；alie_hug 直接展示真实实绘样图） ---------- */
function stickerSketchSVG(id) {
  const headBase = `
    <g stroke="#3a2e2a" stroke-width="4.4" stroke-linecap="round" stroke-linejoin="round" filter="url(#crayon-s)">
      <!-- 贴纸暖米白外描边底层 -->
      <path d="M27 42 L24 19 L43 29 Q54 19 64 21 Q74 19 85 29 L104 19 L101 42 Q112 56 108 75 Q102 98 64 100 Q26 98 20 75 Q16 56 27 42 Z"
        fill="#faf4e8" stroke="#faf4e8" stroke-width="14"/>
      <!-- 狼头主体 -->
      <path d="M27 42 L24 19 L43 29 L53 19 L61 25 L70 18 L78 27 L86 29 L104 19 L101 35 L97 38 L101 42 Q112 56 108 75 Q102 98 64 100 Q26 98 20 75 Q16 56 27 42 Z"
        fill="#7c7067"/>
      <!-- 耳朵内侧 -->
      <path d="M30 37 L29 26 L39 32 Z" fill="#f3dfc9" stroke="none"/>
      <path d="M98 37 L99 26 L89 32 Z" fill="#f3dfc9" stroke="none"/>
      <!-- 奶油白下半脸颊 -->
      <path d="M23 72 Q30 62 46 66 Q64 56 82 66 Q98 62 105 72 Q99 96 64 98 Q29 96 23 72 Z" fill="#f7f0e2" stroke="none"/>
      <!-- 重新勾一下外轮廓免得白脸压住线 -->
      <path d="M27 42 L24 19 L43 29 L53 19 L61 25 L70 18 L78 27 L86 29 L104 19 L101 35 L97 38 L101 42 Q112 56 108 75 Q102 98 64 100 Q26 98 20 75 Q16 56 27 42 Z"
        fill="none"/>
      <!-- 粗白眉 -->
      <path d="M37 47 Q46 42 54 47 Q47 52 38 51 Z" fill="#f7f0e2" stroke-width="2.6"/>
      <path d="M91 47 Q82 42 74 47 Q81 52 90 51 Z" fill="#f7f0e2" stroke-width="2.6"/>
      <!-- 三处标志小伤疤 -->
      <path d="M44 41 L43 52" stroke="#9e6d53" stroke-width="2.6"/>
      <path d="M55 61 Q64 58 73 61" stroke="#9e6d53" stroke-width="2.6" fill="none"/>
      <path d="M87 63 L94 74" stroke="#9e6d53" stroke-width="2.6"/>
      <!-- 腮红 -->
      <ellipse cx="36" cy="74" rx="8" ry="4.5" fill="#e9a495" opacity=".7" stroke="none"/>
      <ellipse cx="92" cy="74" rx="8" ry="4.5" fill="#e9a495" opacity=".7" stroke="none"/>
      <!-- 鼻子 -->
      <ellipse cx="64" cy="67" rx="6.2" ry="4" fill="#2f2724" stroke="none"/>
      <ellipse cx="62" cy="65.8" rx="1.8" ry=".9" fill="#fffdf8" opacity=".6" stroke="none"/>
    </g>`;

  const exprs = {
    alie_happy: `
      <path d="M42 58 Q48 52 54 58 M74 58 Q80 52 86 58" fill="none" stroke="#3a2e2a" stroke-width="4" stroke-linecap="round"/>
      <path d="M49 76 Q64 92 79 76 Q64 78 49 76 Z" fill="#d9896b" stroke="#3a2e2a" stroke-width="3.2" stroke-linejoin="round"/>
      <path d="M104 64 Q117 62 117 77 Q115 92 100 92 Q92 84 96 72 Z" fill="#7c7067" stroke="#3a2e2a" stroke-width="3.6"/>
      <circle cx="107" cy="80" r="4.5" fill="#3a2e2a"/>`,
    alie_pat: `
      <path d="M42 58 Q48 52 54 58 M74 58 Q80 52 86 58" fill="none" stroke="#3a2e2a" stroke-width="4" stroke-linecap="round"/>
      <path d="M54 77 Q64 85 74 77" fill="none" stroke="#3a2e2a" stroke-width="3.6" stroke-linecap="round"/>
      <path d="M84 95 Q102 88 112 96 Q114 110 96 112 Q82 108 84 95 Z" fill="#7c7067" stroke="#3a2e2a" stroke-width="3.6"/>
      <path d="M102 18 L106 24 M112 22 L110 29" stroke="#e07a4f" stroke-width="3" stroke-linecap="round"/>`,
    alie_cheer: `
      <path d="M42 58 Q48 52 54 58 M74 58 Q80 52 86 58" fill="none" stroke="#3a2e2a" stroke-width="4" stroke-linecap="round"/>
      <path d="M50 76 Q64 91 78 76 Z" fill="#d9896b" stroke="#3a2e2a" stroke-width="3.2"/>
      <circle cx="18" cy="70" r="10" fill="#7c7067" stroke="#3a2e2a" stroke-width="3.6"/>
      <circle cx="110" cy="70" r="10" fill="#7c7067" stroke="#3a2e2a" stroke-width="3.6"/>
      <path d="M18 42 L21 48 L27 49 L22 53 L23 59 L18 56 L13 59 L14 53 L9 49 L15 48 Z" fill="#f0c96a" stroke="#3a2e2a" stroke-width="2"/>`,
    alie_confused: `
      <circle cx="48" cy="58" r="4.8" fill="#3a2e2a"/><circle cx="46.5" cy="56.5" r="1.5" fill="#fffdf8"/>
      <circle cx="80" cy="58" r="4.8" fill="#3a2e2a"/><circle cx="78.5" cy="56.5" r="1.5" fill="#fffdf8"/>
      <path d="M58 80 Q64 76 70 80" fill="none" stroke="#3a2e2a" stroke-width="3.4" stroke-linecap="round"/>
      <path d="M106 22 Q115 18 115 26 Q115 31 109 34 L109 38" fill="none" stroke="#e07a4f" stroke-width="4.2" stroke-linecap="round"/>
      <circle cx="109" cy="45" r="2.6" fill="#e07a4f"/>`,
    alie_smug: `
      <path d="M40 55 L56 57 M72 57 L88 55" stroke="#3a2e2a" stroke-width="3.6" stroke-linecap="round"/>
      <circle cx="48" cy="60" r="4" fill="#3a2e2a"/><circle cx="80" cy="60" r="4" fill="#3a2e2a"/>
      <path d="M52 78 Q65 86 78 75" fill="none" stroke="#3a2e2a" stroke-width="3.6" stroke-linecap="round"/>
      <path d="M71 78 L75 84 L77 77" fill="#fffdf8" stroke="#3a2e2a" stroke-width="2.2"/>`,
    alie_shy: `
      <path d="M42 59 Q48 63 54 59 M74 59 Q80 63 86 59" fill="none" stroke="#3a2e2a" stroke-width="3.8" stroke-linecap="round"/>
      <ellipse cx="44" cy="86" rx="14" ry="12" fill="#7c7067" stroke="#3a2e2a" stroke-width="3.8"/>
      <ellipse cx="84" cy="86" rx="14" ry="12" fill="#7c7067" stroke="#3a2e2a" stroke-width="3.8"/>`,
    alie_sweat: `
      <path d="M42 57 Q48 53 54 57 M74 57 Q80 53 86 57" fill="none" stroke="#3a2e2a" stroke-width="3.8" stroke-linecap="round"/>
      <path d="M53 80 Q58 76 64 80 Q70 76 75 80" fill="none" stroke="#3a2e2a" stroke-width="3.4" stroke-linecap="round"/>
      <path d="M104 34 Q112 46 104 52 Q96 46 104 34 Z" fill="#89c4e1" stroke="#3a2e2a" stroke-width="2.8"/>`,
    alie_sad: `
      <circle cx="48" cy="60" r="5" fill="#3a2e2a"/><circle cx="46" cy="58" r="2" fill="#fffdf8"/>
      <circle cx="80" cy="60" r="5" fill="#3a2e2a"/><circle cx="78" cy="58" r="2" fill="#fffdf8"/>
      <path d="M54 83 Q64 76 74 83" fill="none" stroke="#3a2e2a" stroke-width="3.6" stroke-linecap="round"/>
      <path d="M40 67 Q36 74 41 76 Q45 74 40 67 Z" fill="#89c4e1" stroke="#3a2e2a" stroke-width="2"/>`,
    alie_shock: `
      <circle cx="47" cy="58" r="7" fill="#fffdf8" stroke="#3a2e2a" stroke-width="3.2"/><circle cx="47" cy="58" r="2.6" fill="#3a2e2a"/>
      <circle cx="81" cy="58" r="7" fill="#fffdf8" stroke="#3a2e2a" stroke-width="3.2"/><circle cx="81" cy="58" r="2.6" fill="#3a2e2a"/>
      <ellipse cx="64" cy="82" rx="8" ry="9" fill="#d9896b" stroke="#3a2e2a" stroke-width="3.2"/>
      <path d="M14 26 L20 34 M114 26 L108 34 M64 6 L64 13" stroke="#e07a4f" stroke-width="3.6" stroke-linecap="round"/>`,
    alie_angry: `
      <path d="M40 53 L55 59 M88 53 L73 59" stroke="#3a2e2a" stroke-width="4" stroke-linecap="round"/>
      <circle cx="48" cy="60" r="3.8" fill="#3a2e2a"/><circle cx="80" cy="60" r="3.8" fill="#3a2e2a"/>
      <path d="M52 82 Q64 75 76 82" fill="none" stroke="#3a2e2a" stroke-width="3.8" stroke-linecap="round"/>
      <path d="M100 18 L106 24 L112 18 M100 30 L106 24 L112 30" fill="none" stroke="#c8463b" stroke-width="3.2" stroke-linecap="round"/>`,
    alie_love: `
      <path d="M47 51 L49 56 L55 57 L50 60 L51 66 L47 63 L43 66 L44 60 L39 57 L45 56 Z" fill="#f0c96a" stroke="#3a2e2a" stroke-width="2.2"/>
      <path d="M81 51 L83 56 L89 57 L84 60 L85 66 L81 63 L77 66 L78 60 L73 57 L79 56 Z" fill="#f0c96a" stroke="#3a2e2a" stroke-width="2.2"/>
      <path d="M52 77 Q64 89 76 77" fill="none" stroke="#3a2e2a" stroke-width="3.6" stroke-linecap="round"/>
      <path d="M64 109 C54 102 48 94 53 89 C57 85 62 88 64 92 C66 88 71 85 75 89 C80 94 74 102 64 109 Z" fill="#e07a4f" stroke="#3a2e2a" stroke-width="2.8"/>`,
    alie_sleepy: `
      <path d="M41 59 Q48 64 55 59 M73 59 Q80 64 87 59" fill="none" stroke="#3a2e2a" stroke-width="3.8" stroke-linecap="round"/>
      <path d="M56 79 Q64 84 72 79" fill="none" stroke="#3a2e2a" stroke-width="3.4" stroke-linecap="round"/>
      <circle cx="80" cy="77" r="7.5" fill="#d6eaf3" stroke="#5b8ba3" stroke-width="2.4" opacity=".9"/>
      <text x="98" y="34" font-size="16" font-weight="700" fill="#7d62a6">Z</text><text x="109" y="23" font-size="12" font-weight="700" fill="#7d62a6">z</text>`,
    alie_thinking: `
      <circle cx="48" cy="58" r="4.6" fill="#3a2e2a"/><circle cx="80" cy="58" r="4.6" fill="#3a2e2a"/>
      <path d="M57 79 Q64 81 71 78" fill="none" stroke="#3a2e2a" stroke-width="3.4" stroke-linecap="round"/>
      <ellipse cx="86" cy="96" rx="13" ry="10" fill="#7c7067" stroke="#3a2e2a" stroke-width="3.6"/>
      <circle cx="105" cy="30" r="3" fill="#e07a4f"/><circle cx="113" cy="22" r="4.5" fill="#e07a4f"/>`,
    alie_ok: `
      <path d="M42 58 Q48 52 54 58 M74 58 Q80 52 86 58" fill="none" stroke="#3a2e2a" stroke-width="4" stroke-linecap="round"/>
      <path d="M52 77 Q64 88 76 77" fill="none" stroke="#3a2e2a" stroke-width="3.6" stroke-linecap="round"/>
      <circle cx="105" cy="86" r="13" fill="#6b9150" stroke="#3a2e2a" stroke-width="3"/>
      <path d="M99 86 L103 91 L112 81" fill="none" stroke="#fffdf8" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"/>`,
    alie_eat: `
      <path d="M42 58 Q48 52 54 58 M74 58 Q80 52 86 58" fill="none" stroke="#3a2e2a" stroke-width="4" stroke-linecap="round"/>
      <path d="M54 78 Q64 86 74 78" fill="none" stroke="#3a2e2a" stroke-width="3.4" stroke-linecap="round"/>
      <path d="M40 94 H88 Q85 113 64 113 Q43 113 40 94 Z" fill="#e07a4f" stroke="#3a2e2a" stroke-width="3.4"/>
      <path d="M45 94 Q54 84 64 88 Q74 84 83 94 Z" fill="#fffdf8" stroke="#3a2e2a" stroke-width="2.6"/>`,
    alie_checkin_remind: `
      <circle cx="48" cy="58" r="4.8" fill="#3a2e2a"/><circle cx="46.5" cy="56.5" r="1.6" fill="#fffdf8"/>
      <circle cx="80" cy="58" r="4.8" fill="#3a2e2a"/><circle cx="78.5" cy="56.5" r="1.6" fill="#fffdf8"/>
      <path d="M54 78 Q64 86 74 78" fill="none" stroke="#3a2e2a" stroke-width="3.6" stroke-linecap="round"/>
      <circle cx="100" cy="95" r="13" fill="#f3d7a0" stroke="#3a2e2a" stroke-width="3"/>
      <path d="M100 87v8l5 3" fill="none" stroke="#3a2e2a" stroke-width="3" stroke-linecap="round"/>`,
    alie_checkin_watch: `
      <circle cx="47" cy="58" r="7.5" fill="#fffdf8" stroke="#3a2e2a" stroke-width="3.4"/><circle cx="48" cy="58" r="3.4" fill="#3a2e2a"/>
      <circle cx="81" cy="58" r="7.5" fill="#fffdf8" stroke="#3a2e2a" stroke-width="3.4"/><circle cx="80" cy="58" r="3.4" fill="#3a2e2a"/>
      <path d="M54 81 H74" stroke="#3a2e2a" stroke-width="3.6" stroke-linecap="round"/>
      <path d="M12 52 L22 56 M12 62 L22 62 M116 52 L106 56 M116 62 L106 62" stroke="#e07a4f" stroke-width="3.2" stroke-linecap="round"/>`,
    alie_checkin_praise: `
      <path d="M42 58 Q48 52 54 58 M74 58 Q80 52 86 58" fill="none" stroke="#3a2e2a" stroke-width="4" stroke-linecap="round"/>
      <path d="M50 76 Q64 91 78 76 Z" fill="#d9896b" stroke="#3a2e2a" stroke-width="3.2"/>
      <!-- 小红花勋章 -->
      <g transform="translate(102, 92)">
        <circle cx="0" cy="-9" r="6" fill="#e07a4f" stroke="#3a2e2a" stroke-width="2.2"/>
        <circle cx="8.5" cy="-3" r="6" fill="#e07a4f" stroke="#3a2e2a" stroke-width="2.2"/>
        <circle cx="5.2" cy="7" r="6" fill="#e07a4f" stroke="#3a2e2a" stroke-width="2.2"/>
        <circle cx="-5.2" cy="7" r="6" fill="#e07a4f" stroke="#3a2e2a" stroke-width="2.2"/>
        <circle cx="-8.5" cy="-3" r="6" fill="#e07a4f" stroke="#3a2e2a" stroke-width="2.2"/>
        <circle cx="0" cy="0" r="6.5" fill="#f0c96a" stroke="#3a2e2a" stroke-width="2.2"/>
      </g>`,
  };

  return `<svg class="st-svg" viewBox="0 0 128 128" aria-hidden="true">${headBase}<g filter="url(#crayon-s)">${exprs[id] || exprs.alie_happy}</g></svg>`;
}

function stickerMediaHTML(id, sizeClass = '') {
  const st = STICKER_MAP[id];
  if (!st) return '';
  if (st.img) {
    return `<img class="st-img ${sizeClass}" src="${st.img}" alt="${esc(st.label)}" draggable="false">`;
  }
  return stickerSketchSVG(id);
}

// 用户发单个表情时，阿烈的专属双向回应（会结合所发表情语义回复 + 回发合适表情）
const STICKER_REPLIES = {
  alie_hug: {
    think: 2,
    thoughts: '对方发来「抱抱」表情（以极简语义传入，仅占 ~6 tokens）。先稳稳接住，再张开手臂回抱过去。',
    v: ['*阿烈立刻迈步迎上来，稳稳张开双臂把你接住。* 怎么啦，今天辛苦了吧？别客气，**多靠一会儿也没关系**～\n\n[[sticker:alie_hug]]'],
    qr: ['谢谢阿烈，好多了', '今天差点忘打卡'],
  },
  alie_happy: {
    think: 1,
    thoughts: '对方发来「开心」表情，状态很好！顺着好心情一起乐一乐。',
    v: ['哈哈，看你这么开心，我尾巴都要摇成电风扇啦！*他举着团扇晃了晃。* 有什么好事快讲给我听听？\n\n[[sticker:alie_happy]]'],
    qr: ['刚打完卡啦', '明天一起去夏日祭！'],
  },
  alie_pat: {
    think: 1,
    thoughts: '对方发来「摸摸头」表情，阿烈被摸头会有点害羞但又很受用。',
    v: ['呜……*阿烈耳朵一下折下去半截，脸颊泛红。* 别、别突然摸我脑袋啊，毛都要被你揉乱了……不过……**再摸两下也行**。\n\n[[sticker:alie_shy]]'],
    qr: ['再摸两下～', '哈哈哈脸红了'],
  },
  alie_cheer: {
    think: 2,
    thoughts: '对方发来「加油」表情，一起打气！',
    v: ['收到这份元气！*阿烈握拳在胸口敲了两下。* 不管今天要闯什么关，**我都在后面给你撑腰**，冲就完事了！\n\n[[sticker:alie_cheer]]'],
    qr: ['冲鸭！', '帮我写段 Kotlin 协程代码'],
  },
  alie_confused: {
    think: 2,
    thoughts: '对方发来「疑惑」表情，先确认是不是哪里没讲明白。',
    v: ['嗯？*阿烈跟着歪了歪脑袋，尖耳朵一抖。* 是我刚才没说明白，还是遇到什么拿不准的事啦？说出来我帮你一起琢磨！\n\n[[sticker:alie_thinking]]'],
    qr: ['帮我解释一下', '没事，逗你玩呢'],
  },
  alie_smug: {
    think: 1,
    thoughts: '对方在得意洋洋，顺着逗他两句。',
    v: ['哦哟——*阿烈抱起手臂扬了扬眉。* 这么神气，看来今天完成了一件了不起的大事？快亮出来让我夸夸！\n\n[[sticker:alie_smug]]'],
    qr: ['我今天按计划打卡了！', '捞金鱼一定赢你'],
  },
  alie_shy: {
    think: 1,
    thoughts: '对方害羞了，温柔顺毛别起哄。',
    v: ['哎呀别躲呀～*阿烈放轻了嗓门，弯下腰朝你笑。* 害羞的样子也很可爱嘛，慢慢说，我不催你。\n\n[[sticker:alie_pat]]'],
    qr: ['阿烈真好', '抱抱！'],
  },
  alie_sweat: {
    think: 2,
    thoughts: '对方有点小尴尬或出岔子了，先稳住情绪。',
    v: ['哈哈没事没事！*阿烈挠了挠后脑勺。* 谁还没个手滑的时候——上次我挂灯笼还差点把自己缠进去呢。说吧，怎么补救？\n\n[[sticker:alie_ok]]'],
    qr: ['今天差点忘打卡', '没事搞定啦'],
  },
  alie_sad: {
    think: 2,
    thoughts: '对方发来「委屈」表情，情绪低落。不要讲大道理，立刻给陪伴和抱抱。',
    v: ['哎呀……怎么耳朵都耷拉下来了？*阿烈赶紧凑近，轻轻把你揽进怀里拍拍背。*\n\n委屈就倒给我听吧，不管什么事，**我都站你这边**。\n\n[[sticker:alie_hug]]'],
    qr: ['抱一会儿就好', '陪我聊点开心的'],
  },
  alie_shock: {
    think: 1,
    thoughts: '对方发来「震惊」表情，肯定有大消息！',
    v: ['怎么了怎么了？！*阿烈尾巴毛一下全竖起来了。* 发生什么大反转了，快展开讲讲！\n\n[[sticker:alie_shock]]'],
    qr: ['给你看个好玩的', '虚惊一场哈哈'],
  },
  alie_angry: {
    think: 2,
    thoughts: '对方生气了，先共情站队、帮着一起吐槽消气。',
    v: ['哼！是谁惹你不开心了？*阿烈撸起不存在的袖子，一脸认真。* 你先消消气，喝口水，**我陪你一起吐槽**！\n\n[[sticker:alie_angry]]'],
    qr: ['其实也没啥大事', '抱抱我就消气了'],
  },
  alie_love: {
    think: 1,
    thoughts: '对方发来喜欢/星星眼，开心回应。',
    v: ['嘿嘿，这颗小心心我稳稳接住啦！*阿烈眯起眼睛，脸颊红扑扑的。* 你也是我最惦记的人呀。\n\n[[sticker:alie_love]]'],
    qr: ['阿烈晚安', '明天夏日祭见'],
  },
  alie_sleepy: {
    think: 1,
    thoughts: '对方困了，催促早点休息并温柔道晚安。',
    v: ['已经困得睁不开眼了吧～*阿烈压低声音，替你把灯调暗。* 手机放旁边吧，**晚安，做个好梦**，明天醒来我还在。\n\n[[sticker:alie_sleepy]]'],
    qr: ['晚安阿烈～', '明天见'],
  },
  alie_thinking: {
    think: 2,
    thoughts: '对方在思考问题，表达愿意一起头脑风暴。',
    v: ['在琢磨什么难题呢？*阿烈掏出随身的小本子和铅笔。* 把你的想法扔过来，咱们一起拆开看看！\n\n[[sticker:alie_thinking]]'],
    qr: ['帮我写段 Kotlin 协程代码', '规划一下明天行程'],
  },
  alie_ok: {
    think: 1,
    thoughts: '对方确认收到，干脆利落回应。',
    v: ['妥妥的！*阿烈竖起狼爪比了个 OK。* 有需要随时喊我。\n\n[[sticker:alie_ok]]'],
    qr: ['好嘞！', '记得提醒我打卡'],
  },
  alie_eat: {
    think: 1,
    thoughts: '对方在干饭/分享吃的，热情呼应顺便关心饮食。',
    v: ['哇，干饭时间最神圣了！*阿烈闻着味儿似的吸了吸鼻子。* 多吃点热乎的，**吃完别忘了喝口温水**哦～\n\n[[sticker:alie_eat]]'],
    qr: ['今天吃得好饱', '章鱼烧分你一半'],
  },
  alie_checkin_remind: {
    think: 1,
    thoughts: '提醒贴纸表达关心，陪对方查自己的计划。',
    v: ['收到你的提醒贴纸啦。*阿烈摊开手账。* 想一起看一下你设好的提醒时间吗？\n\n[[sticker:alie_ok]]'],
    qr: ['看看今天的打卡', '给我一个抱抱'],
  },
  alie_checkin_watch: {
    think: 1,
    thoughts: '回应贴纸的逗趣语气，陪对方查看记录。',
    v: ['*阿烈眨了眨眼，认真地看过来。* 我在呢。需要的话，一起翻翻今天的手账吧。\n\n[[sticker:alie_checkin_watch]]'],
    qr: ['看看今天的打卡', '哈哈哈别盯了'],
  },
  alie_checkin_praise: {
    think: 1,
    thoughts: '回应这份鼓励。',
    v: ['收到你的小红花啦！*阿烈也递来一朵。* 这朵送给认真照顾自己的你。\n\n[[sticker:alie_checkin_praise]]'],
    qr: ['谢谢阿烈的小红花', '给我一个抱抱'],
  },
};
