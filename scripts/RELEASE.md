# Fu chat 公开版发布与联调

仅适用于 `com.simplechat.app.publicedition` 和 `yang59741-commits/SimpleChat-Releases`。首次过渡使用 `v1.8.0-public`，versionCode 为 11。旧客户端从 GitHub 版本列表检查更新，安装这次过渡版后才有国内检查能力。

## 首次联调前核查 Actions 配置

在发布仓库的 **Settings → Secrets and variables → Actions** 核对下表中的名称、授权范围和可用状态，不读取、复制或打印令牌。分发作业没有绑定 GitHub Environment，需要在仓库级提供下列配置。不要将本地发布用的 `GH_TOKEN` 或 Android 签名材料加入工作流。

| 类型与名称 | 首次联调核查项 | 缺失或不匹配的影响 |
|---|---|---|
| Secret `CNB_TOKEN` | 确认授权覆盖 `fuchat-app/releases` 的 `repo-release:rw` | CNB 同步告警，继续尝试部署官网，主按钮使用 dl |
| Secret `CLOUDFLARE_API_TOKEN` | 确认授权允许部署目标账户的 `fuchat-download` | 无法按当前配置完成 Workers 部署 |
| Secret `CLOUDFLARE_ACCOUNT_ID` | 确认指向上述 Worker 所在账户 | 无法确认 Wrangler 的目标账户 |
| Variables `PUBLIC_APP_DOMAIN=app.287471.xyz`、`PUBLIC_DL_DOMAIN=dl.287471.xyz` | 核对作业能取得两个完全匹配的域名 | 任一为空或不匹配，停止官网部署。此前的 CNB 步骤独立执行 |
| Variable `CNB_REPO_SLUG=fuchat-app/releases` | 核对目标公开仓库，保留 CNB 的 `main` 分支及初始提交 | 为空时告警并使用已约定的 `fuchat-app/releases`，其他仓库名会被拒绝 |
| Variable `USE_R2=false` | 约定值，当前工作流未引用 | 缺失不影响本次分发 |

## 首次准备

1. 合入公开版代码、`site/`、`scripts/`、`release-notes/` 和 `.github/workflows/sync-public-release.yml`，本地切到 `codex/source`。先核对站点素材已纳入版本控制。本地未跟踪的 `AGENTS.md` 不用提交。不要提交任何签名配置、私钥或本地归档。
2. 按上表确认实际可用的配置。GitHub Release 发布后才会触发分发，分发失败不会撤回已公开的 Release。
3. 站点沿用 `fuchat-download`，不用 R2，不改 `fuchat-dl-proxy`。Actions 只需要 GitHub 仓库读取权限。
4. 本机使用 PowerShell 7.2+、Git、JDK 21（`JAVA_HOME`）、Node.js 22+ 和 Android Build Tools 37.0.0。Gradle 使用本地缓存离线运行。Git 的 HTTPS 推送认证和进程内 `GH_TOKEN` 用于将来的正式发布。后者需要本仓库 Contents 读写权限，推送工作流的 Git 身份还需工作流写权限。避免把令牌写进命令、脚本或仓库。Android 签名只在本地使用根目录的 `keystore.properties`。
5. 核对 `main` 与待发布提交的 `.github/workflows/sync-public-release.yml` 的 Git blob 一致。若工作流有变更，先从发布仓库的 `main` 建立隔离工作树，通过单文件 PR 同步。工作流从 `codex/source` 读取校验和镜像脚本，从发布标签的提交取得静态站。

## 本机正式发布

每次发布都要递增 `app/build.gradle.kts` 中的正式版版本名、版本码，并准备 `release-notes/X.Y.Z-public.md`。在干净的 `codex/source` 上审核提交。确认有本次正式发布授权后，才可运行以下命令。

```powershell
pwsh -NoProfile -File ./scripts/release-public.ps1
```

如果已用候选 APK 完成覆盖验收，可为脚本传入 `-ExpectedApkSha256` 和验收包的 SHA-256。正式归档与验收包不一致时，脚本会在打标签和推送前停止。

脚本核对上一个公开标签、远端稳定分支、默认分支工作流和当前个人版 Latest。运行站点检查、CNB 模拟测试、单测、lint 与签名构建。它通过 `apksigner` 比对历史证书指纹，使用 `aapt2` 核对包名和版本，检查两种 ARM ABI 及 `zipalign -c -P 16 4`。本地 Java 签名器用相同密钥对 UTF-8 JSON 原始字节执行 `SHA256withRSA`，清单只包含 Base64 编码的 `payload` 和 `signature`。Android 使用当前安装包的证书公钥，网站和工作流使用历史公开证书的同一公钥。

归档在 `releases/X.Y.Z-public/local/`，包含 `Fu-chat-X.Y.Z-public-非本人专属.apk`、`latest-public.json` 和 `source.commit`。本机校验通过后，脚本原子推送稳定分支和标签，创建草稿，核对两项资产的 GitHub SHA-256，再用一次 PATCH 公开。创建和发布时均显式传 `make_latest="false"`。公开版只传 **一个** `Fu-chat-X.Y.Z-public.apk`，不要把本地带中文标记的副本再传上去。

