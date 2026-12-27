import assert from "node:assert/strict";
import test from "node:test";
import { syncCnb } from "./sync-cnb.mjs";

const tag = "v1.8.0-public";
const apk = "Fu-chat-1.8.0-public.apk";
const manifest = "latest-public.json";
const pointer = `public-manifest/${manifest}`;
const repo = "fuchat-app/releases";
const root = `/${repo}/-/releases`;
const env = { CNB_REPO_SLUG: repo, CNB_TOKEN: "mock", RELEASE_TAG: tag, RELEASE_DIR: "fixture" };

function fixture({ badOrigin = false, badDownload = false, pointerResponse } = {}) {
  const releases = new Map();
  const files = new Map();
  const uploads = [];
  const reads = [];
  let pending;
  async function request(input, options) {
    const { hostname, pathname, searchParams } = new URL(input);
    if (hostname !== "api.cnb.cool") {
      assert.equal(options.headers?.Authorization, undefined);
      if (hostname === "storage.invalid") {
        assert.equal(options.method, "PUT");
        assert.equal(options.redirect, "error");
        pending = options.body;
        return new Response(null);
      }
      assert.equal(hostname, "cnb.cool");
      assert.equal(options.credentials, "omit");
      assert.equal(options.headers["Cache-Control"], "no-cache");
      assert.equal(options.cache, "no-store");
      assert.ok(pathname.startsWith(`${root}/download/`));
      const key = pathname.slice(root.length + "/download/".length);
      reads.push(key);
      const bytes = files.get(key);
      if (key === pointer && pointerResponse) return pointerResponse(bytes);
      return new Response(badDownload ? Buffer.alloc(bytes.length) : bytes);
    }
    assert.equal(options.headers.Authorization, "Bearer mock");
    assert.equal(options.redirect, "error");
    const [id, action, , name] = pathname.slice(root.length + 1).split("/");
    if (id === "tags") {
      return releases.has(action) ? Response.json(releases.get(action)) : new Response(null, { status: 404 });
    }
    assert.equal(options.method, "POST");
    const body = JSON.parse(options.body);
    if (pathname === root) {
      assert.equal(body.make_latest, "false");
      assert.equal(body.target_commitish, "main");
      const release = { id: String(releases.size + 1), tag_name: body.tag_name, prerelease: body.prerelease, assets: [] };
      releases.set(body.tag_name, release);
      return Response.json(release, { status: 201 });
    }
    const release = [...releases.values()].find(r => r.id === id);
    if (action === "asset-upload-url") {
      assert.equal(body.overwrite, release.tag_name === "public-manifest");
      const host = badOrigin ? "wrong.invalid" : "api.cnb.cool";
      return Response.json({
        upload_url: "https://storage.invalid/put",
        verify_url: `https://${host}${root}/${id}/asset-upload-confirmation/ticket/${body.asset_name}`,
      }, { status: 201 });
    }
    assert.equal(action, "asset-upload-confirmation");
    assert.equal(searchParams.get("ttl"), "0");
    const key = `${release.tag_name}/${name}`;
    uploads.push(key);
    if (!files.has(key)) release.assets.push({ name });
    files.set(key, pending);
    return new Response(null);
  }
  const run = (releaseTag = tag) => syncCnb({ ...env, RELEASE_TAG: releaseTag }, request,
    path => Buffer.from(`${releaseTag}:${path}`), async () => {});
  return { files, uploads, reads, run, releases };
}

test("verify anonymous downloads before moving the pointer and skip identical uploads", async () => {
  const { run, files, uploads } = fixture();
  await run();
  await run();
  assert.deepEqual(uploads, [`${tag}/${apk}`, `${tag}/${manifest}`, pointer]);
  files.set(pointer, Buffer.from("old"));
  await run();
  assert.deepEqual(uploads.slice(3), [pointer]);
  files.set(`${tag}/${apk}`, Buffer.from("other APK"));
  await assert.rejects(run, /Refusing to replace/);
  assert.equal(uploads.length, 4);
});

