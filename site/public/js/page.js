(() => {
  const root = document.documentElement;
  const $ = (id) => document.getElementById(id);
  const save = (key, value) => { try { localStorage.setItem(key, value); } catch {} };
  const calm = matchMedia("(prefers-reduced-motion: reduce)");
  const en = () => root.dataset.lang === "en";
  const t = (pair) => pair[en() ? 1 : 0];

  // ── 语言：页面写的是中文，英文放在旁边的 data-en 里 ──
  const zhHtml = new Map(), zhAttr = [];
  document.querySelectorAll("[data-en]").forEach((el) => zhHtml.set(el, el.innerHTML));
  for (const [data, attr] of [["data-en-label", "aria-label"], ["data-en-alt", "alt"]]) {
    document.querySelectorAll(`[${data}]`).forEach((el) => zhAttr.push([el, attr, el.getAttribute(attr), el.getAttribute(data)]));
  }
  const onLang = [];
  function setLang(lang) {
    root.dataset.lang = lang;
    root.lang = en() ? "en" : "zh-CN";
    document.title = en() ? "Fu chat, an AI chat app that lives in a crayon journal" : "Fu chat，住在手账里的安卓 AI 聊天应用";
    zhHtml.forEach((html, el) => { el.innerHTML = en() ? el.dataset.en : html; });
    zhAttr.forEach(([el, attr, zh, other]) => el.setAttribute(attr, en() ? other : zh));
    $("lang").textContent = en() ? "中文" : "English";
    $("lang").lang = en() ? "zh-CN" : "en";
    onLang.forEach((fn) => fn());
  }
  $("lang").onclick = () => { setLang(en() ? "zh" : "en"); save("fu-lang", root.dataset.lang); };

  // ── 蜡笔描边：和 App 的 Crayon.kt 一样，沿轮廓取点，再用平滑噪声把点推开一点 ──
  const lattice = (x, y, seed) => {
    let h = (Math.imul(x, 374761393) + Math.imul(y, 668265263) + Math.imul(seed, 1442695041)) | 0;
    h = Math.imul(h ^ (h >>> 13), 1274126177);
    return ((h ^ (h >>> 16)) & 0xffff) / 32767.5 - 1;
  };
  const octave = (x, y, seed) => {
    const x0 = Math.floor(x), y0 = Math.floor(y), ease = (v) => v * v * (3 - 2 * v), fx = ease(x - x0), fy = ease(y - y0);
    const row = (j) => { const a = lattice(x0, y0 + j, seed); return a + (lattice(x0 + 1, y0 + j, seed) - a) * fx; };
    return row(0) + (row(1) - row(0)) * fy;
  };
  const noise = (x, y, seed) => octave(x, y, seed) * .7 + octave(x * 2.03 + 17.1, y * 2.03 - 5.3, seed + 101) * .3;
  const pen = document.createElementNS("http://www.w3.org/2000/svg", "path");
  function drawEdge(box) {
    const w = box.offsetWidth, h = box.offsetHeight;
    if (!w || !h) return;
    const css = getComputedStyle(box), bold = box.classList.contains("phone") ? 3 : 2;
    const [tl, tr, br, bl] = ["TopLeft", "TopRight", "BottomRight", "BottomLeft"].map((corner) => {
      const [rx, ry = rx] = css[`border${corner}Radius`].split(" ");
      const px = (v, side) => (v.endsWith("%") ? parseFloat(v) / 100 * side : parseFloat(v));
      return [px(rx, w), px(ry, h)];
    });
    const a = 3, r = w + 1, b = h + 1;
    pen.setAttribute("d", `M${a + tl[0]} ${a}H${r - tr[0]}A${tr} 0 0 1 ${r} ${a + tr[1]}V${b - br[1]}A${br} 0 0 1 ${r - br[0]} ${b}H${a + bl[0]}A${bl} 0 0 1 ${a} ${b - bl[1]}V${a + tl[1]}A${tl} 0 0 1 ${a + tl[0]} ${a}Z`);
    const length = pen.getTotalLength(), count = Math.ceil(length / 4), seed = (w * 7 + h) % 97;
    let line = "";
    for (let i = 0; i < count; i++) {
      const { x, y } = pen.getPointAtLength(length * i / count);
      line += `${i ? "L" : "M"}${(x + noise(x * .045, y * .045, seed) * 1.5).toFixed(1)} ${(y + noise(x * .045 + 31.7, y * .045 - 12.9, seed + 7) * 1.5).toFixed(1)}`;
    }
    const svg = `<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 ${w + 4} ${h + 4}' preserveAspectRatio='none'><path d='${line}Z' fill='none' stroke='#000' stroke-width='${bold}' stroke-linejoin='round'/></svg>`;
    box.style.setProperty("--edge", `url("data:image/svg+xml,${encodeURIComponent(svg)}")`);
    box.classList.add("edged");
  }
  const edges = new ResizeObserver((seen) => seen.forEach((entry) => drawEdge(entry.target)));
  const watchEdges = (parent) => parent.querySelectorAll(".btn,.round,.bub,.ask,.phone,.canvas,.switch").forEach((box) => edges.observe(box));
  watchEdges(document);

  // ── 日夜 ──
  function setTheme(theme) {
    root.dataset.theme = theme;
    document.querySelectorAll("[data-theme-to]").forEach((b) => b.setAttribute("aria-pressed", b.dataset.themeTo === theme));
  }
  const pickTheme = (theme) => { setTheme(theme); save("fu-theme", theme); };
  $("theme").onclick = () => pickTheme(root.dataset.theme === "day" ? "night" : "day");
  document.querySelectorAll("[data-theme-to]").forEach((b) => { b.onclick = () => pickTheme(b.dataset.themeTo); });
  setTheme(root.dataset.theme);

  // ── 开屏 ──
  const DAY = 864e5, FIRST = Date.UTC(2024, 0, 1), LAST = Date.UTC(2040, 11, 31);
  const SEASONS = ["SPRING", "SUMMER", "AUTUMN", "WINTER"];
  const parts = (time) => { const d = new Date(time); return [d.getUTCFullYear(), d.getUTCMonth() + 1, d.getUTCDate()]; };
  const occasion = (time) => window.fuOccasion(...parts(time));
  const now = new Date();
  let day = Math.min(LAST, Math.max(FIRST, Date.UTC(now.getFullYear(), now.getMonth(), now.getDate())));
  let turn = 0;

  const HEART = "M0 10C-26-6-7-17 0-7 7-17 26-6 0 10Z", LEAF = "M-10 7Q-11-6 11-9 9 10-10 7Z";
  const SHAPES = {
    LEAVES: (c) => `<path fill="${c}" d="${LEAF}"/>`,
    HEARTS: (c) => `<path fill="${c}" d="${HEART}"/>`,
    PAWS: (c) => `<g fill="${c}"><circle cy="4" r="6"/><circle cx="-9" cy="-1" r="2.7"/><circle cx="9" cy="-1" r="2.7"/><circle cx="-3.6" cy="-7" r="2.9"/><circle cx="3.6" cy="-7" r="2.9"/></g>`,
    BUBBLES: (c) => `<circle r="10" fill="${c}" fill-opacity=".21" stroke="${c}" stroke-width="1.8"/><circle cx="-3" cy="-4" r="2.7" fill="#fff"/>`,
    PETALS: (c) => [0, 1, 2, 3, 4].map((i) => `<circle cy="-6" r="4.6" fill="${c}" transform="rotate(${i * 72})"/>`).join("") + `<circle r="3" fill="#ffe48c"/>`,
    SNOW: (c) => [0, 60, 120].map((a) => `<path stroke="${c}" stroke-width="3" d="M-10 0H10" transform="rotate(${a})"/>`).join(""),
    STARS: (c) => `<circle r="6" fill="${c}"/>`,
  };
  SHAPES.QUIET = SHAPES.LEAVES;
  SHAPES.CONFETTI = SHAPES.STARS;
  const SECOND = { QUIET: "#89b862", SNOW: "#89c9e3", BUBBLES: "#89c9e3", PETALS: "#fca3ab" };
  function flourish(kind, accent) {
    const drift = { LEAVES: 24, SNOW: 24, PETALS: 24, QUIET: 24, BUBBLES: -31 }[kind] ?? -9;
    const second = SECOND[kind] || "#ffb635";
    const mark = (x, y, size, angle, color) => `<g><g transform="translate(${x} ${y + drift}) rotate(${angle}) scale(${size})">${SHAPES[kind](color)}</g></g>`;
    const inside = kind === "HEARTS" || kind === "CONFETTI" ? `<path fill="${accent}" d="${HEART}"/>`
      : [-10, 0, 10].map((x) => `<circle cx="${x}" cy="-1" r="3.1" fill="${accent}"/>`).join("");
    const bubble = kind === "QUIET" ? "" : `<g><g transform="translate(56 63) rotate(-9)"><path fill="#fffdfa" stroke="#543b31" stroke-width="2.4" d="M12 16Q-19 21-23 4C-32-25 21-27 24-4Q26 5 19 11L23 22Z"/>${inside}</g></g>`;
    return bubble + mark(327, 83, .98, 8, accent) + mark(348, 104, .51, 11, second) + mark(59, 154, .76, 49, second);
  }

  const load = (src) => { const img = new Image(); img.src = src; return img.decode().then(() => src, () => src); };
  async function dress() {
    const mine = ++turn;
    const [pose, knit, accent, kind] = window.FU_SPLASH.looks[occasion(day)];
    const file = (name) => `assets/splash/${name}.webp`;
    label();
    const [entrance, settled, yarn] = await Promise.all([file(`pose_peek_${pose}`), file(`pose_${pose}`), file(`knit_${knit}`)].map(load));
    if (mine !== turn) return;
    const stage = $("splash");
    stage.classList.remove("go");
    void stage.offsetWidth;
    stage.style.setProperty("--accent", accent);
    $("knit").src = yarn;
    $("flourish").innerHTML = flourish(kind, accent);
    $("alie").src = calm.matches ? settled : entrance;
    stage.classList.add("go");
    if (!calm.matches) setTimeout(() => { if (mine === turn) $("alie").src = settled; }, 480);
  }
  function label() {
    const [y, m, d] = parts(day);
    $("day-name").textContent = t(window.FU_OCCASIONS[occasion(day)]);
    $("day-date").textContent = en()
      ? new Date(day).toLocaleDateString("en-GB", { day: "numeric", month: "long", year: "numeric", timeZone: "UTC" })
      : `${y} 年 ${m} 月 ${d} 日`;
    $("day").value = new Date(day).toISOString().slice(0, 10);
    $("splash").setAttribute("aria-label", en() ? `Alie peeking out from behind woolly letters that spell Furry chat, dressed for ${$("day-name").textContent}`
      : `阿烈从 Furry chat 毛绒字母后面探出头，今天的装扮是${$("day-name").textContent}`);
  }
  function step(way) {
    const from = occasion(day);
    let next = day;
    do next += way * DAY; while (next >= FIRST && next <= LAST && (occasion(next) === from || SEASONS.includes(occasion(next))));
    if (next < FIRST || next > LAST) return;
    day = next;
    dress();
  }
  $("prev").onclick = () => step(-1);
  $("next").onclick = () => step(1);
  $("day").onchange = (e) => {
    const time = Date.parse(e.target.value);
    if (time >= FIRST && time <= LAST) { day = time; dress(); } else label();
  };
  onLang.push(label);
  dress();

  // ── 画表情 ──
  const REPLY = {
    ask: ["这个好画，要我画一张吗？", "I can draw that. Shall I?"],
    drawing: ["正在画表情…", "Drawing a sticker…"],
    done: ["画好了，已经放进「自制」。", "Done. It’s in Custom now."],
    no: ["好，那先不画。", "All right, not this time."],
  };
  let ask = "ask", timer;
  function setAsk(next) {
    ask = next;
    $("reply").textContent = t(REPLY[ask]);
    $("drawn").hidden = ask !== "done";
    $("ask").hidden = ask !== "ask";
    $("again").hidden = ask !== "done" && ask !== "no";
  }
  $("yes").onclick = () => {
    setAsk("drawing");
    clearTimeout(timer);
    timer = setTimeout(() => { setAsk("done"); $("again").focus({ preventScroll: true }); }, 1100);
  };
  $("no").onclick = () => { setAsk("no"); $("again").focus({ preventScroll: true }); };
  $("again").onclick = () => { setAsk("ask"); $("yes").focus({ preventScroll: true }); };
  onLang.push(() => setAsk(ask));

  // ── 记忆 ──
  const PIECES = [
    ["goal", 32.38, 24.07, "#f4c27e", ["目标", "Goals"], ["正在努力的事，比如明年春天跑完十公里。", "Things you’re working on, like running 10 km next spring."]],
    ["agreement", 16.24, 51.49, "#adca91", ["约定", "Rules"], ["你们说好的事，比如太晚了就提醒你去睡。", "What you’ve agreed on, like a nudge to sleep when it’s late."]],
    ["profile", 62.04, 23.82, "#93bfd2", ["资料", "Profile"], ["关于你的事，比如家里有只叫栗子的橘猫。", "Facts about you, like the orange cat at home."]],
    ["preference", 51.03, 64.05, "#f0977c", ["偏好", "Prefs"], ["你喜欢的方式，比如先说结论，再慢慢解释。", "How you like things, like the short answer first."]],
    ["daily", 85.73, 45.1, "#c3a7d3", ["日常", "Daily"], ["平常的小事，比如周末去溪边走了一圈。", "Small everyday things, like a weekend walk by the stream."]],
    ["pinned", 74.16, 83.38, "#e6c49e", ["置顶", "Pinned"], ["最要紧的几条，放在最前面。", "The few that matter most, kept at the front."]],
  ];
  let piece = 0;
  const brain = $("brain");
  brain.innerHTML = PIECES.map(([id]) => `<img src="assets/memory/${id}.webp" width="768" height="597" loading="lazy" alt="">`).join("")
    + PIECES.map(([, x, y]) => `<button type="button" style="left:${x}%;top:${y}%"></button>`).join("");
  const lobes = [...brain.querySelectorAll("img")], tags = [...brain.querySelectorAll("button")];
  function showPiece() {
    const [, , , color, name, text] = PIECES[piece];
    lobes.forEach((img, i) => img.classList.toggle("up", i === piece));
    tags.forEach((b, i) => { b.textContent = t(PIECES[i][4]); b.setAttribute("aria-pressed", i === piece); });
    $("lobe-name").textContent = t(name);
    $("lobe-text").textContent = t(text);
    brain.parentElement.style.setProperty("--piece", color);
  }
  tags.forEach((b, i) => { b.onclick = () => { piece = i; showPiece(); }; });
  onLang.push(showPiece);

  // ── 拆周刊、圈改 ──
  $("unseal").onclick = () => $("zine").classList.add("open");
  let redrawn = false;
  const showEdit = () => {
    $("canvas").classList.toggle("done", redrawn);
    $("redraw").setAttribute("aria-pressed", redrawn);
    $("redraw").textContent = t(redrawn ? ["看看原图", "Show the original"] : ["按圈修改", "Redraw the circles"]);
  };
  $("redraw").onclick = () => { redrawn = !redrawn; showEdit(); };
  onLang.push(showEdit);

  // ── 版本 ──
  const base = `https://github.com/${window.FU_REPO}/releases`;
  let releases = window.FU_RELEASES;
  function downloadLinks(r) {
    const path = `v${r.v}-public/${r.file || `Fu-chat-${r.v}-public.apk`}`;
    const github = `${base}/download/${path}`;
    // 早期 DSH-po 文件不在反代白名单。只有部署时确认同步成功的版本才使用 CNB。
    if (r.file) return { primary: github };
    if (!r.urls) return { primary: `https://dl.287471.xyz/${path}`, github };
    const [cnb, dl, original] = r.urls;
    return root.dataset.cnbVersion === `${r.v}-public`
      ? { primary: cnb, backup: dl, github: original }
      : { primary: dl, github: original };
  }
  const size = (r) => `${(r.bytes / 1048576).toFixed(1)} MB`;
  const el = (tag, props = {}, ...kids) => { const node = Object.assign(document.createElement(tag), props); node.append(...kids); return node; };
  function alternatives({ backup, github }) {
    const links = [];
    if (backup) links.push(el("a", { href: backup, textContent: t(["备用下载", "Mirror"]) }), " · ");
    if (github) links.push(el("a", { href: github, textContent: t(["GitHub 原链", "GitHub"]) }));
    return links;
  }
  function showReleases() {
    const latest = releases[0];
    const links = downloadLinks(latest);
    $("get").href = links.primary;
    $("mirrors").replaceChildren(...alternatives(links));
    $("get-label").textContent = t([`下载 ${latest.v}`, `Download ${latest.v}`]);
    $("get-size").textContent = size(latest);
    $("list").replaceChildren(...releases.map((r, i) => {
      const urls = downloadLinks(r);
      const [y, m, d] = r.date.split("-").map(Number);
      const date = en() ? new Date(r.date).toLocaleDateString("en-GB", { day: "numeric", month: "long", year: "numeric", timeZone: "UTC" }) : `${y} 年 ${m} 月 ${d} 日`;
      const more = el("details", {}, el("summary", { textContent: t(["改了什么", "What changed"]) }));
      if (r.notes) more.append(el("ul", {}, ...r.notes.map((n) => el("li", { textContent: t(n) }))));
      const info = el("p", { className: "small" }, el("a", { href: `${base}/tag/v${r.v}-public`, textContent: t(["完整更新说明", "Full release notes"]) }));
      if (urls.github) info.append(" · ", ...alternatives(urls));
      more.append(info);
      if (r.sha) more.append(el("p", { className: "sha", textContent: `SHA-256 ${r.sha}` }));
      more.open = i === 0;
      const get = el("a", { className: i ? "btn" : "btn main", href: urls.primary, textContent: t(["下载", "Download"]) });
      get.setAttribute("aria-label", t([`下载 ${r.v}`, `Download ${r.v}`]));
      const leaf = el("img", { className: i % 3 ? "leaf" : "leaf flip", src: `assets/tree/leaf-${[1, 3, 2][i % 3]}.webp`, alt: "", loading: "lazy" });
      edges.observe(get);
      return el("li", {}, leaf, el("h3", { textContent: r.v }), get,
        el("p", { className: "what", textContent: t(r.title) }),
        el("p", { className: "meta", textContent: t([`${date}，${size(r)}`, `${date}, ${size(r)}`]) }), more);
    }));
  }
  onLang.push(showReleases);

  async function fetchJson(url) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 6000);
    try {
      const answer = await fetch(url, { cache: "no-store", signal: controller.signal });
      if (!answer.ok) throw new Error(`HTTP ${answer.status}`);
      return await answer.json();
    } finally { clearTimeout(timer); }
  }

  async function checkNew() {
    const newer = (a, b) => { const x = a.split(".").map(Number), y = b.split(".").map(Number); const i = x.findIndex((n, k) => n !== y[k]); return i >= 0 && x[i] > y[i]; };
    const latest = window.FU_RELEASES[0];
    const manifest = await fetchJson("/latest-public.json").then((data) => verifyPublicManifest(data)).catch(() => null);
    if (manifest) {
      const v = manifest.versionName.replace(/-public$/, "");
      if (!newer(latest.v, v)) {
        const notes = manifest.notes.split(/\r?\n/)
          .map((s) => s.trim().replace(/^([-*]|#+)\s+/, ""))
          .filter((line, idx) => line && !(idx === 0 && /^发布日期\s+\d{4}-\d{2}-\d{2}$/.test(line)));
        const description = v === latest.v ? latest : {
          title: ["最新公开版", "Latest public release"],
          notes: notes.map((line) => [line, line]),
        };
        const release = { ...description, v, date: manifest.publishedAt, bytes: manifest.size, sha: manifest.sha256, urls: manifest.urls };
        releases = [release, ...window.FU_RELEASES.filter((r) => r.v !== v)];
        showReleases();
        return;
      }
    }

    // 清单缺失、过旧或验签失败时只信任 GitHub 官方 API，下载地址仍由固定域名与版本拼出。
    const answer = await fetchJson(`https://api.github.com/repos/${window.FU_REPO}/releases?per_page=30`);
    const found = [];
    for (const r of answer) {
      const v = /^v(\d+\.\d+\.\d+)-public$/.exec(r.tag_name)?.[1];
      const apk = v && r.assets.find((a) => a.name === `Fu-chat-${v}-public.apk` && a.state === "uploaded");
      if (!apk || r.draft || r.prerelease || !newer(v, latest.v)) continue;
      const title = (r.name || "").split(" · ")[1] || "";
      const date = new Date(r.published_at).toLocaleDateString("en-CA", { timeZone: "Asia/Shanghai" });
      found.push({ v, date, bytes: apk.size, sha: /^sha256:([0-9a-f]{64})$/.exec(apk.digest || "")?.[1], title: [title, title] });
    }
    if (!found.length) return;
    releases = [...found.sort((a, b) => (newer(a.v, b.v) ? -1 : 1)), ...window.FU_RELEASES];
    showReleases();
  }

  setLang(root.dataset.lang === "en" ? "en" : "zh");
  checkNew().catch(() => {});
})();
