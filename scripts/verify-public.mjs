import { createHash } from "node:crypto";
import { createReadStream } from "node:fs";
import { readFile, stat } from "node:fs/promises";
import { join } from "node:path";
import "../site/public/js/public-manifest.js";

const [tag, directory, localApk] = process.argv.slice(2);
const manifest = join(directory, "latest-public.json");
if ((await stat(manifest)).size > 1024 * 1024) throw Error("Manifest too large");
const release = await verifyPublicManifest(JSON.parse(await readFile(manifest, "utf8")));
if (tag !== "v" + release.versionName) throw Error("Signed version does not match tag");
const file = localApk || join(directory, release.fileName);
if ((await stat(file)).size !== release.size) throw Error("APK size mismatch");
const hash = createHash("sha256");
for await (const chunk of createReadStream(file)) hash.update(chunk);
if (hash.digest("hex") !== release.sha256) throw Error("APK SHA-256 mismatch");
console.log("Verified public manifest and APK for " + tag);
