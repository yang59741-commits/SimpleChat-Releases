// Single-use GitHub.com gate. Do not generalize these pins or accept a caller-provided URL.
import { createHash, verify } from "node:crypto";
import { appendFile, mkdir, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { isDeepStrictEqual } from "node:util";

const repo = "yang59741-commits/SimpleChat-Releases";
const workflow = ".github/workflows/release-public-180-once.yml";
const commit = "2e87ee056a0d23b03e14825974d3146e39d26296";
const sync = "bb8d1c90e51a77ec69cf1fd144dc507a3d8e684c";
const version = "1.8.0-public";
const tag = "v" + version;
const title = "Fu chat " + version;
const day = "2026-12-26";
const apiTimeoutMs = 30_000;
const apk = "Fu-chat-1.8.0-public.apk";
const manifest = "latest-public.json";
const expected = [
  { name: manifest, size: 1834, sha: "ab418a32743121b9ad3750bf686abfb86c8c3980375036cfce90507e36632bd2" },
  { name: apk, size: 64590021, sha: "2580dc2ba49cac5a4e58e68e005edd078c6d70c97aab2ccfd4c46f2a0e07a8b3" },
];
const github = "https://github.com/" + repo + "/releases/download/";
const suffix = tag + "/" + apk;
const urls = [
  "https://cnb.cool/fuchat-app/releases/-/releases/download/" + suffix,
  "https://dl.287471.xyz/" + suffix,
  github + suffix,
];
const localDay = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" });
const id = n => Number.isSafeInteger(n) && n > 0;
const decimal = s => id(Number(s)) && String(Number(s)) === s;
const normalized = text => text.replaceAll("\r\n", "\n");

class Stop extends Error {}
function check(ok, reason) {
  if (!ok) throw new Stop(reason);
}

// Only these two writes exist. Neither a network error nor an ambiguous response is retried.
function client(request, token, deadline) {
  const root = "https://api.github.com/repos/" + repo;
  async function api(path, method = "GET", data) {
    const response = await request(root + path, {
      method, redirect: "error", signal: deadline(apiTimeoutMs),
      headers: {
        Authorization: "Bearer " + token, Accept: "application/vnd.github+json",
        "Content-Type": "application/json", "Cache-Control": "no-cache",
      },
      body: JSON.stringify(data),
    });
    check(response.status === (method === "POST" ? 201 : 200), "GitHub HTTP " + response.status);
    return response;
  }

  async function list(path) {
    const rows = [], seen = new Set();
    let promisedPage = false;
    for (let page = 1; page <= 100; page++) {
      const response = await api(path + "?per_page=100&page=" + page);
      const batch = await response.json();
      check(Array.isArray(batch) && batch.length <= 100, "Invalid page");
      for (const item of batch) {
        check(id(item.id) && !seen.has(item.id), "Invalid or overlapping pages");
        seen.add(item.id);
        rows.push(item);
      }
      // Never follow a server-supplied URL with the bearer token.
      const next = /;\s*rel\s*=\s*(?:"next"|next)(?=\s*[,;]|$)/i.test(response.headers.get("link") ?? "");
      check(batch.length || (!promisedPage && !next), "Broken pagination");
      promisedPage = next;
      if (!next && batch.length < 100) return rows;
    }
    throw new Stop("Pagination limit");
  }

  async function download(assetId, file) {
    const signal = deadline(180_000);
    let response = await request(root + "/releases/assets/" + assetId, {
      signal, redirect: "manual",
      headers: { Authorization: "Bearer " + token, Accept: "application/octet-stream", "Accept-Encoding": "identity" },
    });
    if (response.status === 302) {
      const url = new URL(response.headers.get("location"));
      check(url.origin === "https://release-assets.githubusercontent.com" && !url.username && !url.password,
        "Unexpected asset redirect");
      response = await request(url, {
        signal, redirect: "error", credentials: "omit", headers: { "Accept-Encoding": "identity" },
      });
    }
    check(response.status === 200 && response.body, "Asset download failed");
    const chunks = [], hash = createHash("sha256");
    let size = 0;
    for await (const chunk of response.body) {
      size += chunk.length;
      check(size <= file.size, "Oversized asset");
      hash.update(chunk);
      chunks.push(chunk);
    }
    check(size === file.size && hash.digest("hex") === file.sha, "Asset bytes mismatch");
    return Buffer.concat(chunks, size);
  }

  return {
    get: async path => (await api(path)).json(), list, download,
    create: async notes => (await api("/releases", "POST", {
      tag_name: tag, target_commitish: commit, name: title, body: notes,
      draft: true, prerelease: false, make_latest: "false",
    })).json(),
    publish: async draftId => (await api("/releases/" + draftId, "PATCH", {
      draft: false, prerelease: false, make_latest: "false",
    })).json(),
  };
}

// Read data, never execute candidate code in the contents:write job.
async function pinnedFile(api, path, sha) {
  const file = await api.get("/contents/" + path + "?ref=" + commit);
  check(file.type === "file" && file.encoding === "base64" && file.sha === sha, "Unexpected source file");
  const bytes = Buffer.from(file.content, "base64");
  const blob = createHash("sha1").update("blob " + bytes.length + "\0").update(bytes).digest("hex");
  check(blob === sha, "Source bytes changed");
  return bytes.toString("utf8");
}

export function verifyManifest(bytes, publicKey, notes) {
  const { payload, signature } = JSON.parse(bytes.toString("utf8"));
  const raw = Buffer.from(payload, "base64");
  check(verify("RSA-SHA256", raw, { key: publicKey, format: "der", type: "spki" }, Buffer.from(signature, "base64")),
    "Invalid manifest signature");
  validateSignedFields(JSON.parse(raw.toString("utf8")), notes);
}

export function validateSignedFields(m, notes) {
  check(m.packageName === "com.simplechat.app.publicedition" && m.versionName === version && m.versionCode === 11 &&
    m.fileName === apk && m.size === expected[1].size && m.sha256 === expected[1].sha &&
    m.publishedAt === day && m.notes === notes && JSON.stringify(m.urls) === JSON.stringify(urls),
    "Signed fields mismatch");
}

function validateRelease(r, releaseId, draft, notes) {
  check(id(releaseId) && r.id === releaseId && r.tag_name === tag && r.target_commitish === commit &&
    r.name === title && r.draft === draft && r.prerelease === false &&
    r.author?.id === 41898282 && r.author.login === "github-actions[bot]" &&
    typeof r.body === "string" && normalized(r.body) === notes, "Release identity, state or notes changed");
  check(draft ? r.published_at === null : (typeof r.published_at === "string" &&
    localDay.format(new Date(r.published_at)) === day), "Publication date mismatch");
}

function assetIds(assets, draft) {
  check(Array.isArray(assets) && assets.length === 2, "Expected exactly one APK and one manifest");
  return expected.map(file => {
    const asset = assets.find(a => a.name === file.name);
    check(asset && id(asset.id) && asset.state === "uploaded" &&
      asset.size === file.size && asset.digest === "sha256:" + file.sha, "Asset metadata mismatch");
    // Drafts can have an untagged placeholder. Never fetch browser links or accept it after publishing.
    const url = asset.browser_download_url;
    const provisional = draft && typeof url === "string" && url.startsWith(github) && url.endsWith("/" + file.name) &&
      /^untagged-[a-z0-9]+$/i.test(url.slice(github.length, -file.name.length - 1));
    check(provisional || url === github + tag + "/" + file.name, "Legacy download URL mismatch");
    return asset.id;
  });
}

async function inspect(api, releaseId, draft, notes, expectedIds) {
  const path = "/releases/" + releaseId;
  const r = await api.get(path);
  validateRelease(r, releaseId, draft, notes);
  const ids = assetIds(r.assets, draft);
  const listed = assetIds(await api.list(path + "/assets"), draft);
  check(new Set(ids).size === 2 && ids.every((n, i) => n === listed[i] && n === expectedIds[i]),
    "Asset inventory changed");
}

async function receipt(api, env, releaseId) {
  const runId = env.CREATE_RUN_ID;
  check(decimal(runId) && runId !== env.GITHUB_RUN_ID, "Missing or invalid creation run");
  const path = "/actions/runs/" + runId;
  const run = await api.get(path);
  check(run.id === Number(runId) && run.repository?.full_name === repo && run.path === workflow &&
    run.event === "workflow_dispatch" && run.head_branch === "main" && run.head_sha === env.GITHUB_SHA &&
    run.run_attempt === 1 && run.status === "completed" && run.conclusion === "success", "Untrusted creation run");
  // The success job gets its name from the POST result, never from dispatch inputs.
  const { jobs, total_count } = await api.get(path + "/attempts/1/jobs?per_page=100");
  check(Array.isArray(jobs) && total_count === jobs.length && jobs.filter(j =>
    j.run_id === run.id && j.head_sha === run.head_sha && j.name === "draft-" + tag + "-" + releaseId &&
    j.status === "completed" && j.conclusion === "success").length === 1,
    "No successful receipt for this draft");
}

function emptyDraft(r) {
  check(Array.isArray(r.assets) && !r.assets.length, "New draft not empty");
}

async function inventory(api, releaseId, draft, notes, { distribution, create }, before) {
  const rows = await api.list("/releases");
  const others = new Map();
  let ids;
  let found = 0, previous = false, otherDraft = false;
  for (const r of rows) {
    check(typeof r.draft === "boolean" && typeof r.prerelease === "boolean" &&
      typeof r.tag_name === "string" && (r.name === null || typeof r.name === "string"), "Unusable release listing");
    if (releaseId && r.id === releaseId) {
      validateRelease(r, releaseId, draft, notes);
      if (create) emptyDraft(r);
      else ids = assetIds(r.assets, draft);
      found++;
      continue;
    }
    others.set(r.id, [r.tag_name, r.name, r.draft, r.prerelease]);
    check(![r.name ?? "", r.tag_name].some(value => value.toLowerCase().includes(version)),
      "Release or draft already exists");
    if (r.draft) otherDraft = true;
    if (r.draft || r.prerelease) continue;
    if (r.tag_name === "v1.7.0-public") previous = true;
    const match = /^v(\d+)\.(\d+)\.(\d+)-public$/.exec(r.tag_name);
    if (match) {
      const [, major, minor, patch] = match.map(Number);
      check(major < 1 || (major === 1 && (minor < 7 || (minor === 7 && patch === 0))), "Unexpected newer public version");
    }
  }
  // A pre-existing unrelated draft is known to exist. Do not mistake a public-only listing for write access.
  check(distribution || otherDraft, "Cannot confirm draft visibility");
  check(previous && found === (releaseId ? 1 : 0), "Release baseline or target missing");
  // Re-scan before each write and after it. Only the dedicated release may appear or change state.
  const snapshot = { others, ids };
  if (before) check(isDeepStrictEqual(snapshot, before), "Release inventory changed");
  return snapshot;
}

async function latest(api) {
  const r = await api.get("/releases/latest");
  check(r.id === 460769338 && r.tag_name === "v1.1.29-personal" && r.draft === false && r.prerelease === false,
    "STOP: personal Latest changed; do not publish, distribute or repair automatically");
}

async function refs(api, main) {
  for (const [ref, sha] of [["heads/main", main], ["heads/codex/source", commit], ["tags/" + tag, commit]]) {
    const r = await api.get("/git/ref/" + ref);
    check(r.ref === "refs/" + ref && r.object?.type === "commit" && r.object.sha === sha, "Branch or tag mismatch");
  }
}

export async function run(env, request, {
  clock = Date.now, deadline = ms => AbortSignal.timeout(ms), save = writeFile,
} = {}) {
  const distribution = env.MODE === "distribute";
  const create = env.PHASE === "create-draft";
  check(env.GITHUB_ACTIONS === "true" && env.GITHUB_EVENT_NAME === "workflow_dispatch" &&
    env.GITHUB_REPOSITORY === repo && env.GITHUB_REF === "refs/heads/main" &&
    env.GITHUB_WORKFLOW_REF === repo + "/" + workflow + "@refs/heads/main" &&
    /^[0-9a-f]{40}$/.test(env.GITHUB_SHA) && decimal(env.GITHUB_RUN_ID) &&
    env.GITHUB_RUN_ATTEMPT === "1" && env.GH_TOKEN, "Wrong dispatch context or missing token");
  check((env.MODE === "gate" || distribution) && (create || env.PHASE === "publish") &&
    env.CONFIRM === (create ? "CREATE " : "PUBLISH ") + tag &&
    (create ? (!distribution && !env.DRAFT_ID && !env.CREATE_RUN_ID) : decimal(env.DRAFT_ID)),
    "Wrong phase, confirmation or ID");
  const api = client(request, env.GH_TOKEN, deadline);
  const releaseId = create ? null : Number(env.DRAFT_ID);
  const today = (budget = 0) => {
    const now = clock();
    check(localDay.format(new Date(now)) === day && localDay.format(new Date(now + budget)) === day,
      "Signed Shanghai release date expired or too close to midnight");
  };
  if (!distribution) today();
  await latest(api);
  const repository = await api.get("");
  check(repository.full_name === repo && repository.default_branch === "main" && repository.private === false,
    "Repository changed");
  await refs(api, env.GITHUB_SHA);
  for (const sha of [env.GITHUB_SHA, commit]) {
    const file = await api.get("/contents/.github/workflows/sync-public-release.yml?ref=" + sha);
    check(file.type === "file" && file.sha === sync, "Sync workflow changed");
  }
  if (!create && !distribution) await receipt(api, env, releaseId);
  const source = await pinnedFile(api, "release-notes/1.8.0-public.md", "2d4473e667c7e77bd469a3bdcc0f38c81cae9127");
  const notes = "发布日期 " + day + "\n\n" + normalized(source).trim();
  const phase = { distribution, create };
  const before = await inventory(api, releaseId, !distribution, notes, phase);
  const { ids } = before;
  if (!create) {
    await inspect(api, releaseId, !distribution, notes, ids);
    const verifier = await pinnedFile(api, "site/public/js/public-manifest.js", "cc0ba001f033f9312da398d54f09bdbb68742bcf");
    const spki = /const spki = "([a-zA-Z0-9+/=]+)";/.exec(verifier)?.[1];
    check(spki, "Pinned public certificate key missing");
    for (const [i, file] of expected.entries()) {
      const bytes = await api.download(ids[i], file);
      if (file.name === manifest) verifyManifest(bytes, Buffer.from(spki, "base64"), notes);
      if (distribution) await save(join(env.RELEASE_DIR, file.name), bytes, { flag: "wx" });
    }
  }
  await refs(api, env.GITHUB_SHA);
  await inventory(api, releaseId, !distribution, notes, phase, before);
  if (!create) await inspect(api, releaseId, !distribution, notes, ids);
  await latest(api);
  if (distribution) return releaseId;
  today(apiTimeoutMs);
  let result;
  try {
    result = create ? await api.create(notes) : await api.publish(releaseId);
  } catch (error) {
    await latest(api);
    const reason = error instanceof Stop ? error.message : "Transport or response error";
    throw new Stop(reason + ". Write outcome uncertain. Inspect Releases and Latest manually. No retry or distribution.");
  }
  // This must be the first API call after either write.
  await latest(api);
  validateRelease(result, create ? result.id : releaseId, create, notes);
  if (create) {
    check(!before.others.has(result.id), "Draft ID already existed");
    emptyDraft(result);
  } else {
    check(assetIds(result.assets, false).every((n, i) => ids[i] === n), "Published assets changed");
  }
  await refs(api, env.GITHUB_SHA);
  await inventory(api, result.id, create, notes, phase, before);
  if (create) {
    const path = "/releases/" + result.id;
    const draft = await api.get(path);
    validateRelease(draft, result.id, true, notes);
    emptyDraft(draft);
    check(!(await api.list(path + "/assets")).length, "New draft not empty");
  } else {
    await inspect(api, releaseId, false, notes, ids);
  }
  return result.id;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    if (process.env.MODE === "distribute") await mkdir(process.env.RELEASE_DIR);
    const result = await run(process.env, fetch);
    await appendFile(process.env.GITHUB_OUTPUT, "release_id=" + result + "\n");
    console.log("Verified " + tag + ", release ID " + result + ". Personal Latest unchanged.");
  } catch (error) {
    // Never echo raw HTTP errors, asset URLs, response bodies, inputs or environment.
    console.error("::error::" + (error instanceof Stop ? error.message :
      "Verification or transport failed. Inspect Releases and Latest before any further action."));
    process.exitCode = 1;
  }
}
