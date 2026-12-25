// Run offline with PUBLIC_180_ARCHIVE pointing to the local signed archive.
// Git only reads the two pinned public blobs from an existing local object database.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { join, basename } from "node:path";
import test from "node:test";
import { run, verifyManifest, validateSignedFields } from "./gate.mjs";

globalThis.fetch = () => assert.fail("network disabled");
const repo = "yang59741-commits/SimpleChat-Releases";
const root = "https://api.github.com/repos/" + repo;
const workflow = ".github/workflows/release-public-180-once.yml";
const main = "a".repeat(40);
const sha = "f7a2d38b8970b22439f2d2a27a859f0898e3bd09";
const tag = "v1.8.0-public";
const now = Date.parse("2026-12-25T16:30:00Z"); // Shanghai Dec 26, UTC Dec 25.
const apk = "Fu-chat-1.8.0-public.apk";
const manifest = "latest-public.json";
const archive = name => readFileSync(join(process.env.PUBLIC_180_ARCHIVE, name));
assert.equal(archive("source.commit").toString().trim(), sha);
const notes = archive("release-notes.md").toString().replaceAll("\r\n", "\n").trimEnd();
const bytes = [archive(manifest), archive("Fu-chat-1.8.0-public-非本人专属.apk")];
const git = (...args) => execFileSync("git", ["--no-lazy-fetch", ...args]);
const blobs = {};
for (const name of ["release-notes/1.8.0-public.md", "site/public/js/public-manifest.js"]) {
  const ref = sha + ":" + name;
  blobs["/contents/" + name + "?ref=" + sha] = {
    type: "file", encoding: "base64", sha: git("rev-parse", ref).toString().trim(),
    content: git("cat-file", "blob", ref).toString("base64"),
  };
}
const latest = { id: 460769338, tag_name: "v1.1.29-personal", draft: false, prerelease: false, name: null };
const previous = { ...latest, id: 99, tag_name: "v1.7.0-public" };
const archived = { ...latest, id: 88, draft: true, tag_name: "old", name: "untouched draft" };
const firstPage = [latest, previous, ...Array.from({ length: 98 }, (_, i) =>
  ({ ...latest, tag_name: "old-" + i, id: i + 1000 }))];
const list1 = "/releases?per_page=100&page=1";
const list2 = "/releases?per_page=100&page=2";
const assets = "/releases/901/assets?per_page=100&page=1";
const receipt = "/actions/runs/300";
const jobs = receipt + "/attempts/1/jobs?per_page=100";
const download = "/releases/assets/";
const ref = "/git/ref/";
const json = (value, status = 200, headers) => Response.json(value, { status, headers });
const status = n => new Response("untrusted remote error details", { status: n });
const redirect = location => new Response(null, { status: 302, headers: { location } });
const stream = data => new Response(new ReadableStream({
  start(c) { c.enqueue(data.subarray(0, 29)); c.enqueue(data.subarray(29)); c.close(); },
}));

