// node site/check.mjs
// 核对精简官网的资源、版本数据、签名清单校验以及 CNB / dl / GitHub 路由与弱网回退逻辑。
import { readFileSync, existsSync } from "node:fs";
import assert from "node:assert/strict";
import vm from "node:vm";

const here = new URL(".", import.meta.url);
const read = (path) => readFileSync(new URL(path, here), "utf8");
const page = vm.createContext({});
page.window = page;
vm.runInContext(read("public/js/releases.js"), page);

const problems = [];
const html = read("public/index.html");
if (!html.includes('data-cnb-version=""')) problems.push('index.html missing empty data-cnb-version="" placeholder');
if (!html.includes('id="versions"')) problems.push('index.html missing #versions anchor for in-app RELEASE_PAGE');
if (!html.includes('href="https://platform.deepseek.com/"')) problems.push('index.html missing DeepSeek platform link');
if (!html.includes('href="https://console.volcengine.com/ark"')) problems.push('index.html missing Volcengine Ark link');
const sourceLink = `href="https://github.com/${page.FU_REPO}/tree/codex/source"`;
if (!html.match(/<nav\b.*?<\/nav>/s)?.[0].includes(sourceLink)) problems.push("missing navigation source link");
if (!html.match(/<footer\b.*?<\/footer>/s)?.[0].includes(sourceLink)) problems.push("missing footer source link");
for (const [, path] of html.matchAll(/(?:src|href)="((?:assets|js)\/[^"]+|style\.css|icon\.svg)"/g)) {
  if (!existsSync(new URL(`public/${path}`, here))) problems.push(`missing ${path}`);
}
const latest = page.FU_RELEASES[0].v;
const betaPath = "v1.8.2-beta.1/Fu-chat-1.8.2-beta.1.apk";
const betaCnb = `https://cnb.cool/fuchat-app/releases/-/releases/download/${betaPath}`;
const betaGithub = `https://github.com/${page.FU_REPO}/releases/download/${betaPath}`;
assert.ok(html.includes(`id="get-beta" href="${betaCnb}"`));
assert.ok(html.includes(`id="get-beta-github" href="${betaGithub}"`));
assert.ok(html.includes(`优先下载稳定版 ${latest}`));
assert.match(html, /奇遇尚未完善.*测试前请先备份[\s\S]*id="backup-note"[\s\S]*id="get-beta"/);
assert.ok(page.FU_RELEASES.every((r) => /^\d+\.\d+\.\d+$/.test(r.v)));
const defaultUrl = `https://dl.287471.xyz/v${latest}-public/Fu-chat-${latest}-public.apk`;
if (!html.includes(`id="get" href="${defaultUrl}"`)) problems.push(`index.html does not link to ${latest} via dl`);
for (const r of page.FU_RELEASES) if (!/^[0-9a-f]{64}$/.test(r.sha)) problems.push(`bad sha for ${r.v}`);

// 离线运行页面，用验签结果和 HTTP 响应替身覆盖线路选择及失败回退。
const versionName = "10.0.0-public";
const fileName = `Fu-chat-${versionName}.apk`;
const path = `v${versionName}/${fileName}`;
const cnb = `https://cnb.cool/fuchat-app/releases/-/releases/download/${path}`;
const dl = `https://dl.287471.xyz/${path}`;
const github = `https://github.com/${page.FU_REPO}/releases/download/${path}`;
const api = `https://api.github.com/repos/${page.FU_REPO}/releases?per_page=30`;
const manifest = {
  packageName: "com.simplechat.app.publicedition", versionName, versionCode: 100, fileName,
  notes: "发布日期 2026-12-26\n\n- 测试", publishedAt: "2026-12-26", size: 123456, sha256: "a".repeat(64), urls: [cnb, dl, github],
};

// 只在隔离的测试页替换公钥。正式公钥必须拒绝测试签名。
const algorithm = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" };
const pair = await crypto.subtle.generateKey({
  ...algorithm, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]),
}, false, ["sign", "verify"]);
const sandbox = vm.createContext({ atob, TextDecoder, crypto });
vm.runInContext(read("public/js/public-manifest.js"), sandbox);
async function sign(data) {
  const bytes = Buffer.from(JSON.stringify(data));
  const signature = await crypto.subtle.sign(algorithm, pair.privateKey, bytes);
  return { payload: bytes.toString("base64"), signature: Buffer.from(signature).toString("base64") };
}
const signed = await sign(manifest);
await assert.rejects(sandbox.verifyPublicManifest(signed), /signature/);
sandbox.crypto = { subtle: { importKey: async () => pair.publicKey, verify: crypto.subtle.verify.bind(crypto.subtle) } };
assert.equal((await sandbox.verifyPublicManifest(signed)).notes, manifest.notes);
const changed = { ...manifest, notes: "伪造" };
await assert.rejects(sandbox.verifyPublicManifest({ ...signed, payload: (await sign(changed)).payload }), /signature/);
await assert.rejects(sandbox.verifyPublicManifest(await sign({ ...manifest, urls: [github, dl, cnb] })), /fields/);

