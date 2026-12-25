// Fu chat 公开版 1.7.0 APK 签名证书的 RSA 公钥（SPKI）。官网和发布工作流共用此校验。
(() => {
  const spki = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAoI/kVpRIoHx+znVpChRfHuWJ5uIhMLuSYvejzRDpaVRzhyEd3F6tUPCMpBX6+KcPROcA0MGQ6PojIJs7teQnnn5qdPVhYaw35NqOiH21f+yGSxqJnFxxKyy07z/WjpEwdP2veSFwdk78mIWtVM1ZZod4fH+PiBDiGqpb/lHmZW7wtv7y1PqjTemb6ASUmv9sR9zQ8J4YHSjXaIdWUbZJZqWiiV8jhPbnJbILhkSy3FM6+2OrTTkYDdu6wp/p74z3Do8loc0NXv6y1Z38ShVmsbC9SH3b5Yu9pYQ2YEVjoh0ta7HDcixqm65jY/0fzvSxmEdSd5yn0SiyDlSQODGXZwIDAQAB";
  const decode = (text) => Uint8Array.from(atob(text), (c) => c.charCodeAt(0));

  globalThis.verifyPublicManifest = async ({ payload, signature }) => {
    if (typeof payload !== "string" || payload.length > 1024 * 1024 || typeof signature !== "string") {
      throw Error("Invalid public manifest");
    }
    const bytes = decode(payload);
    const algorithm = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" };
    const key = await crypto.subtle.importKey("spki", decode(spki), algorithm, false, ["verify"]);
    if (!await crypto.subtle.verify(algorithm, key, decode(signature), bytes)) throw Error("Invalid public signature");
    const release = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
    const { versionName, versionCode, fileName, packageName, size, sha256, urls, notes, publishedAt } = release;
    const path = "v" + versionName + "/" + fileName;
    if (packageName !== "com.simplechat.app.publicedition" || typeof versionName !== "string" ||
        !/^(?:(?:0|[1-9]\d*)\.){2}(?:0|[1-9]\d*)-public$/.test(versionName) ||
        !Number.isInteger(versionCode) || versionCode < 1 || versionCode > 2147483647 ||
        fileName !== "Fu-chat-" + versionName + ".apk" || !Number.isInteger(size) || size < 1 || size > 2147483648 ||
        typeof sha256 !== "string" || !/^[0-9a-f]{64}$/.test(sha256) || typeof notes !== "string" ||
        typeof publishedAt !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(publishedAt) ||
        !Array.isArray(urls) || urls.length !== 3 ||
        urls[0] !== "https://cnb.cool/fuchat-app/releases/-/releases/download/" + path ||
        urls[1] !== "https://dl.287471.xyz/" + path ||
        urls[2] !== "https://github.com/yang59741-commits/SimpleChat-Releases/releases/download/" + path) {
      throw Error("Invalid public release fields");
    }
    return release;
  };
})();
