// node site/check.mjs
// 用 App 自己的 SplashCalendarTest 核对网页上的开屏日历，并检查素材和版本数据是否齐全。
import { readFileSync, existsSync } from "node:fs";
import assert from "node:assert/strict";
import vm from "node:vm";

const here = new URL(".", import.meta.url);
const read = (path) => readFileSync(new URL(path, here), "utf8");
const page = vm.createContext({});
page.window = page;
for (const file of ["splash-data", "occasions", "splash", "releases"]) vm.runInContext(read(`public/js/${file}.js`), page);

const problems = [];
const test = read("../app/src/test/java/com/simplechat/app/ui/SplashCalendarTest.kt");
let dates = 0;
for (const [, y, m, d, name] of test.matchAll(/"(\d{4})-(\d\d)-(\d\d)" to ([A-Z_0-9]+)/g)) {
  if (!page.FU_SPLASH.lunar[y]) continue;
  dates++;
  const got = page.fuOccasion(+y, +m, +d);
  const want = name === "EVERYDAY" ? ["WINTER", "SPRING", "SUMMER", "AUTUMN"][Math.floor((m % 12) / 3)] : name;
  if (got !== want) problems.push(`${y}-${m}-${d}: want ${want}, got ${got}`);
}

const seen = new Set();
for (let t = Date.UTC(2024, 0, 1); t < Date.UTC(2041, 0, 1); t += 864e5) {
  const day = new Date(t);
  seen.add(page.fuOccasion(day.getUTCFullYear(), day.getUTCMonth() + 1, day.getUTCDate()));
}
for (const [key, [pose, knit]] of Object.entries(page.FU_SPLASH.looks)) {
  if (!page.FU_OCCASIONS[key]) problems.push(`no name for ${key}`);
  if (!seen.has(key)) problems.push(`${key} never appears`);
  for (const file of [`pose_${pose}`, `pose_peek_${pose}`, `knit_${knit}`]) {
    if (!existsSync(new URL(`public/assets/splash/${file}.webp`, here))) problems.push(`missing ${file}.webp`);
  }
}
for (const key of seen) if (!page.FU_SPLASH.looks[key]) problems.push(`no look for ${key}`);

const html = read("public/index.html");
for (const [, path] of html.matchAll(/(?:src|href)="((?:assets|js)\/[^"]+|style\.css)"/g)) {
  if (!existsSync(new URL(`public/${path}`, here))) problems.push(`missing ${path}`);
}
const latest = page.FU_RELEASES[0].v;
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
  notes: "- 测试", publishedAt: "2026-12-25", size: 123456, sha256: "a".repeat(64), urls: [cnb, dl, github],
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

async function downloads(cnbVersion, verified, releases) {
  const requests = [];
  const style = { setProperty() {} };
  const node = () => ({
    classList: { add() {}, remove() {}, toggle() {} }, style, parentElement: { style },
    querySelectorAll: () => [], setAttribute() {}, children: [],
    append(...kids) { this.children.push(...kids); }, replaceChildren(...kids) { this.children = kids; },
  });
  const ids = Object.fromEntries([...html.matchAll(/\bid="([^"]+)"/g)].map(([, id]) => [id, node()]));
  vm.runInNewContext(read("public/js/page.js"), {
    window: page, matchMedia: () => ({ matches: true }), ResizeObserver: class { observe() {} },
    Image: class { async decode() {} }, AbortController, setTimeout, clearTimeout,
    document: { documentElement: { dataset: { cnbVersion } }, createElement: node, createElementNS: node,
      getElementById: (id) => ids[id], querySelectorAll: () => [] },
    async fetch(url, options) {
      requests.push([url, options.cache]);
      if (url === "/latest-public.json") return { ok: true, json: () => manifest };
      return { ok: !!releases, json: () => releases };
    },
    async verifyPublicManifest(data) { if (!verified) throw Error("invalid signature"); return data; },
  });
  await new Promise(setImmediate);
  assert.deepEqual(requests, (verified ? ["/latest-public.json"] : ["/latest-public.json", api]).map((u) => [u, "no-store"]));
  ids.lang.onclick();
  assert.match(ids["get-label"].textContent, /^Download /);
  const buttons = ids.list.children.map((row) => row.children.find((n) => n.href));
  assert.equal(buttons[0].href, ids.get.href);
  assert.match(buttons.at(-1).href, /^https:\/\/github\.com\/.+\/DSH-po-1\.0\.0-public\.apk$/);
  return [ids.get.href, ...ids.mirrors.children.filter((n) => n.href).map((n) => n.href)];
}
assert.deepEqual(await downloads(versionName, true), [cnb, dl, github]);
assert.deepEqual(await downloads("", true), [dl, github]);
assert.deepEqual(await downloads(versionName, false, [
  { tag_name: "v11.0.0-personal" },
  { tag_name: `v${versionName}`, published_at: manifest.publishedAt, assets: [{ name: fileName, state: "uploaded", size: manifest.size }] },
]), [dl, github]);
assert.equal((await downloads("", false))[0], defaultUrl);

console.log(`${dates} test dates, ${seen.size} looks, ${page.FU_RELEASES.length} versions`);
if (problems.length) { console.error(problems.join("\n")); process.exit(1); }
console.log("all good");