async function downloads(cnbVersion, verified, releases, { manifestError = false } = {}) {
  const requests = [];
  const node = () => ({
    style: {},
    querySelectorAll: () => [],
    setAttribute() {},
    children: [],
    append(...kids) { this.children.push(...kids); },
    replaceChildren(...kids) { this.children = kids; },
  });
  const ids = Object.fromEntries([...html.matchAll(/\bid="([^"]+)"/g)].map(([, id]) => [id, node()]));
  vm.runInNewContext(read("public/js/page.js"), {
    window: page, matchMedia: () => ({ matches: true }),
    AbortController, setTimeout, clearTimeout,
    document: {
      documentElement: { dataset: { cnbVersion } },
      createElement: node,
      getElementById: (id) => ids[id],
      querySelectorAll: () => [],
    },
    async fetch(url, options) {
      requests.push([url, options.cache]);
      if (url === "/latest-public.json") {
        if (manifestError) throw new Error("timeout");
        return { ok: true, json: () => manifest };
      }
      return { ok: !!releases, json: () => releases };
    },
    async verifyPublicManifest(data) { if (!verified) throw Error("invalid signature"); return data; },
  });
  await new Promise(setImmediate);
  assert.deepEqual(requests, (verified && !manifestError ? ["/latest-public.json"] : ["/latest-public.json", api]).map((u) => [u, "no-store"]));
  const stable = ids["get"].href;
  assert.match(ids["get-label"].textContent, /^下载稳定版 /);
  ids.lang.onclick();
  assert.match(ids["get-label"].textContent, /^Download stable /);
  assert.equal(ids.get.href, stable);
  assert.notEqual(ids.get.href, betaCnb);
  assert.notEqual(ids.get.href, betaGithub);
  const buttons = ids.list.children.map((row) => row.children.find((n) => n.href));
  assert.equal(buttons[0].href, ids.get.href);
  assert.match(buttons.at(-1).href, /^https:\/\/github\.com\/.+\/DSH-po-1\.0\.0-public\.apk$/);
  return {
    links: [ids.get.href, ...ids.mirrors.children.filter((n) => n.href).map((n) => n.href)],
    routeTagHidden: ids["route-tag"].hidden,
  };
}

// 1. 签名清单成功且 CNB 匹配 -> CNB 主链 + dl 备用 + GitHub
assert.deepEqual(await downloads(versionName, true), { links: [cnb, dl, github], routeTagHidden: false });
// 2. 签名清单成功但未开启 CNB -> dl 主链 + GitHub
assert.deepEqual(await downloads("", true), { links: [dl, github], routeTagHidden: true });
// 3. 清单失败/超时，回退到 GitHub API 且 CNB 标记匹配该版本 -> 仍保持 CNB 主链
assert.deepEqual(await downloads(versionName, false, [
  { tag_name: "v11.0.0-personal" },
  { tag_name: "v1.8.2-beta.1", prerelease: true, assets: [{ name: "Fu-chat-1.8.2-beta.1.apk", state: "uploaded" }] },
  { tag_name: `v${versionName}`, published_at: manifest.publishedAt, assets: [{ name: fileName, state: "uploaded", size: manifest.size }] },
]), { links: [cnb, dl, github], routeTagHidden: false });
// 4. 清单超时且 GitHub API 也不可达，但部署标记匹配静态最新版 -> 仍直接走 CNB 主链
const latestCnb = `https://cnb.cool/fuchat-app/releases/-/releases/download/v${latest}-public/Fu-chat-${latest}-public.apk`;
const latestGithub = `https://github.com/${page.FU_REPO}/releases/download/v${latest}-public/Fu-chat-${latest}-public.apk`;
assert.deepEqual(await downloads(`${latest}-public`, true, null, { manifestError: true }), {
  links: [latestCnb, defaultUrl, latestGithub],
  routeTagHidden: false,
});
// 5. 未开启 CNB 且远端全失败 -> 静态 dl 兜底
assert.deepEqual(await downloads("", false), { links: [defaultUrl, latestGithub], routeTagHidden: true });

console.log(`${page.FU_RELEASES.length} versions, latest ${latest}`);
if (problems.length) { console.error(problems.join("\n")); process.exit(1); }
console.log("all good");
