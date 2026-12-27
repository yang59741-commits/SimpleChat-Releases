// Verify the GitHub APK first. Stable releases also require their signed manifest.
import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

const pointer = "public-manifest";
const manifest = "latest-public.json";
const apiOrigin = "https://api.cnb.cool";
const isBeta = tag => /^v\d+\.\d+\.\d+-beta\.[1-9]\d*$/.test(tag);

class SyncError extends Error {}

const defaultSleep = ms => new Promise(resolve => setTimeout(resolve, ms));

export async function syncCnb(env, request = fetch, read = readFile, sleep = defaultSleep) {
  const { CNB_TOKEN: token, CNB_REPO_SLUG: repo, RELEASE_TAG: tag, RELEASE_DIR: dir } = env;
  const beta = isBeta(tag);
  if (!token || repo !== "fuchat-app/releases" || !dir ||
      !(beta || /^v\d+\.\d+\.\d+-public$/.test(tag))) throw new SyncError("Invalid CNB release configuration");
  const root = `/${repo}/-/releases`;
  const apk = `Fu-chat-${tag.slice(1)}.apk`;

  async function api(path, data, allowMissing = false) {
    const url = new URL(path, apiOrigin);
    if (url.origin !== apiOrigin || !url.pathname.startsWith(root)) throw new SyncError("Unexpected CNB API origin");
    const response = await request(url, {
      method: data ? "POST" : "GET",
      headers: { Authorization: `Bearer ${token}`, Accept: "application/vnd.cnb.api+json", "Content-Type": "application/json" },
      body: JSON.stringify(data),
      redirect: "error",
      signal: AbortSignal.timeout(30_000),
    });
    if (allowMissing && response.status === 404) return null;
    if (!response.ok) throw new SyncError(`CNB API returned HTTP ${response.status}`);
    return response;
  }

  async function getOrCreate(name) {
    const existing = await api(`${root}/tags/${name}`, undefined, true);
    const result = existing ?? await api(root, {
      tag_name: name, name: `Fu chat ${name}`, target_commitish: "main",
      draft: false, prerelease: beta, make_latest: "false",
      body: beta ? "测试版。奇遇尚未完善，体验可能不佳，测试前请先备份。日常使用推荐稳定版。[测试说明与稳定版下载](https://app.287471.xyz/#beta)" : undefined,
    });
    const release = await result.json();
    if (!release.id || release.tag_name !== name || release.draft || Boolean(release.prerelease) !== beta) {
      throw new SyncError(`Unusable CNB release for ${name}`);
    }
    return release;
  }

  async function syncAsset(release, name, bytes) {
    const { id, tag_name: version, assets = [] } = release;
    const mutable = version === pointer && name === manifest;
    const expected = createHash("sha256").update(bytes).digest("hex");

    // Check the anonymous path used by clients, including when resuming an interrupted sync.
    async function matches({ allowMissing = false } = {}) {
      const url = `https://cnb.cool${root}/download/${version}/${name}`;
      const response = await request(url, {
        headers: { "Accept-Encoding": "identity", "Cache-Control": "no-cache" },
        credentials: "omit", cache: "no-store", signal: AbortSignal.timeout(180_000),
      });
      if (allowMissing && (response.status === 404 || response.status === 410)) return false;
      if (response.status !== 200 || !response.body) {
        throw new SyncError(`Anonymous CNB download failed for ${version}/${name} (HTTP ${response.status})`);
      }
      const hash = createHash("sha256");
      let length = 0;
      for await (const chunk of response.body) {
        length += chunk.length;
        if (length > bytes.length) return false;
        hash.update(chunk);
      }
      return length === bytes.length && hash.digest("hex") === expected;
    }

    if (assets?.some(asset => asset.name === name)) {
      if (await matches({ allowMissing: mutable })) return;
      if (!mutable) throw new SyncError(`Refusing to replace a different ${name} in ${version}`);
    }
    const base = `${root}/${encodeURIComponent(id)}`;
    const ticket = await api(`${base}/asset-upload-url`, {
      asset_name: name, size: bytes.length, overwrite: mutable, ttl: 0,
    });
    const { upload_url, verify_url } = await ticket.json();
    const verify = new URL(verify_url, apiOrigin);
    if (verify.origin !== apiOrigin || !verify.pathname.startsWith(`${base}/asset-upload-confirmation/`) ||
        new URL(upload_url).protocol !== "https:") throw new SyncError("Invalid CNB upload ticket");
    // The object store gets only the presigned PUT, never the CNB bearer token.
    const put = await request(upload_url, {
      method: "PUT", body: bytes, redirect: "error", signal: AbortSignal.timeout(180_000),
    });
    if (!put.ok) throw new SyncError(`CNB upload failed for ${name} (HTTP ${put.status})`);
    verify.searchParams.set("ttl", "0");
    await api(verify, {});
    for (let attempt = 1; attempt <= 3; attempt++) {
      if (await matches({ allowMissing: attempt < 3 })) return;
      if (attempt < 3) await sleep(1500);
    }
    throw new SyncError(`CNB SHA-256 mismatch for ${version}/${name}`);
  }

  const metadata = beta ? null : await read(join(dir, manifest));
  const packageBytes = await read(join(dir, apk));
  const release = await getOrCreate(tag);
  if (release.assets?.some(asset => /\.apk$/i.test(asset.name) && asset.name !== apk)) {
    throw new SyncError("Unexpected APK in CNB release");
  }
  await syncAsset(release, apk, packageBytes);
  // Beta is an independent installation. Never publish it to the stable update channel.
  if (beta) return tag;
  await syncAsset(release, manifest, metadata);
  // Only this tag is mutable. Copy the exact signed bytes from the verified GitHub release last.
  await syncAsset(await getOrCreate(pointer), manifest, metadata);
  return tag;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const verifiedTag = await syncCnb(process.env);
    console.log(`Verified anonymous CNB downloads for ${verifiedTag}` +
      (isBeta(verifiedTag) ? " (beta APK only)" : `, including ${pointer}/${manifest}`));
  } catch (error) {
    // Fetch and URL errors may contain a signed URL, so report only controlled messages.
    console.error(error instanceof SyncError ? error.message : "CNB request or release file failed");
    process.exitCode = 1;
  }
}