test("two releases update one anonymous pointer without changing the previous version", async () => {
  const { run, files, uploads, reads } = fixture();
  await run();
  const first = files.get(pointer);
  assert.deepEqual(first, files.get(`${tag}/${manifest}`));
  const next = "v1.8.1-public";
  assert.equal(await run(next), next);
  assert.notDeepEqual(files.get(pointer), first);
  assert.deepEqual(files.get(pointer), files.get(`${next}/${manifest}`));
  assert.deepEqual(files.get(`${tag}/${manifest}`), first);
  assert.deepEqual(uploads.slice(3), [`${next}/Fu-chat-1.8.1-public.apk`, `${next}/${manifest}`, pointer]);
  assert.deepEqual(reads.slice(-4), [`${next}/Fu-chat-1.8.1-public.apk`, `${next}/${manifest}`, pointer, pointer]);
  await run(next);
  assert.equal(uploads.length, 6);
});

test("upload confirmation alone cannot mark a private, missing or stale pointer as mirrored", async () => {
  for (const status of [401, 403, 404]) {
    const { run, uploads } = fixture({ pointerResponse: () => new Response(null, { status }) });
    await assert.rejects(run, new RegExp(`public-manifest/latest-public.json .*HTTP ${status}`));
    assert.equal(uploads.at(-1), pointer);
  }
  let cached;
  const { run } = fixture({ pointerResponse: bytes => new Response(cached ??= bytes) });
  await run();
  await assert.rejects(run("v1.8.1-public"), /SHA-256 mismatch for public-manifest/);
});

test("a corrupt APK or a cross-origin confirmation never advances public-manifest", async () => {
  const corrupt = fixture({ badDownload: true });
  await assert.rejects(corrupt.run, /SHA-256 mismatch/);
  assert.deepEqual(corrupt.uploads, [`${tag}/${apk}`]);
  const redirect = fixture({ badOrigin: true });
  await assert.rejects(redirect.run, /Invalid CNB upload ticket/);
  assert.deepEqual(redirect.uploads, []);
});

test("missing token and personal tags stop before any file or network access", async () => {
  for (const change of [{ CNB_TOKEN: "" }, { RELEASE_TAG: "v1.2.24-personal" }, { RELEASE_TAG: "v1.8.2-alpha.6" }]) {
    await assert.rejects(syncCnb({ ...env, ...change }, assert.fail, assert.fail, async () => {}), /configuration/);
  }
});

test("beta mirrors only the APK as a prerelease and keeps the stable manifest intact", async () => {
  const { run, files, uploads, reads, releases } = fixture();
  await run();
  const stable = files.get(pointer);
  const beta = "v1.8.2-beta.1";
  const path = beta + "/Fu-chat-1.8.2-beta.1.apk";
  uploads.length = reads.length = 0;
  await run(beta);
  await run(beta);
  assert.equal(releases.get(beta).prerelease, true);
  assert.equal(releases.get(tag).prerelease, false);
  assert.deepEqual(uploads, [path]);
  assert.deepEqual(reads, [path, path]);
  assert.deepEqual(files.get(pointer), stable);
  releases.get(beta).prerelease = false;
  await assert.rejects(run(beta), /Unusable CNB release/);
});

test("stale 404 pointer self-heals via overwrite and brief propagation delay recovers on retry", async () => {
  let pointerReads = 0;
  const { run, releases, uploads } = fixture({
    pointerResponse(bytes) {
      pointerReads++;
      // 1st read: orphaned 404 before upload; 2nd read: brief 404 propagation lag; 3rd read: consistent bytes.
      if (pointerReads <= 2) return new Response(null, { status: 404 });
      return new Response(bytes);
    },
  });
  releases.set("public-manifest", { id: "99", tag_name: "public-manifest", assets: [{ name: manifest }] });
  assert.equal(await run(), tag);
  assert.equal(uploads.at(-1), pointer);
  assert.equal(pointerReads, 3);
});