function fixture(mode = "publish") {
  const create = mode === "create-draft", distributeOnly = mode === "distribute-only";
  const published = mode === "distribute" || distributeOnly;
  const env = {
    GITHUB_ACTIONS: "true", GITHUB_EVENT_NAME: "workflow_dispatch", GITHUB_REF: "refs/heads/main",
    GITHUB_REPOSITORY: repo, GITHUB_WORKFLOW_REF: repo + "/" + workflow + "@refs/heads/main",
    GITHUB_RUN_ID: create ? "300" : "301", GITHUB_RUN_ATTEMPT: "1", GITHUB_SHA: main,
    MODE: published ? "distribute" : "gate", PHASE: create ? "create-draft" : distributeOnly ? "distribute-only" : "publish",
    CONFIRM: (create ? "CREATE " : distributeOnly ? "DISTRIBUTE " : "PUBLISH ") + tag, DRAFT_ID: create ? "" : "901",
    CREATE_RUN_ID: (create || distributeOnly) ? "" : "300", GH_TOKEN: "offline", RELEASE_DIR: "memory",
  };
  const r = {
    id: 901, name: "Fu chat 1.8.0-public", draft: !published, prerelease: false, body: notes,
    tag_name: tag, target_commitish: sha, author: { login: "github-actions[bot]", id: 41898282 },
    published_at: published ? new Date(now).toISOString() : null,
    assets: create ? [] : [manifest, apk].map((name, i) => ({
      id: i + 41, name, state: "uploaded", size: bytes[i].length, digest: "sha256:" + [
        "e2aa48da2fed19c6f2047f895494841c22c6c031bcd61df75d437f186ee545ac",
        "202d0d96ac4792cac369e0aaafeeedc4f3999d186a483533f6a7fef4dab05ae4",
      ][i], browser_download_url: "https://github.com/" + repo + "/releases/download/" + tag + "/" + name,
    })),
  };
  const f = {
    env, r, calls: [], writes: [], saved: [], times: [], page2: create ? [archived] : [archived, r],
    run: { id: 300, repository: { full_name: repo }, path: workflow, event: "workflow_dispatch", head_branch: "main",
      head_sha: main, run_attempt: 1, status: "completed", conclusion: "success" },
    job: { run_id: 300, head_sha: main, name: "draft-v1.8.0-public-901", status: "completed", conclusion: "success" },
    options: {
      clock: () => now, deadline: ms => { f.times.push(ms); return AbortSignal.timeout(ms); },
      save(path, data, flags) {
        assert.equal(flags.flag, "wx");
        assert.ok(data.equals(bytes[f.saved.length]));
        f.saved.push(basename(path));
      },
    },
  };

  async function request(input, init) {
    const url = String(input);
    const cdn = url.startsWith("https://release-assets.githubusercontent.com/");
    const path = cdn ? "cdn" : url.slice(root.length);
    const method = init.method ?? "GET";
    f.calls.push(path);
    if (method !== "GET") f.writes.push({ method, path, body: JSON.parse(init.body) });
    if (cdn) {
      assert.equal(init.headers.Authorization, undefined);
      assert.equal(init.credentials, "omit");
      assert.equal(init.redirect, "error");
      return stream(bytes[1]);
    }
    assert.ok(url.startsWith(root));
    assert.equal(init.headers.Authorization, "Bearer offline");
    assert.ok(init.signal instanceof AbortSignal);
    assert.equal(init.redirect, path.startsWith(download) ? "manual" : "error");
    const intercept = f.override?.(path, init);
    if (intercept) return intercept;
    if (path === "") return json({ full_name: repo, private: false, default_branch: "main" });
    if (path === "/releases/latest") return json(latest);
    if (path.startsWith(ref)) return json({ ref: "refs/" + path.slice(ref.length),
      object: { type: "commit", sha: path.endsWith("/main") ? main : sha } });
    if (path.startsWith("/contents/.github/workflows/sync-public-release.yml?ref="))
      return json({ type: "file", sha: "bb8d1c90e51a77ec69cf1fd144dc507a3d8e684c" });
    if (Object.hasOwn(blobs, path)) return json(blobs[path]);
    if (path === receipt) return json(f.run);
    if (path === jobs) return json({ jobs: [f.job], total_count: 1 });
    if (path === list1) return json(firstPage, 200, { link: '<ignored>; rel="next"' });
    if (path === list2) return json(f.page2);
    if (path === "/releases" && method === "POST") {
      f.page2.push(r);
      return json(r, 201);
    }
    if (path === "/releases/901") {
      if (method === "PATCH") {
        const patch = JSON.parse(init.body);
        r.tag_name = patch.tag_name;
        r.target_commitish = patch.target_commitish;
        r.name = patch.name;
        r.body = patch.body;
        r.draft = false;
        r.published_at = new Date(now).toISOString();
        for (const a of r.assets) a.browser_download_url = a.browser_download_url.replace("untagged-abcd", tag);
      }
      return json(r);
    }
    if (path === assets) return json(r.assets);
    if (path === download + "41") return stream(bytes[0]);
    if (path === download + "42") return redirect("https://release-assets.githubusercontent.com/test");
    assert.fail("unexpected API call");
  }
  f.execute = () => run(env, request, f.options);
  return f;
}

async function blocked(f, reason) {
  await assert.rejects(f.execute(), reason);
  assert.deepEqual(f.writes, []);
  assert.ok(!f.calls.some(path => path.startsWith("/releases/88")));
}