网络中断后从原提交、原归档重跑。已匹配的草稿资产会跳过，已发布且内容相同则校验后退出。标签、归档、证书或资产冲突时停止核查，勿强推或覆盖已公开的同名文件。CNB 暂时失败可在令牌配置或网络恢复后，重跑此版本 GitHub Actions 的全部作业。旧版本重跑会跳过分发，避免覆盖新版本。

## 每次公开发布的 CNB 验收

首次同步前，[固定清单](https://cnb.cool/fuchat-app/releases/-/releases/download/public-manifest/latest-public.json) 可能返回 HTTP 404。验收需实际核对匿名下载内容，管理 API 的匿名访问结果不能证明附件是否可用。

1. 检查 Actions 的 `Mirror to CNB` 日志。必须出现 `Verified anonymous CNB downloads for` 和本次标签。仅有步骤绿勾、仓库页面可访问或上传确认都不足以判定成功。若出现告警或读回不一致，记为 CNB 降级，官网成功部署时默认使用 dl。
2. 工作流先验签并核对 GitHub 本次标签、APK 与摘要，再上传版本目录的 APK 和清单。匿名核对通过后才更新固定标签 `public-manifest` 下的 `latest-public.json`。仅此附件允许覆盖，内容必须与本次签名清单逐字节一致。客户端使用安装包证书验签后才采纳版本、日志和下载地址。
3. 每次在已发布标签对应的公开版提交上执行下列只读核对。下一次发布后再次核对同一个固定地址，确认它已切换至新版本，旧版本目录仍保留原文件。缺少第二次发布时，连续覆盖仅有离线模拟结果。

## v1.8.0-public 验收

1. 发布前后分别查看 GitHub `/releases/latest` 的 ID 和个人版标签，必须保持一致。`v1.8.0-public` 必须为正式发布，资产为唯一的 `Fu-chat-1.8.0-public.apk` 和 `latest-public.json`。核对 APK 实际字节数，约 64.8 MB 为压缩目标。
2. 从公开版项目根目录核对官网、CNB 版本目录、CNB 固定标签和 GitHub 清单。命令从当前提交获取目标发布标签。

```powershell
$tag = git describe --tags --exact-match --match 'v*-public' HEAD
if ($LASTEXITCODE -ne 0 -or $tag -cnotmatch '^v\d+\.\d+\.\d+-public$') { throw '请切到待核对的公开版标签' }
$version = $tag.Substring(1)
$dir = "releases/$version/local"
$apk = "Fu-chat-$version.apk"
$base = 'https://cnb.cool/fuchat-app/releases/-/releases/download'
node scripts/verify-public.mjs $tag $dir "$dir/Fu-chat-$version-非本人专属.apk"
if ($LASTEXITCODE -ne 0) { throw '本地签名清单或归档校验失败' }
$expected = (Get-FileHash -Algorithm SHA256 -LiteralPath "$dir/latest-public.json").Hash
$client = [Net.Http.HttpClient]::new()
$client.DefaultRequestHeaders.Add('Cache-Control', 'no-cache')
try {
    foreach ($url in @("$base/public-manifest/latest-public.json", "$base/$tag/latest-public.json",
        'https://app.287471.xyz/latest-public.json',
        "https://github.com/yang59741-commits/SimpleChat-Releases/releases/download/$tag/latest-public.json")) {
        $bytes = $client.GetByteArrayAsync($url).GetAwaiter().GetResult()
        if ([Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes)) -cne $expected) {
            throw "$url 与 $tag 签名清单不一致"
        }
        Write-Host "$tag 匿名清单一致 $url"
    }
} finally { $client.Dispose() }
foreach ($hostPath in @($base, 'https://dl.287471.xyz', 'https://github.com/yang59741-commits/SimpleChat-Releases/releases/download')) {
    curl.exe -q -fsSL --max-filesize 1024 -H 'Accept-Encoding: identity' -r 0-1023 -D - -o NUL "$hostPath/$tag/$apk" |
        Select-String '^(HTTP/|content-range:)'
}
```

3. 分别检查三链最后一跳是否返回 `206` 和 `Content-Range: bytes 0-1023/总字节数`。如果某个源返回 `200`，客户端会从零重下。通过实际国内网络在浏览器核对主按钮、备用、原链、历史列表、日夜和语言切换。CNB 未成功时，主按钮应走 dl。
4. 仅用专用 ARM 测试设备。确认 1.6.x 和 1.7.0 从 GitHub 识别唯一 APK。若旧版无法连 GitHub，从官网下载 1.8.0 后覆盖安装，保留数据。不要在机主自用设备上测试公开版。已安装 1.8.0 检查自身应显示最新，不能据此判断跨版本升级成功。
5. 后续获准发布更高版本（例如 `1.8.1-public`、versionCode 12）后，在 1.8.0 上分别阻断官网、CNB 和 dl 验证顺序。下载中断后切源，检查 Range 续传、通知进度、取消和空间不足提示。用隔离测试响应改变日志、版本或 APK 字节，确认拒绝篡改、签名失败清理残留、所有源失败后未写 24 小时冷却。恢复网络重试，确认安装前再验包名、版本及签名。

接口参考见 [GitHub Releases](https://docs.github.com/en/rest/releases/releases)、[CNB OpenAPI](https://api.cnb.cool/swagger.json) 和 [Workers 静态资源](https://developers.cloudflare.com/workers/static-assets/get-started/)。
