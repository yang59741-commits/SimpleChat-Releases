(() => {
  const root = document.documentElement;
  const $ = (id) => document.getElementById(id);
  const save = (key, value) => { try { localStorage.setItem(key, value); } catch {} };
  const en = () => root.dataset.lang === "en";
  const t = (pair) => pair[en() ? 1 : 0];

  const zhHtml = new Map(), zhAttr = [];
  document.querySelectorAll("[data-en]").forEach((el) => zhHtml.set(el, el.innerHTML));
  for (const [data, attr] of [["data-en-label", "aria-label"], ["data-en-alt", "alt"]]) {
    document.querySelectorAll(`[${data}]`).forEach((el) => zhAttr.push([el, attr, el.getAttribute(attr), el.getAttribute(data)]));
  }

  function setTheme(theme) {
    root.dataset.theme = theme;
  }
  $("theme").onclick = () => {
    const next = root.dataset.theme === "day" ? "night" : "day";
    setTheme(next);
    save("fu-theme", next);
  };
  setTheme(root.dataset.theme);

  const base = `https://github.com/${window.FU_REPO}/releases`;
  const cnbBase = "https://cnb.cool/fuchat-app/releases/-/releases/download";
  let releases = window.FU_RELEASES;

  function downloadLinks(r) {
    const path = `v${r.v}-public/${r.file || `Fu-chat-${r.v}-public.apk`}`;
    const github = `${base}/download/${path}`;
    // 早期 DSH-po 文件不在反代白名单。只有部署时确认同步成功的版本才使用 CNB。
    if (r.file) return { primary: github, isCnb: false };
    const [cnb, dl, original] = r.urls || [
      `${cnbBase}/${path}`,
      `https://dl.287471.xyz/${path}`,
      github,
    ];
    return root.dataset.cnbVersion === `${r.v}-public`
      ? { primary: cnb, backup: dl, github: original, isCnb: true }
      : { primary: dl, github: original, isCnb: false };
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
    $("get-label").textContent = t([`下载稳定版 ${latest.v}`, `Download stable ${latest.v}`]);
    $("stable-link").textContent = t([`优先下载稳定版 ${latest.v}`, `download stable ${latest.v}`]);
    $("stable-note").textContent = t([`日常使用，推荐优先下载稳定版 ${latest.v}。`, `We recommend stable ${latest.v} for everyday use.`]);
    $("get-size").textContent = size(latest);
    const routeTag = $("route-tag");
    if (routeTag) {
      routeTag.hidden = !links.isCnb;
      routeTag.textContent = t(["国内高速源 (CNB)", "Fast CNB mirror"]);
    }
    $("list").replaceChildren(...releases.map((r, i) => {
      const urls = downloadLinks(r);
      const [y, m, d] = r.date.split("-").map(Number);
      const date = en()
        ? new Date(r.date).toLocaleDateString("en-GB", { day: "numeric", month: "long", year: "numeric", timeZone: "UTC" })
        : `${y} 年 ${m} 月 ${d} 日`;
      const more = el("details", {}, el("summary", { textContent: t(["更新内容与校验", "Notes & checksum"]) }));
      if (r.notes) more.append(el("ul", {}, ...r.notes.map((n) => el("li", { textContent: t(n) }))));
      const info = el("p", { className: "small" }, el("a", { href: `${base}/tag/v${r.v}-public`, textContent: t(["完整更新说明", "Full release notes"]) }));
      if (urls.github) info.append(" · ", ...alternatives(urls));
      more.append(info);
      if (r.sha) more.append(el("p", { className: "sha", textContent: `SHA-256 ${r.sha}` }));
      more.open = i === 0;
      const get = el("a", { className: i ? "btn" : "btn main", href: urls.primary, textContent: t(["下载", "Download"]) });
      get.setAttribute("aria-label", t([`下载 ${r.v}`, `Download ${r.v}`]));
      return el("li", {}, el("h3", { textContent: r.v }), get,
        el("p", { className: "what", textContent: t(r.title) }),
        el("p", { className: "meta", textContent: t([`${date} · ${size(r)}`, `${date} · ${size(r)}`]) }), more);
    }));
  }

  function setLang(lang) {
    root.dataset.lang = lang;
    root.lang = en() ? "en" : "zh-CN";
    document.title = en() ? "Fu chat — Android AI Chat App Download" : "Fu chat — 安卓 AI 聊天应用下载";
    zhHtml.forEach((html, node) => { node.innerHTML = en() ? node.dataset.en : html; });
    zhAttr.forEach(([node, attr, zh, other]) => node.setAttribute(attr, en() ? other : zh));
    $("lang").textContent = en() ? "中文" : "English";
    $("lang").lang = en() ? "zh-CN" : "en";
    showReleases();
  }
  $("lang").onclick = () => { setLang(en() ? "zh" : "en"); save("fu-lang", root.dataset.lang); };

  async function fetchJson(url) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 12000);
    try {
      const answer = await fetch(url, { cache: "no-store", signal: controller.signal });
      if (!answer.ok) throw new Error(`HTTP ${answer.status}`);
      return await answer.json();
    } finally { clearTimeout(timer); }
  }

  async function checkNew() {
    const newer = (a, b) => {
      const x = a.split(".").map(Number), y = b.split(".").map(Number);
      const i = x.findIndex((n, k) => n !== y[k]);
      return i >= 0 && x[i] > y[i];
    };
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