test("manual create reads all drafts and writes only the dedicated empty draft", async () => {
  const f = fixture("create-draft");
  assert.equal(await f.execute(), 901);
  assert.deepEqual(f.writes, [{ method: "POST", path: "/releases", body: {
    tag_name: tag, target_commitish: sha, name: "Fu chat 1.8.0-public", body: notes,
    draft: true, prerelease: false, make_latest: "false",
  } }]);
  assert.equal(f.calls.filter(p => p === list2).length, 3);
  const write = f.calls.indexOf("/releases");
  assert.deepEqual(f.calls.slice(write - 1, write + 2), ["/releases/latest", "/releases", "/releases/latest"]);
  assert.ok(f.calls.slice(write).includes(assets));
  assert.ok(!f.calls.some(p => p.startsWith("/releases/88") || p.startsWith(download)));
});

test("publish re-reads after real signed bytes and issues one explicit PATCH, then Latest first", async () => {
  const f = fixture();
  f.r.body = notes.replaceAll("\n", "\r\n");
  for (const a of f.r.assets) a.browser_download_url = a.browser_download_url.replace(tag, "untagged-abcd");
  assert.equal(await f.execute(), 901);
  assert.deepEqual(f.writes, [{ method: "PATCH", path: "/releases/901",
    body: { tag_name: tag, target_commitish: sha, name: "Fu chat 1.8.0-public", body: notes,
      draft: false, prerelease: false, make_latest: "false" } }]);
  assert.equal(f.calls.filter(p => p === list2).length, 3);
  assert.equal(f.calls.filter(p => p === assets).length, 3);
  assert.ok(f.calls.includes("cdn"));
  assert.ok(f.times.includes(30_000) && f.times.filter(n => n === 180_000).length === 2);
  const patch = f.calls.lastIndexOf("/releases/901", f.calls.lastIndexOf("/releases/901") - 1);
  assert.equal(f.calls[patch - 1], "/releases/latest");
  assert.equal(f.calls[patch + 1], "/releases/latest");
  assert.deepEqual(f.saved, []);
});

test("same-run distribution re-downloads exactly both files, allows read-only retry and distribute-only recovery", async () => {
  const f = fixture("distribute");
  f.page2 = [f.r]; // read-only listing has no draft visibility
  f.env.GITHUB_RUN_ATTEMPT = "2";
  assert.equal(await f.execute(), 901);
  assert.deepEqual(f.saved, [manifest, apk]);
  assert.deepEqual(f.writes, []);
  assert.ok(!f.calls.includes(receipt));

  const recovery = fixture("distribute-only");
  recovery.page2 = [recovery.r];
  recovery.r.author = { login: "yang59741-commits", id: 232020383 };
  assert.equal(await recovery.execute(), 901);
  assert.deepEqual(recovery.saved, [manifest, apk]);
  assert.deepEqual(recovery.writes, []);
  assert.ok(!recovery.calls.includes(receipt));

  for (const bad of [
    { MODE: "gate" }, { CONFIRM: "PUBLISH " + tag }, { CREATE_RUN_ID: "300" }, { GITHUB_RUN_ATTEMPT: "0" }, { DRAFT_ID: "" },
  ]) {
    const rejected = fixture("distribute-only");
    Object.assign(rejected.env, bad);
    await blocked(rejected);
    assert.deepEqual(rejected.calls, []);
  }
  const unpublished = fixture("distribute-only");
  unpublished.r.draft = true;
  unpublished.r.published_at = null;
  await blocked(unpublished, /identity|date/);
});

test("an existing tag can leave branch metadata unchanged, but the actual tag must match on every path", async () => {
  for (const mode of ["create-draft", "publish", "distribute-only"]) {
    const f = fixture(mode);
    f.r.target_commitish = mode === "distribute-only" ? "codex/source" : "main";
    f.override = (p, opt) => {
      if (opt.method === "PATCH") {
        f.r.draft = false;
        f.r.published_at = new Date(now).toISOString();
        return json(f.r); // An existing tag makes GitHub ignore target_commitish.
      }
    };
    assert.equal(await f.execute(), 901);
    assert.equal(f.writes.length, mode === "distribute-only" ? 0 : 1);
    const drift = fixture(mode);
    drift.r.target_commitish = "main";
    drift.override = p => p === ref + "tags/" + tag &&
      json({ ref: "refs/tags/" + tag, object: { type: "commit", sha: main } });
    await blocked(drift, /Branch or tag/);
  }
});

test("only a saved draft may have a trailing line break, never a changed published body", async () => {
  for (const [mode, suffix] of [["publish", "  "], ["distribute", "\n"], ["distribute-only", "\t"]]) {
    const f = fixture(mode);
    f.r.body += suffix;
    await blocked(f, /identity/);
    assert.deepEqual(f.saved, []);
  }
});

test("Web UI Save draft metadata drift by repo owner is normalized on publish while untrusted edits fail", async () => {
  const f = fixture();
  f.r.author = { login: "yang59741-commits", id: 232020383 };
  f.r.target_commitish = "main";
  f.r.body = notes.replaceAll("\n", "\r\n") + "\r\n";
  // Also tolerate unrelated legacy draft with tag_name: null and publish even if no unrelated draft remains.
  f.page2 = [{ ...archived, tag_name: null }, f.r];
  assert.equal(await f.execute(), 901);
  assert.equal(f.writes[0].body.target_commitish, sha);
  assert.equal(f.writes[0].body.body, notes);

  const noOtherDraft = fixture();
  noOtherDraft.page2 = [noOtherDraft.r];
  assert.equal(await noOtherDraft.execute(), 901);

  const nullTagCreate = fixture("create-draft");
  nullTagCreate.page2 = [{ ...archived, tag_name: null }];
  assert.equal(await nullTagCreate.execute(), 901);

  for (const bad of [
    { target_commitish: "evil" },
    { author: { login: "yang59741-commits", id: 42 } },
    { author: { login: "someone-else", id: 232020383 } },
  ]) {
    const rejected = fixture();
    Object.assign(rejected.r, bad);
    await blocked(rejected, /identity/);
  }
});

test("wrong dispatch, repository, branch, attempt, mode, credentials, confirmation or ID", async () => {
  for (const change of [
    { GITHUB_REF: "refs/heads/codex/source" }, { GITHUB_SHA: "short" }, { GITHUB_EVENT_NAME: "release" },
    { GITHUB_REPOSITORY: "someone/other" }, { GITHUB_WORKFLOW_REF: "other" }, { GITHUB_RUN_ATTEMPT: "2" },
    { MODE: "post" }, { PHASE: "create-draft" }, { CONFIRM: "PUBLISH" }, { GH_TOKEN: "" },
    ...["", "-4", "00", "0", "1e4", "901\n", "901/other", "9007199254740992"].map(DRAFT_ID => ({ DRAFT_ID })),
  ]) {
    const f = fixture();
    Object.assign(f.env, change);
    await blocked(f);
    assert.deepEqual(f.calls, []);
  }
  const f = fixture("create-draft");
  f.env.DRAFT_ID = "88";
  await blocked(f);
});

test("untrusted, stale, unsuccessful, missing or unrelated creation receipts", async () => {
  for (const change of [
    { head_sha: sha }, { head_branch: "test" }, { event: "push" }, { path: "unrelated" }, { run_attempt: 2 },
    { conclusion: "failure" }, { status: "in_progress" }, { id: 301 }, { repository: {} },
  ]) {
    const f = fixture();
    Object.assign(f.run, change);
    await blocked(f, /creation run/);
  }
  for (const change of [{ run_id: 500 }, { head_sha: sha }, { name: "draft-v1.8.0-public-88" },
    { status: "in_progress" }, { conclusion: "skipped" }]) {
    const f = fixture();
    Object.assign(f.job, change);
    await blocked(f, /receipt/);
  }
  for (const CREATE_RUN_ID of ["", "301", "../300", "0"]) {
    const f = fixture();
    f.env.CREATE_RUN_ID = CREATE_RUN_ID;
    await blocked(f, /creation run/);
  }
  const f = fixture();
  f.env.DRAFT_ID = "88";
  await blocked(f, /receipt/);
});

test("tag or title collision on later pages, inaccessible or duplicate pages and newer version", async () => {
  for (const rows of [
    [archived, { ...archived, id: 30, tag_name: tag }],
    [archived, { ...previous, id: 31, name: "Fu chat 1.8.0-public" }],
    [archived, { ...previous, id: 32, tag_name: "v1.8.1-public" }],
    [archived, { ...previous, id: 33, tag_name: "v2.0.0-public" }],
    [archived, previous], [], [{}],
  ]) {
    const f = fixture("create-draft");
    f.page2 = rows;
    await blocked(f);
    assert.ok(f.calls.includes(list2));
  }
  const f = fixture();
  f.page2.push({ ...archived, id: 903, tag_name: tag });
  await blocked(f, /already exists/);
  const truncated = fixture("create-draft");
  truncated.override = p => p === list2 && status(403);
  await blocked(truncated, /403/);
});

test("a short page with a next link must not hide a conflicting draft or missing page", async () => {
  for (const link of ['<ignored>; rel=next', '<ignored>; REL = "next"']) {
    const f = fixture("create-draft");
    f.override = p => p === list1 ? json([previous, archived], 200, { link }) :
      p === list2 && json([{ ...archived, id: 70, tag_name: tag }]);
    await blocked(f, /already exists/);
  }
  const f = fixture("create-draft");
  f.override = p => p === list1 ? json([previous, archived], 200, { link: '<ignored>; rel="next"' }) :
    p === list2 && json([]);
  await blocked(f, /pagination/);
});

test("a conflicting tag or title during final ref checks blocks the POST", async () => {
  for (const change of [{ id: 89, name: "Fu chat 1.8.0-public" }, { id: 89, tag_name: tag }]) {
    const f = fixture("create-draft");
    f.override = p => {
      if (p === ref + "tags/" + tag && f.calls.includes(list2)) f.page2.push({ ...archived, ...change });
    };
    await blocked(f, /already exists/);
  }
});

test("creation does not depend on an unrelated draft existing or keeping its name", async () => {
  const none = fixture("create-draft");
  none.page2 = [previous];
  none.override = p => p === list1 && json(none.page2);
  assert.equal(await none.execute(), 901);
  const renamed = fixture("create-draft");
  renamed.override = p => {
    if (p === ref + "tags/" + tag && renamed.calls.includes(list2)) renamed.page2[0] = { ...archived, name: "renamed" };
  };
  assert.equal(await renamed.execute(), 901);
  assert.ok(!renamed.calls.some(p => p.startsWith("/releases/88")));
});

test("a newly created draft must be uniquely listed and independently empty before receipt", async () => {
  for (const race of ["missing", "conflict", "assets", "changed", "listing"]) {
    const f = fixture("create-draft");
    f.override = p => {
      if (!f.writes.length) return;
      if (p === list2 && race === "missing") return json([archived]);
      if (p === list2 && race === "conflict") return json([...f.page2, { ...f.r, id: 902 }]);
      if (p === list2 && race === "listing") return json([archived, { ...f.r, assets: [{ id: 42 }] }]);
      if (p === assets && race === "assets") return json([{ id: 42 }]);
      if (p === "/releases/901" && race === "changed") return json({ ...f.r, body: "changed" });
    };
    await assert.rejects(f.execute(), /missing|already exists|empty|identity/);
    assert.equal(f.writes.length, 1);
    assert.equal(f.calls[f.calls.indexOf("/releases") + 1], "/releases/latest");
    assert.ok(!f.calls.some(p => p.startsWith("/releases/88")));
  }
});

test("wrong main, source, lightweight tag, sync blob, candidate bytes, visibility or Latest", async () => {
  for (const path of ["heads/main", "heads/codex/source", "tags/" + tag]) {
    for (const object of [{ type: "commit", sha: "b".repeat(40) }, { type: "tag", sha }]) {
      const f = fixture("create-draft");
      f.override = p => p === ref + path && json({ ref: "refs/" + path, object });
      await blocked(f, /Branch or tag/);
    }
  }
  for (const [prefix, answer] of [
    ["", json({ full_name: repo, default_branch: "other", private: false })],
    ["/contents/.github/", json({ type: "file", sha: main })],
    ["/contents/release-notes/", json({ ...Object.values(blobs)[0], content: "AA==" })],
    ["/releases/latest", json({ ...latest, id: 12 })],
    ["/releases/latest", json({ ...latest, tag_name: tag })],
    ["/releases/latest", status(404)],
    [list1, json([archived])],
    [receipt, status(403)], [jobs, status(404)],
  ]) {
    const f = fixture();
    f.override = p => (prefix === "" ? p === "" : p.startsWith(prefix)) && answer;
    await blocked(f);
  }
});

test("release identity, author, draft flags, notes, and publication date are exact", async () => {
  for (const change of [
    { tag_name: "other" }, { target_commitish: "other" }, { author: { id: 42 } }, { id: 902 },
    { body: notes + "!" }, { name: "other" }, { draft: false }, { prerelease: true }, { published_at: "invalid" },
  ]) {
    const f = fixture();
    Object.assign(f.r, change);
    await blocked(f);
    assert.ok(!f.calls.includes(download + "41"));
  }
  const publishedWrongTarget = fixture("distribute");
  publishedWrongTarget.r.target_commitish = "other";
  await blocked(publishedWrongTarget, /identity/);
  const f = fixture("distribute");
  f.r.published_at = "2026-12-26T16:00:00Z";
  await blocked(f, /date/);
  const g = fixture("distribute");
  g.r.assets[1].browser_download_url += "?unexpected";
  await blocked(g, /Legacy/);
});

test("extra, duplicate, missing, misnamed, pending, wrong-sized, swapped or wrong-digest assets", async () => {
  for (const mutate of [
    a => a.pop(), a => a.push({ ...a[1], name: "extra.apk" }), a => a.push({ ...a[0], name: "other" }),
    a => { a[1] = a[0]; }, a => { a[0].id = a[1].id; }, a => { a[0].id = "41"; },
    a => { a[1].name = "Fu-chat-1.8.0.apk"; }, a => { a[1].name = "Fu-chat-1.8.0-public-非本人专属.apk"; },
    a => { a[1].state = "new"; }, a => { a[0].digest = null; }, a => { a[1].digest = "sha256:" + main; },
    a => { a[1].browser_download_url = "https://untrusted.invalid/file"; },
    a => { a[0].browser_download_url = a[0].browser_download_url.replace(tag, "v1.7.0-public"); },
    a => a[0].size++, a => a[1].size--,
  ]) {
    const f = fixture();
    mutate(f.r.assets);
    await blocked(f);
    assert.ok(!f.calls.includes(download + "41"));
  }
  const f = fixture();
  f.override = p => p === assets && json([{ ...f.r.assets[0], id: 43 }, f.r.assets[1]]);
  await blocked(f, /inventory/);
  const stale = fixture();
  stale.override = p => p === list2 && json([archived, { ...stale.r,
    assets: [{ ...stale.r.assets[0], id: 43 }, stale.r.assets[1]] }]);
  await blocked(stale, /inventory/);
  const g = fixture();
  g.override = p => p === assets ? json(g.r.assets, 200, { link: '<ignored>; rel="next"' }) :
    p === assets.slice(0, -1) + "2" && json([{ id: 43, name: "extra" }]);
  await blocked(g, /exactly/);
});

test("real RSA signature, signed package, version, date, notes, ordered URLs and APK fields", () => {
  const envelope = JSON.parse(bytes[0]);
  const signed = JSON.parse(Buffer.from(envelope.payload, "base64"));
  const js = Buffer.from(Object.values(blobs)[1].content, "base64").toString();
  const key = Buffer.from(js.match(/const spki = "([^"]+)"/)[1], "base64");
  verifyManifest(bytes[0], key, notes);
  const sig = Buffer.from(envelope.signature, "base64");
  sig[0] ^= 1;
  assert.throws(() => verifyManifest(Buffer.from(JSON.stringify({ ...envelope, signature: sig.toString("base64") })),
    key, notes), /signature/);
  for (const change of [
    { versionName: "1.8.1-public" }, { versionCode: 12 }, { publishedAt: "2026-12-25" }, { packageName: "other" },
    { notes: "edited" }, { size: 1 }, { sha256: "0".repeat(64) }, { fileName: "renamed.apk" },
    { urls: [...signed.urls].reverse() }, { urls: signed.urls.slice(0, 2) },
    ...signed.urls.map((_, n) => ({ urls: signed.urls.map((s, i) => i === n ? s + "?" : s) })),
  ]) assert.throws(() => validateSignedFields({ ...signed, ...change }, notes), /Signed fields/);
});

test("wrong CDN, insecure redirect, partial HTTP, truncation, oversize or corrupted actual bytes", async () => {
  for (const response of [
    redirect("https://untrusted.invalid/"), redirect("http://release-assets.githubusercontent.com/x"),
    redirect("https://user@release-assets.githubusercontent.com/x"), status(206), status(403),
    stream(bytes[0].subarray(1)), stream(Buffer.alloc(bytes[0].length + 1)), stream(Buffer.alloc(bytes[0].length)),
  ]) {
    const f = fixture();
    f.override = p => p === download + "41" && response;
    await blocked(f, /redirect|download|asset/i);
  }
  const f = fixture();
  f.override = p => p === download + "42" && new Response(new ReadableStream({
    start(c) { c.enqueue(bytes[1].subarray(1)); c.enqueue(Uint8Array.of(0)); c.close(); },
  }));
  await blocked(f, /Asset bytes/);
});

test("race after downloads or date crossing immediately before write", async () => {
  for (const race of ["swap", "edit", "latest", "tag", "midnight", "inventory", "tooLate"]) {
    const f = fixture();
    let after = false;
    f.override = p => {
      if (p === download + "42") {
        after = true;
        if (race === "swap") f.r.assets[1].id++;
        if (race === "edit") f.r.body += "!";
        if (race === "inventory") f.page2.push({ ...archived, id: 89, tag_name: tag });
      }
      if (after && race === "latest" && p === "/releases/latest") return json({ ...latest, id: 2 });
      if (after && race === "tag" && p === ref + "tags/" + tag) return status(404);
    };
    f.options.clock = () => {
      if (after && race === "midnight") return Date.parse("2026-12-26T16:00:00Z");
      if (after && race === "tooLate") return Date.parse("2026-12-26T15:59:59Z");
      return now;
    };
    await blocked(f);
    assert.ok(after);
  }
  const f = fixture("create-draft");
  f.options.clock = () => Date.parse("2026-12-25T15:59:59Z");
  await blocked(f, /date expired/);
  assert.deepEqual(f.calls, []);
});

function stall(signal) {
  return new Promise((_, reject) => {
    const timer = setTimeout(() => reject(Error("deadline was not connected")), 1500);
    signal.addEventListener("abort", () => { clearTimeout(timer); reject(signal.reason); }, { once: true });
  });
}

test("metadata and streaming deadlines abort before writing", async () => {
  for (const path of [list2, download + "41", download + "42"]) {
    const f = fixture();
    f.options.deadline = () => AbortSignal.timeout(15);
    f.override = (p, opt) => {
      if (p !== path) return;
      if (p === list2) return stall(opt.signal);
      return new Response(new ReadableStream({ start: () => stall(opt.signal) }));
    };
    await blocked(f, { name: "TimeoutError" });
  }
});

test("a conflicting POST response or incorrect published response never authorizes the next job", async () => {
  for (const change of [{ id: 88 }, { assets: [{ name: "anything" }] }, { target_commitish: "other" }]) {
    const f = fixture("create-draft");
    f.override = p => p === "/releases" && json({ ...f.r, ...change }, 201);
    await assert.rejects(f.execute(), /already existed|not empty|identity/);
    assert.equal(f.writes.length, 1);
    assert.equal(f.calls.at(-1), "/releases/latest");
  }
  for (const change of [{ id: 902 }, { draft: true }, { assets: [] }]) {
    const f = fixture();
    f.override = (p, opt) => opt.method === "PATCH" &&
      json({ ...f.r, draft: false, published_at: new Date(now).toISOString(), ...change });
    await assert.rejects(f.execute(), /identity|exactly/);
    assert.equal(f.writes.length, 1);
    assert.equal(f.calls.at(-1), "/releases/latest");
  }
});

test("ambiguous POST and PATCH, HTTP errors and post-write Latest drift never retry or repair", async () => {
  for (const [mode, failure] of [
    ["create-draft", "timeout"], ["create-draft", 403], ["create-draft", 422],
    ["publish", "timeout"], ["publish", 500], ["publish", "latest"], ["publish", "missing"],
  ]) {
    const f = fixture(mode);
    f.options.deadline = () => AbortSignal.timeout(25);
    f.override = (p, opt) => {
      if (opt.method && opt.method !== "GET") {
        if (failure === "timeout") return stall(opt.signal);
        if (typeof failure === "number") return status(failure);
      }
      if (p === "/releases/latest" && f.writes.length) {
        if (failure === "latest") return json({ ...latest, id: 901 });
        if (failure === "missing") return status(503);
      }
    };
    await assert.rejects(f.execute(), error => {
      if (typeof failure === "number") assert.match(error.message, new RegExp("HTTP " + failure));
      assert.doesNotMatch(error.message, /untrusted remote error details|offline/);
      return /uncertain|Latest changed|HTTP 503/.test(error.message);
    });
    assert.equal(f.writes.length, 1);
    assert.equal(f.calls.at(-1), "/releases/latest");
    assert.ok(!f.calls.includes("/releases/460769338"));
    assert.deepEqual(f.saved, []);
  }
});
